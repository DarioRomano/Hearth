package hearth

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
)

// Recipe scanning with Google's Gemini, for those who have a Gemini API key
// rather than an Anthropic one. Same instructions and the same JSON shape as
// the Claude scanner (scan.go).

// The model when HEARTH_GEMINI_MODEL doesn't name one: Google's alias for its
// current Flash model, which reads photos well and keeps up by itself.
const defaultGeminiModel = "gemini-flash-latest"

// Talks to the Gemini API over plain HTTP (the generateContent call), which
// keeps Google's SDK and its gRPC dependencies out of the NAS package.
type geminiScanner struct {
	key, model, base string
	http             *http.Client
}

// newGeminiScanner makes a scanner for an API key; baseURL is empty except in tests.
func newGeminiScanner(apiKey, model, baseURL string) (recognizer, error) {
	if model == "" {
		model = defaultGeminiModel
	}
	if baseURL == "" {
		baseURL = "https://generativelanguage.googleapis.com"
	}
	return &geminiScanner{key: apiKey, model: model, base: strings.TrimRight(baseURL, "/"), http: &http.Client{}}, nil
}

type geminiPart struct {
	Text       string      `json:"text,omitempty"`
	InlineData *geminiBlob `json:"inlineData,omitempty"`
	Thought    bool        `json:"thought,omitempty"`
}

type geminiBlob struct {
	MIMEType string `json:"mimeType"`
	Data     []byte `json:"data"` // base64 in JSON
}

type geminiContent struct {
	Role  string       `json:"role,omitempty"`
	Parts []geminiPart `json:"parts"`
}

type geminiRequest struct {
	Contents          []geminiContent `json:"contents"`
	SystemInstruction *geminiContent  `json:"systemInstruction,omitempty"`
	GenerationConfig  map[string]any  `json:"generationConfig"`
}

type geminiResponse struct {
	Candidates []struct {
		Content      *geminiContent `json:"content"`
		FinishReason string         `json:"finishReason"`
	} `json:"candidates"`
	PromptFeedback *struct {
		BlockReason string `json:"blockReason"`
	} `json:"promptFeedback"`
	Error *struct {
		Code    int    `json:"code"`
		Message string `json:"message"`
		Status  string `json:"status"`
	} `json:"error"`
}

// geminiSchema is scanSchema without "additionalProperties", which Gemini's
// schema support doesn't promise to accept.
var geminiSchema = withoutAdditionalProperties(scanSchema)

func withoutAdditionalProperties(v any) any {
	switch t := v.(type) {
	case map[string]any:
		out := map[string]any{}
		for k, x := range t {
			if k != "additionalProperties" {
				out[k] = withoutAdditionalProperties(x)
			}
		}
		return out
	case []any:
		out := make([]any, len(t))
		for i, x := range t {
			out[i] = withoutAdditionalProperties(x)
		}
		return out
	}
	return v
}

func (s *geminiScanner) Recognize(ctx context.Context, img []byte, knownTags []string) (*RecognizedRecipe, error) {
	body, err := json.Marshal(geminiRequest{
		Contents: []geminiContent{{Role: "user", Parts: []geminiPart{
			{InlineData: &geminiBlob{MIMEType: "image/jpeg", Data: img}},
			{Text: scanPrompt(knownTags)},
		}}},
		SystemInstruction: &geminiContent{Parts: []geminiPart{{Text: scanSystemPrompt}}},
		GenerationConfig: map[string]any{
			"responseMimeType":   "application/json",
			"responseJsonSchema": geminiSchema,
			"maxOutputTokens":    16000,
		},
	})
	if err != nil {
		return nil, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost,
		s.base+"/v1beta/models/"+url.PathEscape(s.model)+":generateContent", bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("x-goog-api-key", s.key)
	res, err := s.http.Do(req)
	if err != nil {
		return nil, fmt.Errorf("couldn't reach Gemini: %w", err)
	}
	defer res.Body.Close()
	var resp geminiResponse
	if err := json.NewDecoder(io.LimitReader(res.Body, 4<<20)).Decode(&resp); err != nil && res.StatusCode == http.StatusOK {
		return nil, fmt.Errorf("unexpected reply from Gemini: %w", err)
	}
	if res.StatusCode != http.StatusOK {
		msg := ""
		if resp.Error != nil {
			msg = resp.Error.Message
		}
		switch {
		case res.StatusCode == http.StatusTooManyRequests:
			return nil, userError("Gemini is busy, or the key's quota is used up. Try again in a minute.")
		case res.StatusCode == http.StatusUnauthorized || res.StatusCode == http.StatusForbidden ||
			(res.StatusCode == http.StatusBadRequest && strings.Contains(strings.ToLower(msg), "api key")):
			return nil, userError("The server's Gemini API key was rejected. Check it on Hearth's admin page.")
		}
		return nil, fmt.Errorf("gemini returned %d: %s", res.StatusCode, msg)
	}
	if resp.PromptFeedback != nil && resp.PromptFeedback.BlockReason != "" {
		return nil, userError("Gemini couldn't read this photo. Try another one.")
	}
	if len(resp.Candidates) == 0 {
		return nil, fmt.Errorf("gemini sent no answer")
	}
	c := resp.Candidates[0]
	switch c.FinishReason {
	case "STOP", "FINISH_REASON_UNSPECIFIED", "":
	case "MAX_TOKENS":
		return nil, userError("This recipe is too long to read in one go.")
	default:
		return nil, userError("Gemini couldn't read this photo. Try another one.")
	}
	var text strings.Builder
	if c.Content != nil {
		for _, p := range c.Content.Parts {
			if !p.Thought {
				text.WriteString(p.Text)
			}
		}
	}
	var out RecognizedRecipe
	if err := json.Unmarshal([]byte(text.String()), &out); err != nil {
		return nil, fmt.Errorf("unexpected reply from Gemini: %w", err)
	}
	return &out, nil
}
