package hearth

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"syscall"
	"time"

	"github.com/pocketbase/pocketbase/core"
)

// Importing a recipe from a web page. Most recipe sites describe the recipe
// for search engines in a schema.org "Recipe" (JSON-LD): this reads that,
// so it needs no AI and costs nothing.

// ImportedRecipe is a recipe read from a page, for the editor to fill in.
type ImportedRecipe struct {
	Title       string       `json:"title"`
	Description string       `json:"description"`
	Servings    string       `json:"servings"`
	Ingredients []Ingredient `json:"ingredients"`
	Steps       []string     `json:"steps"`
	Tags        []string     `json:"tags"`
	Source      string       `json:"source"`
	// Photo is the page's picture as a data: URL (JPEG), or "".
	Photo string `json:"photo"`
}

// publicOnly refuses connections to the home network and the server itself:
// a link from a member must not reach the NAS's admin page or the router.
func publicOnly(_, address string, _ syscall.RawConn) error {
	host, _, err := net.SplitHostPort(address)
	if err != nil {
		return err
	}
	ip := net.ParseIP(host)
	if ip == nil || ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() ||
		ip.IsUnspecified() || ip.IsMulticast() || ip.IsInterfaceLocalMulticast() ||
		(ip.To4() != nil && ip.To4()[0] == 100 && ip.To4()[1]&0xc0 == 64) { // carrier-grade NAT
		return errors.New("that address is on a private network")
	}
	return nil
}

// importTries counts each person's imports (20 an hour).
var importTries = &tries{max: 20, window: time.Hour, failures: map[string][]time.Time{}}

// importClient fetches pages; tests may swap it for one that reaches a local server.
var importClient = &http.Client{
	Timeout: 20 * time.Second,
	Transport: &http.Transport{
		// No proxy: the check below must see the address really connected to.
		Proxy:                 nil,
		DialContext:           (&net.Dialer{Timeout: 10 * time.Second, Control: publicOnly}).DialContext,
		TLSHandshakeTimeout:   10 * time.Second,
		ResponseHeaderTimeout: 15 * time.Second,
	},
	CheckRedirect: func(req *http.Request, via []*http.Request) error {
		if len(via) >= 5 {
			return errors.New("too many redirects")
		}
		if req.URL.Scheme != "http" && req.URL.Scheme != "https" {
			return errors.New("not a web address")
		}
		return nil
	},
}

func fetch(ctx context.Context, address string, limit int64) ([]byte, string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, address, nil)
	if err != nil {
		return nil, "", err
	}
	// Some sites only answer browsers.
	req.Header.Set("User-Agent", "Mozilla/5.0 (compatible; Hearth recipe import)")
	req.Header.Set("Accept", "text/html,application/xhtml+xml,image/*;q=0.8,*/*;q=0.5")
	resp, err := importClient.Do(req)
	if err != nil {
		return nil, "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, "", fmt.Errorf("the site answered %d", resp.StatusCode)
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, limit))
	return b, resp.Header.Get("Content-Type"), err
}

func importRecipe(e *core.RequestEvent) error {
	if _, err := householdOf(e); err != nil {
		return err
	}
	var body struct {
		URL string `json:"url"`
	}
	_ = e.BindBody(&body)
	u, err := url.Parse(strings.TrimSpace(body.URL))
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return e.BadRequestError("Paste the address of a recipe page, starting with https://.", nil)
	}
	// The NAS fetches the page: plenty for a person, but not a fetching service.
	if !importTries.allowed(e.Auth.Id) {
		return e.TooManyRequestsError("That's a lot of recipe pages for one hour. Try again a little later.", nil)
	}
	importTries.failed(e.Auth.Id)
	ctx, cancel := context.WithTimeout(e.Request.Context(), 40*time.Second)
	defer cancel()
	page, _, err := fetch(ctx, u.String(), 4<<20)
	if err != nil {
		e.App.Logger().Info("recipe import: page not fetched", "url", u.String(), "error", err)
		return e.Error(http.StatusBadGateway, "Couldn't open that page. Check the address, or try again later.", nil)
	}
	r, image := RecipeFromPage(page, u)
	if r == nil {
		return e.Error(http.StatusUnprocessableEntity, "That page doesn't describe a recipe Hearth can read. Copy it in by hand, or scan a photo of it.", nil)
	}
	if image != "" {
		if b, _, err := fetch(ctx, image, 12<<20); err == nil {
			if jpg, err := prepareImage(bytes.NewReader(b), maxEdge); err == nil {
				r.Photo = "data:image/jpeg;base64," + base64.StdEncoding.EncodeToString(jpg)
			}
		}
	}
	return e.JSON(http.StatusOK, r)
}

var ldJSON = regexp.MustCompile(`(?is)<script[^>]*type=["']?application/ld\+json["']?[^>]*>(.*?)</script>`)

// RecipeFromPage finds the schema.org Recipe in a page; nil when there is none.
// It also returns the address of the recipe's picture, if it has one.
func RecipeFromPage(page []byte, base *url.URL) (*ImportedRecipe, string) {
	for _, m := range ldJSON.FindAllSubmatch(page, -1) {
		var v any
		if json.Unmarshal(bytes.TrimSpace(m[1]), &v) != nil {
			continue
		}
		if node := findRecipe(v); node != nil {
			r, image := readRecipe(node)
			if r.Title == "" || (len(r.Ingredients) == 0 && len(r.Steps) == 0) {
				continue
			}
			r.Source = "link"
			if image != "" {
				if iu, err := base.Parse(image); err == nil && (iu.Scheme == "http" || iu.Scheme == "https") {
					image = iu.String()
				} else {
					image = ""
				}
			}
			return r, image
		}
	}
	return nil, ""
}

// findRecipe looks through JSON-LD (an object, a list, or an @graph) for a Recipe.
func findRecipe(v any) map[string]any {
	switch x := v.(type) {
	case []any:
		for _, y := range x {
			if r := findRecipe(y); r != nil {
				return r
			}
		}
	case map[string]any:
		if isType(x["@type"], "Recipe") {
			return x
		}
		for _, k := range []string{"@graph", "mainEntity", "itemListElement"} {
			if r := findRecipe(x[k]); r != nil {
				return r
			}
		}
	}
	return nil
}

func isType(t any, want string) bool {
	switch x := t.(type) {
	case string:
		return strings.EqualFold(x, want) || strings.HasSuffix(strings.ToLower(x), "/"+strings.ToLower(want))
	case []any:
		for _, y := range x {
			if isType(y, want) {
				return true
			}
		}
	}
	return false
}

var tags = regexp.MustCompile(`<[^>]+>`)

// text makes a JSON-LD value plain text: HTML tags and entities gone, spaces tidied.
func text(v any) string {
	var s string
	switch x := v.(type) {
	case string:
		s = x
	case float64:
		s = strings.TrimSuffix(fmt.Sprintf("%g", x), ".0")
	case []any:
		if len(x) > 0 {
			return text(x[0])
		}
	case map[string]any:
		for _, k := range []string{"text", "name", "@value"} {
			if t := text(x[k]); t != "" {
				return t
			}
		}
	}
	s = html.UnescapeString(tags.ReplaceAllString(s, " "))
	return strings.Join(strings.Fields(s), " ")
}

func readRecipe(n map[string]any) (*ImportedRecipe, string) {
	r := &ImportedRecipe{Title: text(n["name"]), Description: text(n["description"]), Ingredients: []Ingredient{}, Steps: []string{}, Tags: []string{}}
	if len([]rune(r.Description)) > 600 {
		r.Description = string([]rune(r.Description)[:600]) + "…"
	}
	// recipeYield: "4", "4 servings", ["4", "4 servings"], 4
	if y, ok := n["recipeYield"].([]any); ok && len(y) > 0 {
		r.Servings = text(y[len(y)-1])
	} else {
		r.Servings = text(n["recipeYield"])
	}
	ings, _ := n["recipeIngredient"].([]any)
	if ings == nil {
		ings, _ = n["ingredients"].([]any)
	}
	for _, i := range ings {
		if line := text(i); line != "" {
			r.Ingredients = append(r.Ingredients, ParseIngredientLine(line))
		}
	}
	r.Steps = steps(n["recipeInstructions"])
	seen := map[string]bool{}
	for _, k := range []string{"recipeCategory", "recipeCuisine", "keywords"} {
		var words []string
		switch x := n[k].(type) {
		case string:
			words = strings.Split(x, ",")
		case []any:
			for _, y := range x {
				words = append(words, text(y))
			}
		}
		for _, w := range words {
			w = strings.ToLower(strings.TrimSpace(w))
			if w != "" && len(w) <= 24 && !seen[w] && len(r.Tags) < 6 {
				seen[w] = true
				r.Tags = append(r.Tags, w)
			}
		}
	}
	return r, imageOf(n["image"])
}

// steps reads recipeInstructions: one text, a list of texts, of HowToSteps,
// or of HowToSections holding steps.
func steps(v any) []string {
	out := []string{}
	switch x := v.(type) {
	case string:
		for _, s := range regexp.MustCompile(`\r?\n+|<br\s*/?>|</p>|</li>`).Split(x, -1) {
			if t := text(s); t != "" {
				out = append(out, t)
			}
		}
	case []any:
		for _, y := range x {
			if m, ok := y.(map[string]any); ok && isType(m["@type"], "HowToSection") {
				out = append(out, steps(m["itemListElement"])...)
				continue
			}
			if t := text(y); t != "" {
				out = append(out, t)
			}
		}
	case map[string]any:
		return steps(x["itemListElement"])
	}
	return out
}

func imageOf(v any) string {
	switch x := v.(type) {
	case string:
		return x
	case []any:
		if len(x) > 0 {
			return imageOf(x[0])
		}
	case map[string]any:
		if u, ok := x["url"].(string); ok {
			return u
		}
		return imageOf(x["contentUrl"])
	}
	return ""
}

var (
	units = `(?:kg|g|grams?|mg|l|litres?|liters?|ml|cl|dl|tbsps?|tablespoons?|tsps?|teaspoons?|cups?|oz|ounces?|lbs?|pounds?|` +
		`pinch(?:es)?|dash(?:es)?|cloves?|cans?|tins?|jars?|packs?|packets?|bunch(?:es)?|handfuls?|slices?|sprigs?|sticks?|pieces?|heads?)\.?`
	amount = `(?:\d+(?:[.,]\d+)?(?:\s*/\s*\d+)?|[½⅓⅔¼¾⅛])(?:\s*[½⅓⅔¼¾⅛])?(?:\s*(?:-|–|to)\s*\d+(?:[.,]\d+)?)?`
	// "2 cups flour", "1½ tbsp oil", "200g butter", "3-4 cloves garlic", "a pinch of salt"
	ingredientLine = regexp.MustCompile(`(?i)^((?:` + amount + `)\s*(?:` + units + `)?|(?:a|an)\s+` + units + `)\s+(?:of\s+)?(.+)$`)
)

// ParseIngredientLine splits "2 cups plain flour" into "2 cups" and "plain flour".
func ParseIngredientLine(line string) Ingredient {
	line = strings.TrimSpace(strings.TrimLeft(line, "-•* "))
	if m := ingredientLine.FindStringSubmatch(line); m != nil {
		return Ingredient{Quantity: strings.TrimSpace(m[1]), Name: strings.TrimSpace(m[2])}
	}
	return Ingredient{Name: line}
}
