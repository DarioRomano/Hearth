package hearth

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/router"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Home Assistant in Hearth: the household's chosen sensors and switches,
// read and switched through the server, so nobody needs the Home Assistant
// app. The address and access token are set on the admin page and never
// leave the server. Locks, alarm panels and the like are left out on
// purpose: a shopping app is no place to open the front door.

func init() {
	migrations.Register(func(app core.App) error {
		settings, err := app.FindCollectionByNameOrId("settings")
		if err != nil {
			return err
		}
		settings.Fields.Add(
			&core.TextField{Name: "ha_url", Help: "Home Assistant's address as the NAS reaches it, e.g. http://192.168.1.30:8123. Its sensors and switches can then be shown in Hearth."},
			&core.TextField{Name: "ha_token", Hidden: true, Help: "A long-lived access token: in Home Assistant, your profile, Security, Long-lived access tokens."},
			&core.TextField{Name: "ha_households", Help: "Which households may use Home Assistant, by id, separated by commas. Empty: the first household made on this server."},
		)
		if err := app.Save(settings); err != nil {
			return err
		}
		households, err := app.FindCollectionByNameOrId("households")
		if err != nil {
			return err
		}
		devices := core.NewBaseCollection("devices")
		devices.Fields.Add(
			&core.RelationField{Name: "household", CollectionId: households.Id, MaxSelect: 1, Required: true, CascadeDelete: true},
			&core.TextField{Name: "entity", Required: true, Max: 255, Pattern: `^[a-z_]+\.[a-z0-9_]+$`},
			&core.TextField{Name: "name", Max: 100},
			&core.TextField{Name: "icon", Max: 16},
			&core.NumberField{Name: "position", OnlyInt: true},
		)
		devices.AddIndex("idx_devices_entity", true, "household, entity", "")
		// Added through /api/hearth/home/devices (which checks the kind of thing); renamed, sorted and removed here.
		devices.ListRule = types.Pointer(ruleMember)
		devices.ViewRule = types.Pointer(ruleMember)
		devices.UpdateRule = types.Pointer(ruleMember + ` && ` + ruleKeepHousehold + ` && @request.body.entity:isset = false`)
		devices.DeleteRule = types.Pointer(ruleMember)
		return app.Save(devices)
	}, func(app core.App) error {
		if c, err := app.FindCollectionByNameOrId("devices"); err == nil {
			if err := app.Delete(c); err != nil {
				return err
			}
		}
		if c, err := app.FindCollectionByNameOrId("settings"); err == nil {
			for _, f := range []string{"ha_url", "ha_token", "ha_households"} {
				c.Fields.RemoveByName(f)
			}
			return app.Save(c)
		}
		return nil
	}, "1766649600_hearth_homeassistant.go")
}

// Rooms: devices are shown under the room someone gave them.
func init() {
	migrations.Register(func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("devices")
		if err != nil {
			return err
		}
		c.Fields.Add(&core.TextField{Name: "room", Max: 60})
		return app.Save(c)
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId("devices")
		if err != nil {
			return nil
		}
		c.Fields.RemoveByName("room")
		return app.Save(c)
	}, "1766822400_hearth_rooms.go")
}

// What each kind of thing can do. Kinds not listed here can't be added at all.
var haKinds = map[string]struct {
	service string // what a tap does; "" shows a reading only
	icon    string
}{
	"light": {"homeassistant/toggle", "💡"}, "switch": {"homeassistant/toggle", "🔌"}, "input_boolean": {"homeassistant/toggle", "🔘"},
	"fan": {"homeassistant/toggle", "🌀"}, "cover": {"cover/toggle", "🪟"}, "scene": {"scene/turn_on", "✨"},
	"script": {"script/turn_on", "▶️"}, "button": {"button/press", "🔘"}, "input_button": {"input_button/press", "🔘"},
	"climate": {"", "🌡️"}, "sensor": {"", "📟"}, "binary_sensor": {"", "📟"}, "person": {"", "🧑"},
	"weather": {"", "⛅"}, "media_player": {"", "📺"}, "vacuum": {"vacuum/start", "🧹"}, "water_heater": {"", "♨️"},
}

// Sensor icons by what they measure.
var haClassIcons = map[string]string{
	"temperature": "🌡️", "humidity": "💧", "power": "⚡", "energy": "⚡", "battery": "🔋", "door": "🚪", "garage_door": "🚪", "garage": "🚪", "gate": "🚪",
	"window": "🪟", "opening": "🚪", "motion": "🏃", "occupancy": "🏠", "moisture": "💧", "smoke": "🔥", "carbon_dioxide": "🫧",
	"pm25": "🫧", "illuminance": "☀️", "gas": "🔥", "plug": "🔌", "presence": "🏠", "sound": "🔊", "precipitation": "🌧️",
}

type haState struct {
	EntityID   string         `json:"entity_id"`
	State      string         `json:"state"`
	Attributes map[string]any `json:"attributes"`
}

func (s haState) attr(k string) string {
	switch v := s.Attributes[k].(type) {
	case string:
		return v
	case float64:
		return strconv.FormatFloat(v, 'f', -1, 64)
	}
	return ""
}

// opensTheHouse: a garage door, gate or door with a motor. Hearth shows
// whether it's open, but a stray tap must not open it, as with locks.
func opensTheHouse(s haState) bool {
	if !strings.HasPrefix(s.EntityID, "cover.") {
		return false
	}
	switch s.attr("device_class") {
	case "garage", "gate", "door":
		return true
	}
	return false
}

// Device is one of the household's things, as the apps show it.
type Device struct {
	ID        string   `json:"id"` // the devices record
	Entity    string   `json:"entity"`
	Name      string   `json:"name"`
	Icon      string   `json:"icon"`
	Kind      string   `json:"kind"`
	Text      string   `json:"text"` // "21.5 °C", "On", "Open", "Home"
	On        bool     `json:"on"`
	Available bool     `json:"available"`
	Action    string   `json:"action,omitempty"` // "toggle", "run" or "" (a reading)
	Target    *float64 `json:"target,omitempty"` // a thermostat's set temperature
	Step      float64  `json:"step,omitempty"`
	Room      string   `json:"room,omitempty"`
}

func describe(s haState, name, icon string) Device {
	kind, _, _ := strings.Cut(s.EntityID, ".")
	d := Device{Entity: s.EntityID, Kind: kind, Name: name, Icon: icon, Available: s.State != "unavailable" && s.State != "unknown" && s.State != ""}
	if d.Name == "" {
		d.Name = s.attr("friendly_name")
	}
	if d.Name == "" {
		d.Name = s.EntityID
	}
	if d.Icon == "" {
		d.Icon = haClassIcons[s.attr("device_class")]
	}
	if d.Icon == "" {
		d.Icon = haKinds[kind].icon
	}
	if k := haKinds[kind]; k.service != "" && d.Available && !opensTheHouse(s) {
		d.Action = "toggle"
		if kind == "scene" || kind == "script" || kind == "button" || kind == "input_button" || kind == "vacuum" {
			d.Action = "run"
		}
	}
	unit := s.attr("unit_of_measurement")
	pretty := func(t string) string {
		t = strings.ReplaceAll(t, "_", " ")
		if t == "" {
			return t
		}
		return strings.ToUpper(t[:1]) + t[1:]
	}
	switch {
	case !d.Available:
		d.Text = "Not available"
	case kind == "scene" || kind == "script" || kind == "button" || kind == "input_button":
		d.Text = ""
	case kind == "climate":
		cur := s.attr("current_temperature")
		d.Text = pretty(s.State)
		if cur != "" {
			d.Text = cur + " °C · " + d.Text
		}
		if t, err := strconv.ParseFloat(s.attr("temperature"), 64); err == nil {
			d.Target = &t
			d.Step = 0.5
			if st, err := strconv.ParseFloat(s.attr("target_temp_step"), 64); err == nil && st > 0 {
				d.Step = st
			}
		}
		d.On = s.State != "off"
	case kind == "binary_sensor":
		d.On = s.State == "on"
		yes, no := "On", "Off"
		switch s.attr("device_class") {
		case "door", "window", "opening", "garage_door":
			yes, no = "Open", "Closed"
		case "motion", "occupancy", "presence", "sound":
			yes, no = "Detected", "Clear"
		case "moisture":
			yes, no = "Wet", "Dry"
		case "smoke", "gas", "carbon_monoxide":
			yes, no = "Alarm!", "OK"
		case "battery":
			yes, no = "Low", "OK"
		}
		d.Text = map[bool]string{true: yes, false: no}[d.On]
	case kind == "person" || kind == "device_tracker":
		d.On = s.State == "home"
		d.Text = map[string]string{"home": "Home", "not_home": "Away"}[s.State]
		if d.Text == "" {
			d.Text = pretty(s.State)
		}
	case s.State == "on" || s.State == "off":
		d.On = s.State == "on"
		d.Text = map[bool]string{true: "On", false: "Off"}[d.On]
	case s.State == "open" || s.State == "opening" || s.State == "closed" || s.State == "closing":
		d.On = s.State == "open" || s.State == "opening"
		d.Text = pretty(s.State)
	case unit != "":
		if f, err := strconv.ParseFloat(s.State, 64); err == nil {
			d.Text = strconv.FormatFloat(math.Round(f*10)/10, 'f', -1, 64) + " " + unit
		} else {
			d.Text = s.State + " " + unit
		}
	default:
		d.Text = pretty(s.State)
	}
	return d
}

// ha is the connection in effect (from the admin page or the environment),
// with a short cache of states, so many phones looking at once ask once.
type haClient struct {
	mu     sync.Mutex
	states []haState
	at     time.Time
	key    string
	http   *http.Client
}

var hass = &haClient{http: &http.Client{Timeout: 10 * time.Second}}

func haConfig(app core.App) (string, string) {
	u, tok := strings.TrimSpace(os.Getenv("HEARTH_HA_URL")), strings.TrimSpace(os.Getenv("HEARTH_HA_TOKEN"))
	if r, err := app.FindFirstRecordByFilter("settings", "id != ''"); err == nil {
		if v := strings.TrimSpace(r.GetString("ha_url")); v != "" {
			u = v
		}
		if v := strings.TrimSpace(r.GetString("ha_token")); v != "" {
			tok = v
		}
	}
	return strings.TrimRight(u, "/"), tok
}

// haAllowed: whether a household may use Home Assistant: those the admin
// page lists, or with none listed the first household made on the server
// (the family the NAS belongs to; others there can't switch its lights).
func haAllowed(app core.App, hid string) bool {
	if u, tok := haConfig(app); u == "" || tok == "" {
		return false
	}
	list := ""
	if r, err := app.FindFirstRecordByFilter("settings", "id != ''"); err == nil {
		list = r.GetString("ha_households")
	}
	if strings.TrimSpace(list) != "" {
		for _, id := range strings.Split(list, ",") {
			if strings.TrimSpace(id) == hid {
				return true
			}
		}
		return false
	}
	first, err := app.FindRecordsByFilter("households", "id != ''", "created", 1, 0)
	return err == nil && len(first) == 1 && first[0].Id == hid
}

func (c *haClient) do(ctx context.Context, app core.App, method, path string, body, out any) error {
	base, tok := haConfig(app)
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, base+path, rd)
	if err != nil {
		return errors.New("Home Assistant's address on the admin page isn't valid")
	}
	req.Header.Set("Authorization", "Bearer "+tok)
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.http.Do(req)
	if err != nil {
		return errors.New("Home Assistant can't be reached right now")
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 32<<20))
	switch {
	case resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden:
		return errors.New("Home Assistant didn't accept the access token on the admin page")
	case resp.StatusCode >= 300:
		return fmt.Errorf("Home Assistant answered %d", resp.StatusCode)
	}
	if out != nil {
		if err := json.Unmarshal(data, out); err != nil {
			return errors.New("the address on the admin page doesn't answer like Home Assistant")
		}
	}
	return nil
}

// all is everything Home Assistant has, at most three seconds old.
func (c *haClient) all(ctx context.Context, app core.App) ([]haState, error) {
	base, tok := haConfig(app)
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.key == base+tok && time.Since(c.at) < 3*time.Second {
		return c.states, nil
	}
	var states []haState
	if err := c.do(ctx, app, http.MethodGet, "/api/states", nil, &states); err != nil {
		return nil, err
	}
	c.states, c.at, c.key = states, time.Now(), base+tok
	return states, nil
}

func (c *haClient) forget() {
	c.mu.Lock()
	c.at = time.Time{}
	c.mu.Unlock()
}

func registerHome(auth *router.RouterGroup[*core.RequestEvent]) {
	household := func(e *core.RequestEvent) (string, error) {
		hid, err := householdOf(e)
		if err != nil {
			return "", err
		}
		if !haAllowed(e.App, hid) {
			return "", e.NotFoundError("Home Assistant isn't set up for your household (on Hearth's admin page).", nil)
		}
		return hid, nil
	}

	// The household's things, with how they are now.
	auth.GET("/home", func(e *core.RequestEvent) error {
		hid, err := householdOf(e)
		if err != nil {
			return err
		}
		if !haAllowed(e.App, hid) {
			return e.JSON(http.StatusOK, map[string]any{"enabled": false, "devices": []Device{}})
		}
		records, err := e.App.FindRecordsByFilter("devices", "household = {:h}", "position", 0, 0, dbx.Params{"h": hid})
		if err != nil {
			return e.InternalServerError("Couldn't read the devices.", err)
		}
		states, err := hass.all(e.Request.Context(), e.App)
		if err != nil {
			return e.JSON(http.StatusOK, map[string]any{"enabled": true, "error": err.Error(), "devices": []Device{}})
		}
		byID := map[string]haState{}
		for _, s := range states {
			byID[s.EntityID] = s
		}
		out := []Device{}
		for _, r := range records {
			s, ok := byID[r.GetString("entity")]
			if !ok {
				s = haState{EntityID: r.GetString("entity"), State: "unavailable"}
			}
			d := describe(s, r.GetString("name"), r.GetString("icon"))
			d.ID, d.Room = r.Id, r.GetString("room")
			out = append(out, d)
		}
		return e.JSON(http.StatusOK, map[string]any{"enabled": true, "devices": out})
	})

	// Everything that can be added, for choosing.
	auth.GET("/home/available", func(e *core.RequestEvent) error {
		if _, err := household(e); err != nil {
			return err
		}
		states, err := hass.all(e.Request.Context(), e.App)
		if err != nil {
			return e.Error(http.StatusBadGateway, err.Error(), nil)
		}
		out := []Device{}
		for _, s := range states {
			kind, _, _ := strings.Cut(s.EntityID, ".")
			if _, ok := haKinds[kind]; ok {
				out = append(out, describe(s, "", ""))
			}
		}
		sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name) })
		return e.JSON(http.StatusOK, out)
	})

	// Adds one; only kinds Hearth knows (never locks or alarm panels).
	auth.POST("/home/devices", func(e *core.RequestEvent) error {
		hid, err := household(e)
		if err != nil {
			return err
		}
		var body struct {
			Entity string `json:"entity"`
		}
		_ = e.BindBody(&body)
		kind, _, _ := strings.Cut(body.Entity, ".")
		if _, ok := haKinds[kind]; !ok {
			return e.BadRequestError("Hearth doesn't show that kind of thing (locks and alarms stay in Home Assistant).", nil)
		}
		col, err := e.App.FindCollectionByNameOrId("devices")
		if err != nil {
			return err
		}
		n := 0 // after the last one
		if last, err := e.App.FindRecordsByFilter("devices", "household = {:h}", "-position", 1, 0, dbx.Params{"h": hid}); err == nil && len(last) > 0 {
			n = last[0].GetInt("position") + 1
		}
		r := core.NewRecord(col)
		r.Set("household", hid)
		r.Set("entity", body.Entity)
		r.Set("position", n)
		if err := e.App.Save(r); err != nil {
			return e.BadRequestError("Couldn't add it (is it there already?).", err)
		}
		return e.JSON(http.StatusOK, r)
	})

	// Puts the household's devices in order: all their ids, first to last.
	auth.POST("/home/order", func(e *core.RequestEvent) error {
		hid, err := household(e)
		if err != nil {
			return err
		}
		var body struct {
			IDs []string `json:"ids"`
		}
		_ = e.BindBody(&body)
		place := map[string]int{}
		for i, id := range body.IDs {
			place[id] = i
		}
		records, err := e.App.FindRecordsByFilter("devices", "household = {:h}", "position", 0, 0, dbx.Params{"h": hid})
		if err != nil {
			return e.InternalServerError("Couldn't read the devices.", err)
		}
		err = e.App.RunInTransaction(func(tx core.App) error {
			for i, r := range records {
				at, ok := place[r.Id]
				if !ok {
					at = len(body.IDs) + i // added meanwhile by someone else: at the end
				}
				if r.GetInt("position") == at {
					continue
				}
				r.Set("position", at)
				if err := tx.Save(r); err != nil {
					return err
				}
			}
			return nil
		})
		if err != nil {
			return e.InternalServerError("Couldn't save the order.", err)
		}
		return e.NoContent(http.StatusNoContent)
	})

	// A tap: switches it, runs it, or (a thermostat) turns it up or down.
	auth.POST("/home/{id}/act", func(e *core.RequestEvent) error {
		hid, err := household(e)
		if err != nil {
			return err
		}
		r, err := e.App.FindRecordById("devices", e.Request.PathValue("id"))
		if err != nil || r.GetString("household") != hid {
			return e.NotFoundError("That device isn't in your household's list.", nil)
		}
		var body struct {
			Change float64 `json:"change"` // thermostats: +0.5, -0.5
		}
		_ = e.BindBody(&body)
		entity := r.GetString("entity")
		kind, _, _ := strings.Cut(entity, ".")
		ctx := e.Request.Context()
		if kind == "climate" {
			if body.Change == 0 || math.Abs(body.Change) > 3 {
				return e.BadRequestError("Turn it up or down by a little.", nil)
			}
			var s haState
			if err := hass.do(ctx, e.App, http.MethodGet, "/api/states/"+entity, nil, &s); err != nil {
				return e.Error(http.StatusBadGateway, err.Error(), nil)
			}
			cur, err := strconv.ParseFloat(s.attr("temperature"), 64)
			if err != nil {
				return e.BadRequestError("This thermostat has no temperature to set.", nil)
			}
			next := math.Round((cur+body.Change)*2) / 2
			if lo, err := strconv.ParseFloat(s.attr("min_temp"), 64); err == nil {
				next = math.Max(next, lo)
			}
			if hi, err := strconv.ParseFloat(s.attr("max_temp"), 64); err == nil {
				next = math.Min(next, hi)
			}
			if err := hass.do(ctx, e.App, http.MethodPost, "/api/services/climate/set_temperature", map[string]any{"entity_id": entity, "temperature": next}, nil); err != nil {
				return e.Error(http.StatusBadGateway, err.Error(), nil)
			}
		} else {
			service := haKinds[kind].service
			if service == "" {
				return e.BadRequestError("This only shows a reading.", nil)
			}
			if kind == "cover" {
				var s haState
				if err := hass.do(ctx, e.App, http.MethodGet, "/api/states/"+entity, nil, &s); err != nil {
					return e.Error(http.StatusBadGateway, err.Error(), nil)
				}
				if s.EntityID = entity; opensTheHouse(s) {
					return e.BadRequestError("Garage doors and gates are opened in Home Assistant; Hearth only shows them.", nil)
				}
			}
			if err := hass.do(ctx, e.App, http.MethodPost, "/api/services/"+service, map[string]string{"entity_id": entity}, nil); err != nil {
				return e.Error(http.StatusBadGateway, err.Error(), nil)
			}
		}
		hass.forget() // the next look shows the change
		return e.NoContent(http.StatusNoContent)
	})
}
