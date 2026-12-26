package hearth

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"image"
	"image/jpeg"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/anthropics/anthropic-sdk-go/v2"
	"github.com/anthropics/anthropic-sdk-go/v2/option"
	"github.com/disintegration/imaging"
	"github.com/pocketbase/pocketbase/core"
	_ "golang.org/x/image/webp"
)

const scanModel = "claude-opus-5-5"

// RecognizedRecipe is what the scan endpoint returns: a draft for review.
type RecognizedRecipe struct {
	IsRecipe    bool         `json:"is_recipe"`
	Title       string       `json:"title"`
	Description string       `json:"description"`
	Servings    string       `json:"servings"`
	Ingredients []Ingredient `json:"ingredients"`
	Steps       []string     `json:"steps"`
	Tags        []string     `json:"tags"`
}

// recognizer is an interface so tests can stand in for Claude or Gemini.
type recognizer interface {
	Recognize(ctx context.Context, jpeg []byte, knownTags []string) (*RecognizedRecipe, error)
	// ReadReceipt reads a receipt; names are what the household calls what it's buying, shops where it shops.
	ReadReceipt(ctx context.Context, jpeg []byte, names, shops []string) (*Receipt, error)
	// ReadPages reads consecutive pages of a cookbook, with any number of recipes on them (see inbox.go).
	ReadPages(ctx context.Context, pages bookPages, knownTags []string) ([]PageRecipe, error)
}

// The services that can read recipe photos.
const (
	scanClaude = "claude"
	scanGemini = "gemini"
)

// scanKey says which service reads photos, with which key.
type scanKey struct {
	Service string // scanClaude or scanGemini
	Key     string
	Model   string // Gemini only; empty for the default
}

func newScanner(k scanKey) recognizer {
	switch {
	case k.Key == "":
		return nil
	case k.Service == scanGemini:
		s, err := newGeminiScanner(k.Key, k.Model, "")
		if err != nil {
			return nil
		}
		return s
	}
	return &claudeScanner{client: anthropic.NewClient(option.WithAPIKey(k.Key))}
}

type claudeScanner struct{ client anthropic.Client }

const scanSystemPrompt = `You read photos of recipes (cookbook pages, recipe cards, handwritten notes, screenshots) for a
household cooking app, and return them as JSON.

- Transcribe faithfully in the recipe's own language. Do not invent ingredients or steps; if part of
  the page is cut off or unreadable, transcribe what is legible.
- If the photo holds several recipes, transcribe the most prominent one.
- ingredients: one entry per ingredient. "quantity" holds the amount and unit exactly as written
  ("2 1/2 cups", "200 g", "a pinch"), or "" if none; "name" holds the rest ("plain flour, sifted").
- steps: one entry per step, without step numbers. Rejoin sentences broken across lines.
- servings: as written ("4", "6-8", "12 cookies"), or "".
- description: the recipe's intro, or a one-sentence summary if there is none.
- tags: 3 to 8 short lowercase tags (English) that help someone search for this recipe later:
  meal type (breakfast, lunch, dinner, dessert, snack, side, drink), main ingredient (chicken, beef,
  fish, tofu...), cuisine (italian, indian, mexican...), diet only when it clearly applies
  (vegetarian, vegan, gluten-free, dairy-free), method (baking, grill, slow-cook, one-pot), and
  "quick" if it takes 30 minutes or less in total.
- is_recipe: false if the photo is not a recipe; then leave the other fields empty.`

var scanSchema = map[string]any{
	"type":                 "object",
	"additionalProperties": false,
	"required":             []string{"is_recipe", "title", "description", "servings", "ingredients", "steps", "tags"},
	"properties": map[string]any{
		"is_recipe":   map[string]any{"type": "boolean"},
		"title":       map[string]any{"type": "string"},
		"description": map[string]any{"type": "string"},
		"servings":    map[string]any{"type": "string"},
		"ingredients": map[string]any{
			"type": "array",
			"items": map[string]any{
				"type":                 "object",
				"additionalProperties": false,
				"required":             []string{"quantity", "name"},
				"properties": map[string]any{
					"quantity": map[string]any{"type": "string"},
					"name":     map[string]any{"type": "string"},
				},
			},
		},
		"steps": map[string]any{"type": "array", "items": map[string]any{"type": "string"}},
		"tags":  map[string]any{"type": "array", "items": map[string]any{"type": "string"}},
	},
}

// scanPrompt is the request that goes with the photo.
func scanPrompt(knownTags []string) string {
	prompt := "Transcribe the recipe in this photo."
	if len(knownTags) > 0 {
		if len(knownTags) > 60 {
			knownTags = knownTags[:60]
		}
		prompt += "\n\nTags this household already uses (reuse these where they fit): " + strings.Join(knownTags, ", ")
	}
	return prompt
}

func (s *claudeScanner) Recognize(ctx context.Context, img []byte, knownTags []string) (*RecognizedRecipe, error) {
	var out RecognizedRecipe
	if err := s.ask(ctx, scanSystemPrompt, scanPrompt(knownTags), scanSchema, img, &out, "This recipe is too long to read in one go."); err != nil {
		return nil, err
	}
	return &out, nil
}

// ask sends a photo with instructions and reads the JSON answer (shaped by schema) into out.
func (s *claudeScanner) ask(ctx context.Context, system, prompt string, schema map[string]any, img []byte, out any, tooLong string) error {
	return s.askAbout(ctx, system, schema, []anthropic.BetaContentBlockParamUnion{claudeImage(img), anthropic.NewBetaTextBlock(prompt)}, out, tooLong)
}

func claudeImage(jpeg []byte) anthropic.BetaContentBlockParamUnion {
	return anthropic.NewBetaImageBlock(anthropic.BetaBase64ImageSourceParam{
		Data:      base64.StdEncoding.EncodeToString(jpeg),
		MediaType: anthropic.BetaBase64ImageSourceMediaTypeImageJPEG,
	})
}

// askAbout is ask for any content: several photos, or a PDF.
func (s *claudeScanner) askAbout(ctx context.Context, system string, schema map[string]any, content []anthropic.BetaContentBlockParamUnion, out any, tooLong string) error {
	resp, err := s.client.Beta.Messages.New(ctx, anthropic.BetaMessageNewParams{
		Model:     scanModel,
		MaxTokens: 16000,
		System:    []anthropic.BetaTextBlockParam{{Text: system}},
		OutputConfig: anthropic.BetaOutputConfigParam{
			Effort: anthropic.BetaOutputConfigEffortMedium,
			Format: anthropic.BetaJSONOutputFormatParam{Schema: schema},
		},
		// If a safety classifier declines, the API retries on a model it picks.
		Betas:     []anthropic.AnthropicBeta{"server-side-fallback-2026-07-01"},
		Fallbacks: anthropic.BetaFallbacksParamOfDefault(),
		Messages: []anthropic.BetaMessageParam{
			anthropic.NewBetaUserMessage(content...),
		},
	})
	if err != nil {
		var apiErr *anthropic.Error
		if errors.As(err, &apiErr) {
			switch apiErr.StatusCode {
			case http.StatusUnauthorized:
				return serviceError("The server's Anthropic API key was rejected. Check it on Hearth's admin page.")
			case http.StatusTooManyRequests:
				return serviceError("Claude is busy right now. Try again in a minute.")
			}
			if strings.Contains(apiErr.Error(), "credit balance") {
				return serviceError("The Anthropic account is out of credit. Top it up at console.anthropic.com.")
			}
			if apiErr.StatusCode >= 500 {
				return fmt.Errorf("claude returned %d: %w", apiErr.StatusCode, errors.Join(errUnreachable, err))
			}
			return fmt.Errorf("claude returned %d: %w", apiErr.StatusCode, err)
		}
		return fmt.Errorf("couldn't reach Claude: %w", errors.Join(errUnreachable, err))
	}
	switch resp.StopReason {
	case anthropic.BetaStopReasonRefusal:
		return userError("Claude couldn't read this photo. Try another one.")
	case anthropic.BetaStopReasonMaxTokens:
		return userError(tooLong)
	}
	var text strings.Builder
	for _, block := range resp.Content {
		if t, ok := block.AsAny().(anthropic.BetaTextBlock); ok {
			text.WriteString(t.Text)
		}
	}
	if err := json.Unmarshal([]byte(text.String()), out); err != nil {
		return fmt.Errorf("unexpected reply from Claude: %w", err)
	}
	return nil
}

type userError string

func (u userError) Error() string { return string(u) }

// serviceError is a userError that isn't about the photo: the next one would
// fail the same way, until someone fixes the key or some time passes.
type serviceError string

func (s serviceError) Error() string { return string(s) }
func (s serviceError) Unwrap() error { return userError(s) }

// errUnreachable marks failures of the connection or of the service itself.
var errUnreachable = errors.New("service unreachable")

const (
	maxEdge        = 1568
	maxReceiptEdge = 2576 // the most Claude looks at
	maxPhotoBytes  = 40 << 20
)

// maxPixels is the largest picture decoded (a 50-megapixel camera's).
const maxPixels = 50_000_000

// prepareImage decodes an uploaded photo, turns it upright and scales it
// down to at most edge pixels on its long side, re-encoded as JPEG.
func prepareImage(r io.Reader, edge int) ([]byte, error) {
	// Look at the size first: a small file can claim a huge picture, and
	// decoding that would take more memory than a NAS has.
	data, err := io.ReadAll(io.LimitReader(r, maxPhotoBytes))
	if err != nil {
		return nil, err
	}
	if cfg, _, err := image.DecodeConfig(bytes.NewReader(data)); err == nil && cfg.Width*cfg.Height > maxPixels {
		return nil, userError("That picture is too large. Use a photo of at most about 50 megapixels.")
	}
	img, err := imaging.Decode(bytes.NewReader(data), imaging.AutoOrientation(true))
	if err != nil {
		return nil, userError("That file isn't a photo Hearth can read (use JPEG, PNG or WebP).")
	}
	b := img.Bounds()
	if b.Dx() > edge || b.Dy() > edge {
		if b.Dx() >= b.Dy() {
			img = imaging.Resize(img, edge, 0, imaging.Lanczos)
		} else {
			img = imaging.Resize(img, 0, edge, imaging.Lanczos)
		}
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, img, &jpeg.Options{Quality: 88}); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}

func scanRecipe(e *core.RequestEvent, scanner recognizer) error {
	hid, err := householdOf(e)
	if err != nil {
		return err
	}
	if scanner == nil {
		return e.Error(http.StatusServiceUnavailable, "Recipe scanning isn't set up on this server. Add an Anthropic or Gemini API key on the admin page.", nil)
	}
	files, err := e.FindUploadedFiles("photo")
	if err != nil || len(files) == 0 {
		return e.BadRequestError("Attach a photo.", nil)
	}
	f, err := files[0].Reader.Open()
	if err != nil {
		return err
	}
	defer f.Close()
	img, err := prepareImage(f, maxEdge)
	if err != nil {
		return respondScanError(e, err)
	}

	// Every scan is paid for with the server's API key: a household gets
	// plenty, but not without end.
	if !scanTries.allowed(hid) {
		return e.TooManyRequestsError("That's a lot of photos for one hour. Try again a little later.", nil)
	}
	scanTries.failed(hid)

	recipes, _ := e.App.FindAllRecords("recipes", dbxHousehold(hid))
	known := KnownTags(recipes)

	ctx, cancel := context.WithTimeout(e.Request.Context(), 3*time.Minute)
	defer cancel()
	recipe, err := scanner.Recognize(ctx, img, known)
	if err != nil {
		return respondScanError(e, err)
	}
	if !recipe.IsRecipe {
		return e.Error(http.StatusUnprocessableEntity, "That photo doesn't look like a recipe.", nil)
	}
	recipe.Tags = normalizeTags(recipe.Tags)
	awardOnce(e.App, hid, e.Auth.Id, kindScanned, pointsFor[kindScanned], recipe.Title, "scan:"+Key(recipe.Title))
	return e.JSON(http.StatusOK, recipe)
}

func respondScanError(e *core.RequestEvent, err error) error {
	var u userError
	if errors.As(err, &u) {
		return e.Error(http.StatusUnprocessableEntity, string(u), nil)
	}
	e.App.Logger().Error("reading a photo failed", "error", err)
	return e.Error(http.StatusBadGateway, "Couldn't read the photo right now. Try again.", nil)
}
