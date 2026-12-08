package hearth

import (
	"strings"
	"sync"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
)

// The "settings" collection holds server settings the owner can change on the
// admin page (/_/) without touching environment variables: the Anthropic API
// key and whether new people can sign up. It has no API rules, so only the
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

// settingsState resolves the settings in effect, from the settings record
// and then the environment, and keeps one scanner per API key.
type settingsState struct {
	cfg        Config
	newScanner func(apiKey string) recognizer

	mu      sync.Mutex
	key     string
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

// scannerFor returns the recognizer for the key in effect, or nil when there is none.
func (s *settingsState) scannerFor(app core.App) recognizer {
	key := s.cfg.AnthropicAPIKey
	if r := s.record(app); r != nil {
		if k := strings.TrimSpace(r.GetString("anthropic_api_key")); k != "" {
			key = k
		}
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if key != s.key || (s.scanner == nil && key != "") {
		s.key = key
		s.scanner = nil
		if key != "" {
			s.scanner = s.newScanner(key)
		}
	}
	return s.scanner
}
