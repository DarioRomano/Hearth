package hearth

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// A stand-in for Gemini's API: it checks what Hearth sends and answers like Gemini would.
func fakeGemini(t *testing.T, status int, answer any) (*httptest.Server, *map[string]any) {
	t.Helper()
	var got map[string]any
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.HasSuffix(r.URL.Path, "/models/gemini-test:generateContent") {
			t.Errorf("path %s", r.URL.Path)
		}
		if r.Header.Get("x-goog-api-key") != "AIza-test" {
			t.Errorf("api key header %q", r.Header.Get("x-goog-api-key"))
		}
		body, _ := io.ReadAll(r.Body)
		_ = json.Unmarshal(body, &got)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(status)
		_ = json.NewEncoder(w).Encode(answer)
	}))
	t.Cleanup(srv.Close)
	return srv, &got
}

func geminiAnswer(text, finish string) map[string]any {
	return map[string]any{"candidates": []any{map[string]any{
		"content":      map[string]any{"role": "model", "parts": []any{map[string]any{"text": text}}},
		"finishReason": finish,
	}}}
}

func TestGeminiScanner(t *testing.T) {
	recipe := `{"is_recipe":true,"title":"Pancakes","description":"","servings":"4","ingredients":[{"quantity":"200 g","name":"flour"}],"steps":["Mix.","Fry."],"tags":["breakfast"]}`
	srv, got := fakeGemini(t, 200, geminiAnswer(recipe, "STOP"))
	s, err := newGeminiScanner("AIza-test", "gemini-test", srv.URL)
	if err != nil {
		t.Fatal(err)
	}
	out, err := s.Recognize(context.Background(), []byte("jpeg bytes"), []string{"dinner", "quick"})
	if err != nil {
		t.Fatal(err)
	}
	if out.Title != "Pancakes" || len(out.Ingredients) != 1 || out.Ingredients[0].Quantity != "200 g" || len(out.Steps) != 2 {
		t.Errorf("recipe: %+v", out)
	}

	// What went to Gemini: the photo, the prompt with the household's tags,
	// the instructions, and the JSON shape to answer in.
	req := *got
	raw, _ := json.Marshal(req)
	parts := req["contents"].([]any)[0].(map[string]any)["parts"].([]any)
	blob := parts[0].(map[string]any)["inlineData"].(map[string]any)
	if blob["mimeType"] != "image/jpeg" || blob["data"] != base64.StdEncoding.EncodeToString([]byte("jpeg bytes")) {
		t.Errorf("photo part: %v", blob)
	}
	if text := parts[1].(map[string]any)["text"].(string); !strings.Contains(text, "dinner, quick") {
		t.Errorf("prompt: %q", text)
	}
	if !strings.Contains(string(raw), "Transcribe faithfully") {
		t.Error("no system instruction")
	}
	gen := req["generationConfig"].(map[string]any)
	if gen["responseMimeType"] != "application/json" || gen["responseJsonSchema"] == nil {
		t.Errorf("generation config: %v", gen)
	}
	if strings.Contains(string(raw), "additionalProperties") {
		t.Error("schema still has additionalProperties")
	}
}

func TestGeminiScannerErrors(t *testing.T) {
	cases := []struct {
		name   string
		status int
		answer any
		want   string // part of the message people see; "" for a server-side error
	}{
		{"bad key", 400, map[string]any{"error": map[string]any{"code": 400, "message": "API key not valid. Please pass a valid API key.", "status": "INVALID_ARGUMENT"}}, "key was rejected"},
		{"quota", 429, map[string]any{"error": map[string]any{"code": 429, "message": "Resource has been exhausted", "status": "RESOURCE_EXHAUSTED"}}, "busy"},
		{"too long", 200, geminiAnswer(`{"is_recipe":true,"title":"Pan`, "MAX_TOKENS"), "too long"},
		{"safety", 200, geminiAnswer("", "SAFETY"), "couldn't read this photo"},
		{"blocked prompt", 200, map[string]any{"promptFeedback": map[string]any{"blockReason": "SAFETY"}}, "couldn't read this photo"},
		{"server error", 500, map[string]any{"error": map[string]any{"code": 500, "message": "internal", "status": "INTERNAL"}}, ""},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			srv, _ := fakeGemini(t, c.status, c.answer)
			s, err := newGeminiScanner("AIza-test", "gemini-test", srv.URL)
			if err != nil {
				t.Fatal(err)
			}
			_, err = s.Recognize(context.Background(), []byte("x"), nil)
			if err == nil {
				t.Fatal("no error")
			}
			var u userError
			if c.want == "" {
				if errors.As(err, &u) {
					t.Errorf("a server problem shown to people: %v", err)
				}
				return
			}
			if !errors.As(err, &u) || !strings.Contains(string(u), c.want) {
				t.Errorf("got %v, want a message with %q", err, c.want)
			}
		})
	}
}
