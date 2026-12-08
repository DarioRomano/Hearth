package hearth

import (
	"strings"
	"sync"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
)

// The "settings" collection holds server settings the owner can change on the
// admin page (/_/) without touching environment variables: the API key for
// reading recipe photos (Anthropic's or Google's) and whether new people can
// sign up. It has no API rules, so only the
// admin can read or change it. A value set here wins over the environment.
func init() {
	migrations.Register(func(app core.App) error {
		c := core.NewBaseCollection("settings")
		c.Fields.Add(
			&core.TextField{Name: "anthropic_api_key", Hidden: true, Help: "Turns on recipe scanning with Claude. Get a key at console.anthropic.com."},
			&core.BoolField{Name: "signup_closed", Help: "Tick to stop new accounts from being created."},
		)
		if err := app.Save(c); err != nil {
			return err
		}
		// One record for the owner to edit.
		return app.Save(core.NewRecord(c))
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return nil
		}
		return app.Delete(c)
	}, "1765267200_hearth_settings.go")
}

// A second migration: a Gemini key as the other way to scan recipes, and a
// choice of service for when both keys are there.
func init() {
	migrations.Register(func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return err
		}
		c.Fields.Add(
			&core.TextField{Name: "gemini_api_key", Hidden: true, Help: "Or turn on recipe scanning with Google's Gemini. Get a key at aistudio.google.com."},
			&core.SelectField{Name: "scan_with", MaxSelect: 1, Values: []string{scanClaude, scanGemini},
				Help: "Which service reads recipe photos when both keys are set. Empty: Claude."},
		)
		return app.Save(c)
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return nil
		}
		c.Fields.RemoveByName("gemini_api_key")
		c.Fields.RemoveByName("scan_with")
		return app.Save(c)
	}, "1765699200_hearth_gemini.go")
}

// settingsState resolves the settings in effect, from the settings record
// and then the environment, and keeps one scanner per service and key.
type settingsState struct {
	cfg        Config
	newScanner func(scanKey) recognizer

	mu      sync.Mutex
	key     scanKey
	scanner recognizer
}

func (s *settingsState) record(app core.App) *core.Record {
	r, err := app.FindFirstRecordByFilter("settings", "id != ''")
	if err != nil {
		return nil
	}
	return r
}

func (s *settingsState) signupOpen(app core.App) bool {
	if r := s.record(app); r != nil && r.GetBool("signup_closed") {
		return false
	}
	return s.cfg.AllowSignup
}

// scanKey picks the service and key in effect. A key on the admin page wins
// over the environment's; with keys for both, scan_with decides (Claude if unset).
func (s *settingsState) scanKey(app core.App) scanKey {
	claude, gemini, with := s.cfg.AnthropicAPIKey, s.cfg.GeminiAPIKey, ""
	if r := s.record(app); r != nil {
		if k := strings.TrimSpace(r.GetString("anthropic_api_key")); k != "" {
			claude = k
		}
		if k := strings.TrimSpace(r.GetString("gemini_api_key")); k != "" {
			gemini = k
		}
		with = r.GetString("scan_with")
	}
	switch {
	case gemini != "" && (claude == "" || with == scanGemini):
		return scanKey{Service: scanGemini, Key: gemini, Model: s.cfg.GeminiModel}
	case claude != "":
		return scanKey{Service: scanClaude, Key: claude}
	}
	return scanKey{}
}

// scannerFor returns the recognizer in effect and its service, or nil and "" when there is none.
func (s *settingsState) scannerFor(app core.App) (recognizer, string) {
	key := s.scanKey(app)
	s.mu.Lock()
	defer s.mu.Unlock()
	if key != s.key || (s.scanner == nil && key.Key != "") {
		s.key = key
		s.scanner = nil
		if key.Key != "" {
			s.scanner = s.newScanner(key)
		}
	}
	if s.scanner == nil {
		return nil, ""
	}
	return s.scanner, s.key.Service
}
