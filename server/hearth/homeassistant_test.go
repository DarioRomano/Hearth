package hearth

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
)

// Home Assistant, standing in: a few things, and the services called.
func fakeHA(t *testing.T) (*httptest.Server, func() []string) {
	t.Helper()
	var mu sync.Mutex
	var calls []string
	states := `[
	 {"entity_id":"sensor.living_room_temperature","state":"21.46","attributes":{"friendly_name":"Living room","unit_of_measurement":"°C","device_class":"temperature"}},
	 {"entity_id":"binary_sensor.front_door","state":"off","attributes":{"friendly_name":"Front door","device_class":"door"}},
	 {"entity_id":"light.sofa","state":"on","attributes":{"friendly_name":"Sofa lamp"}},
	 {"entity_id":"climate.hall","state":"heat","attributes":{"friendly_name":"Hall","current_temperature":19.5,"temperature":20,"min_temp":7,"max_temp":21}},
	 {"entity_id":"cover.garage","state":"closed","attributes":{"friendly_name":"Garage","device_class":"garage"}},
	 {"entity_id":"cover.blinds","state":"open","attributes":{"friendly_name":"Blinds","device_class":"blind"}},
	 {"entity_id":"lock.front_door","state":"locked","attributes":{"friendly_name":"Front door lock"}},
	 {"entity_id":"person.sam","state":"not_home","attributes":{"friendly_name":"Sam"}}]`
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer secret-token" {
			w.WriteHeader(401)
			return
		}
		switch {
		case r.URL.Path == "/api/states":
			io.WriteString(w, states)
		case strings.HasPrefix(r.URL.Path, "/api/states/"):
			var all []map[string]any
			json.Unmarshal([]byte(states), &all)
			for _, one := range all {
				if one["entity_id"] == strings.TrimPrefix(r.URL.Path, "/api/states/") {
					json.NewEncoder(w).Encode(one)
				}
			}
		case strings.HasPrefix(r.URL.Path, "/api/services/"):
			b, _ := io.ReadAll(r.Body)
			mu.Lock()
			calls = append(calls, strings.TrimPrefix(r.URL.Path, "/api/services/")+" "+string(b))
			mu.Unlock()
			io.WriteString(w, "[]")
		default:
			w.WriteHeader(404)
		}
	}))
	t.Cleanup(srv.Close)
	return srv, func() []string { mu.Lock(); defer mu.Unlock(); return append([]string(nil), calls...) }
}

func TestHomeAssistant(t *testing.T) {
	ha, calls := fakeHA(t)
	t.Setenv("HEARTH_HA_URL", ha.URL)
	t.Setenv("HEARTH_HA_TOKEN", "secret-token")
	hass.forget()
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	house := alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})

	// Choosing: locks aren't offered, nor can they be added.
	var avail []Device
	alice.getJSON("/api/hearth/home/available", &avail)
	for _, d := range avail {
		if d.Kind == "lock" {
			t.Error("a lock was offered")
		}
	}
	if len(avail) != 7 {
		t.Errorf("available %d", len(avail))
	}
	alice.must(400, "POST", "/api/hearth/home/devices", map[string]any{"entity": "lock.front_door"})
	for _, e := range []string{"sensor.living_room_temperature", "binary_sensor.front_door", "light.sofa", "climate.hall", "person.sam"} {
		alice.must(200, "POST", "/api/hearth/home/devices", map[string]any{"entity": e})
	}
	alice.must(400, "POST", "/api/hearth/home/devices", map[string]any{"entity": "light.sofa"}) // there already

	var home struct {
		Enabled bool     `json:"enabled"`
		Devices []Device `json:"devices"`
	}
	alice.getJSON("/api/hearth/home", &home)
	got := map[string]Device{}
	for _, d := range home.Devices {
		got[d.Entity] = d
	}
	if !home.Enabled || len(home.Devices) != 5 {
		t.Fatalf("home %+v", home)
	}
	if d := got["sensor.living_room_temperature"]; d.Text != "21.5 °C" || d.Icon != "🌡️" || d.Action != "" {
		t.Errorf("temperature %+v", d)
	}
	if d := got["binary_sensor.front_door"]; d.Text != "Closed" || d.Icon != "🚪" {
		t.Errorf("door %+v", d)
	}
	if d := got["light.sofa"]; !d.On || d.Action != "toggle" {
		t.Errorf("lamp %+v", d)
	}
	if d := got["person.sam"]; d.Text != "Away" {
		t.Errorf("person %+v", d)
	}
	if d := got["climate.hall"]; d.Target == nil || *d.Target != 20 || !strings.HasPrefix(d.Text, "19.5 °C") {
		t.Errorf("thermostat %+v", d)
	}

	// Taps.
	alice.must(204, "POST", "/api/hearth/home/"+got["light.sofa"].ID+"/act", nil)
	alice.must(204, "POST", "/api/hearth/home/"+got["climate.hall"].ID+"/act", map[string]any{"change": 2})
	alice.must(400, "POST", "/api/hearth/home/"+got["sensor.living_room_temperature"].ID+"/act", nil)
	c := strings.Join(calls(), "\n")
	if !strings.Contains(c, `homeassistant/toggle {"entity_id":"light.sofa"}`) || !strings.Contains(c, `climate/set_temperature {"entity_id":"climate.hall","temperature":21}`) {
		t.Errorf("calls %q (the thermostat stops at its maximum)", c)
	}

	// A second household on the server: not allowed (the first one keeps it).
	mallory := signUp(t, srv.URL, "Mallory")
	mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	mallory.must(404, "GET", "/api/hearth/home/available", nil)
	mallory.deny("POST", "/api/hearth/home/"+got["light.sofa"].ID+"/act", nil)
	alice.must(200, "GET", "/api/hearth/home/available", nil)
	_ = house
}

// A garage door shows whether it's open, but no tap opens it; blinds move.
func TestGarageDoorIsReadOnly(t *testing.T) {
	ha, calls := fakeHA(t)
	t.Setenv("HEARTH_HA_URL", ha.URL)
	t.Setenv("HEARTH_HA_TOKEN", "secret-token")
	hass.forget()
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	garage := alice.must(200, "POST", "/api/hearth/home/devices", map[string]any{"entity": "cover.garage"})
	blinds := alice.must(200, "POST", "/api/hearth/home/devices", map[string]any{"entity": "cover.blinds"})
	var home struct{ Devices []Device }
	alice.getJSON("/api/hearth/home", &home)
	for _, d := range home.Devices {
		if want := map[string]string{"cover.garage": "", "cover.blinds": "toggle"}[d.Entity]; d.Action != want {
			t.Errorf("%s action %q, want %q", d.Entity, d.Action, want)
		}
	}
	alice.must(400, "POST", "/api/hearth/home/"+garage["id"].(string)+"/act", nil)
	alice.must(204, "POST", "/api/hearth/home/"+blinds["id"].(string)+"/act", nil)
	if got := calls(); len(got) != 1 || !strings.Contains(got[0], "cover.blinds") {
		t.Errorf("services called: %v", got)
	}
}

// Rooms and order are the household's own; nobody else's devices move.
func TestDeviceRoomsAndOrder(t *testing.T) {
	ha, _ := fakeHA(t)
	t.Setenv("HEARTH_HA_URL", ha.URL)
	t.Setenv("HEARTH_HA_TOKEN", "secret-token")
	hass.forget()
	srv := server(t, nil, Config{AllowSignup: true})
	alice := signUp(t, srv.URL, "Alice")
	alice.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Home"})
	var ids []string
	for _, en := range []string{"light.sofa", "climate.hall", "cover.blinds"} {
		ids = append(ids, alice.must(200, "POST", "/api/hearth/home/devices", map[string]any{"entity": en})["id"].(string))
	}
	alice.must(200, "PATCH", "/api/collections/devices/records/"+ids[0], map[string]any{"room": "Living room"})
	// The last isn't named (added on another phone meanwhile): it goes to the end. Unknown ids are nobody's.
	alice.must(204, "POST", "/api/hearth/home/order", map[string]any{"ids": []string{ids[1], "nosuchdevice000", ids[0]}})
	look := func() (out []string) {
		var home struct{ Devices []Device }
		alice.getJSON("/api/hearth/home", &home)
		for _, d := range home.Devices {
			out = append(out, d.Entity+"@"+d.Room)
		}
		return
	}
	if got := strings.Join(look(), " "); got != "climate.hall@ light.sofa@Living room cover.blinds@" {
		t.Errorf("order %s", got)
	}
	// A new one after a removal still goes last.
	alice.must(204, "DELETE", "/api/collections/devices/records/"+ids[1], nil)
	alice.must(200, "POST", "/api/hearth/home/devices", map[string]any{"entity": "person.sam"})
	if got := look(); got[len(got)-1] != "person.sam@" {
		t.Errorf("after adding %v", got)
	}
	mallory := signUp(t, srv.URL, "Mallory")
	mallory.must(200, "POST", "/api/hearth/household", map[string]any{"name": "Elsewhere"})
	mallory.must(404, "POST", "/api/hearth/home/order", map[string]any{"ids": ids})
}
