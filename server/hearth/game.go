package hearth

import (
	"hash/fnv"
	"sort"
	"time"
)

// The household game. Points come from looking after the household (see
// pointsFor); every week brings three shared quests; finished quests earn
// treats for the household's cats, Haku and Milo, and treats unlock toys.
// Everything is worked out from the activity log, so there is no game state
// to get out of step.

// Activity kinds and the points each is worth.
const (
	kindAdded     = "added"     // put things on a list (points: how many, up to 5)
	kindBought    = "bought"    // ticked something off a list
	kindList      = "list"      // made a list
	kindNote      = "note"      // wrote a note
	kindRecipe    = "recipe"    // added a recipe
	kindScanned   = "scanned"   // read a recipe from a photo
	kindCooked    = "cooked"    // cooked a recipe from the book
	kindFlagged   = "flagged"   // noticed something ran out
	kindRestocked = "restocked" // bought something that had run out
	kindBongo     = "bongo"     // bongoed Haku
	kindCuddle    = "cuddle"    // cuddled Milo
	kindTVQuiz    = "tv_quiz"   // answered a photo-quiz question right on the TV (PiDash)
	// picked a dinner for a day on the meal plan; an everyday one counts a bit more
	kindPicked         = "picked"
	kindPickedEveryday = "picked_everyday"
)

var pointsFor = map[string]int{
	kindBought: 2, kindList: 2, kindNote: 2, kindRecipe: 10, kindScanned: 5, kindCooked: 15,
	kindFlagged: 3, kindRestocked: 5, kindTVQuiz: 2, kindPicked: 2, kindPickedEveryday: 3,
}

// Petting is worth a point for the first few times a day, so it stays a treat.
const pettingPointsPerDay = 5

// Pet names, as used in the API.
const (
	petHaku = "haku"
	petMilo = "milo"
)

// Quest is one of the week's shared goals.
type Quest struct {
	ID    string   `json:"id"`
	Title string   `json:"title"`
	Desc  string   `json:"desc"`
	Kinds []string `json:"-"`
	// Target is how many times, or with PerMember how many times each person.
	Target    int  `json:"target"`
	PerMember bool `json:"perMember"`
	// NeedsTV: only offered to households with a TV dashboard connected.
	NeedsTV bool `json:"-"`
	// Since: offered from the week of this day on (a quest added later
	// doesn't reshuffle a week that has begun).
	Since string `json:"-"`
	// Pets get the treat: "haku", "milo", or both.
	Pets  []string `json:"pets"`
	Treat string   `json:"treat"`

	Progress int  `json:"progress"`
	Goal     int  `json:"goal"`
	Done     bool `json:"done"`
}

var questPool = []Quest{
	{ID: "basket", Title: "Basket brigade", Desc: "Tick off 25 things on your lists, together.", Kinds: []string{kindBought}, Target: 25, Pets: []string{petMilo}, Treat: "a crinkly paper bag to dive into"},
	{ID: "pages", Title: "New pages", Desc: "Add 2 recipes to the book.", Kinds: []string{kindRecipe}, Target: 2, Pets: []string{petHaku}, Treat: "a spoonful of tuna flakes"},
	{ID: "stocked", Title: "Stocked up", Desc: "Restock 4 things that ran out.", Kinds: []string{kindRestocked}, Target: 4, Pets: []string{petHaku}, Treat: "a warm pile of fresh laundry"},
	{ID: "chef", Title: "Chef's week", Desc: "Cook 3 recipes from the book.", Kinds: []string{kindCooked}, Target: 3, Pets: []string{petMilo}, Treat: "a few bits of chicken"},
	{ID: "paws", Title: "All paws on deck", Desc: "Everyone ticks off at least 3 things.", Kinds: []string{kindBought}, Target: 3, PerMember: true, Pets: []string{petHaku, petMilo}, Treat: "a brand-new cardboard box"},
	{ID: "eyes", Title: "Sharp eyes", Desc: "Flag 3 things before they're all gone.", Kinds: []string{kindFlagged}, Target: 3, Pets: []string{petMilo}, Treat: "a feather wand session"},
	{ID: "fridge", Title: "Fridge poets", Desc: "Write 3 notes.", Kinds: []string{kindNote}, Target: 3, Pets: []string{petHaku}, Treat: "the sunny spot on the windowsill"},
	{ID: "bongo", Title: "Bongos and cuddles", Desc: "Bongo Haku and cuddle Milo 12 times between you.", Kinds: []string{kindBongo, kindCuddle}, Target: 12, Pets: []string{petHaku, petMilo}, Treat: "a pinch of catnip"},
	{ID: "couch", Title: "Couch quiz", Desc: "Answer 8 photo-quiz questions right on the TV.", Kinds: []string{kindTVQuiz}, Target: 8, NeedsTV: true, Pets: []string{petMilo}, Treat: "a laser-dot chase"},
	{ID: "pixels", Title: "Paper to pixels", Desc: "Scan a recipe from a photo.", Kinds: []string{kindScanned}, Target: 1, Pets: []string{petHaku}, Treat: "a cosy blanket nest"},
	{ID: "planners", Title: "Round table", Desc: "Pick 5 dinners on the meal plan together.", Kinds: []string{kindPicked, kindPickedEveryday}, Target: 5, Since: "2026-12-14", Pets: []string{petMilo}, Treat: "a seat at the table (on a chair, technically)"},
	{ID: "greens", Title: "Green plates", Desc: "Pick 4 everyday dinners on the meal plan.", Kinds: []string{kindPickedEveryday}, Target: 4, Since: "2026-12-14", Pets: []string{petHaku}, Treat: "a pot of cat grass"},
}

// Toy is unlocked once a cat has had enough treats.
type Toy struct {
	ID       string `json:"id"`
	Pet      string `json:"pet"`
	Name     string `json:"name"`
	Desc     string `json:"desc"`
	Treats   int    `json:"treats"`
	Unlocked bool   `json:"unlocked"`
}

var toys = []Toy{
	{ID: "drum", Pet: petHaku, Name: "Bongo drum", Desc: "Haku's very own drum. He prefers being the drum.", Treats: 1},
	{ID: "cushion", Pet: petHaku, Name: "Sunny cushion", Desc: "A cushion that always seems to be in the sun.", Treats: 3},
	{ID: "blanket", Pet: petHaku, Name: "Heated blanket", Desc: "Haku may never get up again.", Treats: 6},
	{ID: "bowl", Pet: petHaku, Name: "Fish bowl", Desc: "His own bowl, so Milo's is safe. In theory.", Treats: 10},
	{ID: "throne", Pet: petHaku, Name: "Box throne", Desc: "A box fit for a chill king.", Treats: 15},
	{ID: "crown", Pet: petHaku, Name: "Tiny crown", Desc: "Worn while napping, mostly.", Treats: 25},
	{ID: "feather", Pet: petMilo, Name: "Feather wand", Desc: "Milo will chase this until the end of time.", Treats: 1},
	{ID: "tree", Pet: petMilo, Name: "Climbing tree", Desc: "Three levels of climbing, for one very busy cat.", Treats: 3},
	{ID: "tunnel", Pet: petMilo, Name: "Crinkle tunnel", Desc: "For ambushing Haku.", Treats: 6},
	{ID: "laser", Pet: petMilo, Name: "Laser dot", Desc: "The one red dot he'll never catch.", Treats: 10},
	{ID: "hammock", Pet: petMilo, Name: "Window hammock", Desc: "For a cuddle with the view.", Treats: 15},
	{ID: "cape", Pet: petMilo, Name: "Hero cape", Desc: "Zoomies, now with extra flair.", Treats: 25},
}

// Achievement is earned by a person (or the whole household).
type Achievement struct {
	ID    string   `json:"id"`
	Title string   `json:"title"`
	Desc  string   `json:"desc"`
	By    []string `json:"by"` // user ids; "household" for household ones
	// for member achievements: what counts, and how many
	kind   string
	target int
}

var memberAchievements = []Achievement{
	{ID: "first-tick", Title: "First tick", Desc: "Tick something off a list.", kind: kindBought, target: 1},
	{ID: "centurion", Title: "Centurion", Desc: "Tick off 100 things.", kind: kindBought, target: 100},
	{ID: "collector", Title: "Recipe collector", Desc: "Add 5 recipes.", kind: kindRecipe, target: 5},
	{ID: "chef", Title: "Head chef", Desc: "Cook 5 recipes from the book.", kind: kindCooked, target: 5},
	{ID: "spotter", Title: "Spotter", Desc: "Flag 10 things that ran out.", kind: kindFlagged, target: 10},
	{ID: "restocker", Title: "Restocker", Desc: "Restock 10 things.", kind: kindRestocked, target: 10},
	{ID: "scanner", Title: "Scanner", Desc: "Scan 3 recipes from photos.", kind: kindScanned, target: 3},
	{ID: "bongo", Title: "Bongo master", Desc: "Bongo Haku 50 times. He's into it.", kind: kindBongo, target: 50},
	{ID: "cuddle", Title: "Cuddle bug", Desc: "Cuddle Milo 50 times.", kind: kindCuddle, target: 50},
	{ID: "scribe", Title: "Scribe", Desc: "Write 10 notes.", kind: kindNote, target: 10},
	{ID: "streak", Title: "Every single day", Desc: "Do something in Hearth 7 days in a row.", kind: "streak", target: 7},
}

var householdAchievements = []Achievement{
	{ID: "full-week", Title: "Perfect week", Desc: "Finish all three quests in one week."},
	{ID: "quests-10", Title: "Questing household", Desc: "Finish 10 quests."},
	{ID: "toys-all", Title: "Spoiled rotten", Desc: "Unlock every toy for Haku and Milo."},
	{ID: "tv-buddy", Title: "Couch champions", Desc: "Answer 20 photo-quiz questions right on the TV."},
}

// Level titles, from a kitten up.
var levelTitles = []string{"Kitten", "Box inspector", "Sunbeam finder", "Counter jumper", "Zoomie pro", "Couch captain", "Top cat"}

// levelFor: level n needs 15·n·(n−1) points (0, 30, 90, 180, 300, …).
func levelFor(xp int) (level, floor, next int) {
	level = 1
	for 15*(level+1)*level <= xp {
		level++
	}
	return level, 15 * level * (level - 1), 15 * (level + 1) * level
}

func titleFor(level int) string {
	if level-1 < len(levelTitles) {
		return levelTitles[level-1]
	}
	return levelTitles[len(levelTitles)-1]
}

// event is one line of the activity log.
type event struct {
	User   string
	Kind   string
	Points int
	Paws   int
	Label  string
	At     time.Time
}

// Member is one person's side of the game.
type Member struct {
	ID         string         `json:"id"`
	Name       string         `json:"name"`
	XP         int            `json:"xp"`
	Level      int            `json:"level"`
	Title      string         `json:"title"`
	LevelFrom  int            `json:"levelFrom"`
	LevelTo    int            `json:"levelTo"`
	WeekPoints int            `json:"weekPoints"`
	Days       [7]int         `json:"days"` // points per day this week, Monday first
	Streak     int            `json:"streak"`
	BestStreak int            `json:"bestStreak"`
	Counts     map[string]int `json:"counts"`
}

// Pet is how Haku or Milo are doing.
type Pet struct {
	Name      string `json:"name"`
	Mood      string `json:"mood"`
	Line      string `json:"line"`
	Happiness int    `json:"happiness"`
	Treats    int    `json:"treats"`
	// Pets and bongos this week, so the cats can say who they like best.
	Fan string `json:"fan,omitempty"`
}

// FeedItem is a recent thing someone did.
type FeedItem struct {
	Who    string `json:"who"`
	Kind   string `json:"kind"`
	Label  string `json:"label"`
	Points int    `json:"points"`
	Paws   int    `json:"paws,omitempty"`
	At     string `json:"at"`
}

// Game is everything the game screens show.
type Game struct {
	Household    string         `json:"household"`
	WeekStart    string         `json:"weekStart"`
	Members      []Member       `json:"members"`
	Quests       []Quest        `json:"quests"`
	Pets         map[string]Pet `json:"pets"`
	Toys         []Toy          `json:"toys"`
	Achievements []Achievement  `json:"achievements"`
	Feed         []FeedItem     `json:"feed"`
	QuestsDone   int            `json:"questsDone"`
	TV           bool           `json:"tv"`
	TotalPoints  int            `json:"totalPoints"`
	// Paw points, the cats' shop and what they wear (paws.go).
	Paws     Paws       `json:"paws"`
	Shop     []ShopItem `json:"shop"`
	Wardrobe Wardrobe   `json:"wardrobe"`
	// Recap is how last week went (more.go); nil before there was one.
	Recap *Recap `json:"recap,omitempty"`
	// Upcoming is the next two weeks of the calendar, for the TV (dashboard only).
	Upcoming []Occurrence `json:"upcoming,omitempty"`
}

// weekStart is Monday 00:00 of the week t is in, in t's time zone.
func weekStart(t time.Time) time.Time {
	d := time.Date(t.Year(), t.Month(), t.Day(), 0, 0, 0, 0, t.Location())
	offset := (int(d.Weekday()) + 6) % 7 // Monday = 0
	return d.AddDate(0, 0, -offset)
}

// questsFor picks the week's three quests for a household, the same ones
// every time it's asked.
func questsFor(household string, week time.Time, tv bool) []Quest {
	var pool []Quest
	for _, q := range questPool {
		if (!q.NeedsTV || tv) && (q.Since == "" || week.Format("2006-01-02") >= q.Since) {
			pool = append(pool, q)
		}
	}
	h := fnv.New64a()
	h.Write([]byte(household + week.Format("2006-01-02")))
	seed := h.Sum64()
	picked := make([]Quest, 0, 3)
	used := map[int]bool{}
	for len(picked) < 3 && len(used) < len(pool) {
		i := int(seed % uint64(len(pool)))
		seed = seed*6364136223846793005 + 1442695040888963407
		if used[i] {
			continue
		}
		used[i] = true
		q := pool[i]
		q.Kinds = append([]string(nil), q.Kinds...)
		picked = append(picked, q)
	}
	return picked
}

// progress fills in a quest's progress from the week's events.
func progress(q Quest, week []event, members []string) Quest {
	match := func(k string) bool {
		for _, want := range q.Kinds {
			if k == want {
				return true
			}
		}
		return false
	}
	if q.PerMember {
		per := map[string]int{}
		for _, e := range week {
			if match(e.Kind) && e.User != "" {
				per[e.User]++
			}
		}
		q.Goal = len(members)
		for _, m := range members {
			if per[m] >= q.Target {
				q.Progress++
			}
		}
	} else {
		q.Goal = q.Target
		for _, e := range week {
			if match(e.Kind) {
				q.Progress++
			}
		}
	}
	if q.Progress >= q.Goal && q.Goal > 0 {
		q.Progress, q.Done = q.Goal, true
	}
	return q
}

// buildGame works the game out from a household's whole activity log.
func buildGame(household, householdName string, names map[string]string, memberIDs []string, events []event, tv bool, now time.Time) Game {
	sort.Slice(events, func(i, j int) bool { return events[i].At.Before(events[j].At) })
	thisWeek := weekStart(now)

	g := Game{Household: householdName, WeekStart: thisWeek.Format("2006-01-02"), Pets: map[string]Pet{}, TV: tv}

	// Treats: quests finished in every week since the first event.
	treats := map[string]int{}
	if len(events) > 0 {
		for w := weekStart(events[0].At); !w.After(thisWeek); w = w.AddDate(0, 0, 7) {
			end := w.AddDate(0, 0, 7)
			var inWeek []event
			for _, e := range events {
				if !e.At.Before(w) && e.At.Before(end) {
					inWeek = append(inWeek, e)
				}
			}
			done := 0
			for _, q := range questsFor(household, w, tv) {
				q = progress(q, inWeek, memberIDs)
				if q.Done {
					done++
					g.QuestsDone++
					for _, p := range q.Pets {
						treats[p]++
					}
				}
				if w.Equal(thisWeek) {
					g.Quests = append(g.Quests, q)
				}
			}
			if done == 3 {
				addHousehold(&g, "full-week")
			}
		}
	} else {
		for _, q := range questsFor(household, thisWeek, tv) {
			g.Quests = append(g.Quests, progress(q, nil, memberIDs))
		}
	}

	// Members.
	byUser := map[string][]event{}
	counts := map[string]int{}
	for _, e := range events {
		byUser[e.User] = append(byUser[e.User], e)
		counts[e.Kind]++
		g.TotalPoints += e.Points
	}
	for _, id := range memberIDs {
		m := Member{ID: id, Name: names[id], Counts: map[string]int{}}
		days := map[string]bool{}
		for _, e := range byUser[id] {
			m.XP += e.Points
			m.Counts[e.Kind]++
			days[e.At.Format("2006-01-02")] = true
			if !e.At.Before(thisWeek) {
				m.WeekPoints += e.Points
				if d := int(e.At.Sub(thisWeek).Hours() / 24); d >= 0 && d < 7 {
					m.Days[d] += e.Points
				}
			}
		}
		m.Streak, m.BestStreak = streaks(days, now)
		m.Level, m.LevelFrom, m.LevelTo = levelFor(m.XP)
		m.Title = titleFor(m.Level)
		g.Members = append(g.Members, m)
	}
	sort.SliceStable(g.Members, func(i, j int) bool { return g.Members[i].WeekPoints > g.Members[j].WeekPoints })

	// Toys.
	allToys := true
	for _, t := range toys {
		t.Unlocked = treats[t.Pet] >= t.Treats
		allToys = allToys && t.Unlocked
		g.Toys = append(g.Toys, t)
	}

	// Achievements.
	for _, a := range memberAchievements {
		a.By = []string{}
		for _, m := range g.Members {
			n := m.Counts[a.kind]
			if a.kind == "streak" {
				n = m.BestStreak
			}
			if n >= a.target {
				a.By = append(a.By, m.ID)
			}
		}
		g.Achievements = append(g.Achievements, a)
	}
	if g.QuestsDone >= 10 {
		addHousehold(&g, "quests-10")
	}
	if allToys {
		addHousehold(&g, "toys-all")
	}
	if counts[kindTVQuiz] >= 20 {
		addHousehold(&g, "tv-buddy")
	}
	for _, a := range householdAchievements {
		if !hasAchievement(g, a.ID) {
			a.By = []string{}
			g.Achievements = append(g.Achievements, a)
		}
	}

	g.Pets[petHaku] = petMood(petHaku, events, treats[petHaku], names, now)
	g.Pets[petMilo] = petMood(petMilo, events, treats[petMilo], names, now)

	// Feed: the latest 15, newest first.
	for i := len(events) - 1; i >= 0 && len(g.Feed) < 15; i-- {
		e := events[i]
		who := names[e.User]
		if e.User == "" {
			who = "The TV"
		}
		g.Feed = append(g.Feed, FeedItem{Who: who, Kind: e.Kind, Label: e.Label, Points: e.Points, Paws: e.Paws, At: e.At.UTC().Format(time.RFC3339)})
	}
	return g
}

func addHousehold(g *Game, id string) {
	if hasAchievement(*g, id) {
		return
	}
	for _, a := range householdAchievements {
		if a.ID == id {
			a.By = []string{"household"}
			g.Achievements = append(g.Achievements, a)
		}
	}
}

func hasAchievement(g Game, id string) bool {
	for _, a := range g.Achievements {
		if a.ID == id {
			return true
		}
	}
	return false
}

// streaks: days in a row up to today (or yesterday), and the longest run.
func streaks(days map[string]bool, now time.Time) (current, best int) {
	if len(days) == 0 {
		return 0, 0
	}
	var list []time.Time
	for d := range days {
		t, _ := time.ParseInLocation("2006-01-02", d, now.Location())
		list = append(list, t)
	}
	sort.Slice(list, func(i, j int) bool { return list[i].Before(list[j]) })
	run := 1
	best = 1
	for i := 1; i < len(list); i++ {
		if list[i].Sub(list[i-1]) <= 25*time.Hour {
			run++
		} else {
			run = 1
		}
		if run > best {
			best = run
		}
	}
	today := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, now.Location())
	last := list[len(list)-1]
	if today.Sub(last) <= 25*time.Hour {
		current = run
	}
	return current, best
}

// petMood says how a cat is doing, from the last two days and the time of day.
func petMood(pet string, events []event, treats int, names map[string]string, now time.Time) Pet {
	since := now.Add(-48 * time.Hour)
	recent, petting := 0, 0
	fans := map[string]int{}
	ownKind := kindBongo
	if pet == petMilo {
		ownKind = kindCuddle
	}
	for _, e := range events {
		if e.At.Before(since) {
			continue
		}
		recent += e.Points
		if e.Kind == ownKind {
			petting++
			if e.User != "" {
				fans[e.User]++
			}
		}
	}
	happiness := recent*2 + petting*4 + treats*3
	if happiness > 100 {
		happiness = 100
	}
	p := Pet{Name: "Haku", Happiness: happiness, Treats: treats}
	if pet == petMilo {
		p.Name = "Milo"
	}
	best := 0
	for u, n := range fans {
		if n > best || (n == best && names[u] < names[p.Fan]) {
			best, p.Fan = n, names[u]
		}
	}

	hour := now.Hour()
	night := hour >= 23 || hour < 6
	// Pick one of a few lines per mood, steadily for an hour at a time.
	pick := func(lines ...string) string { return lines[(now.YearDay()*24+hour)%len(lines)] }
	switch pet {
	case petHaku:
		switch {
		case night:
			p.Mood, p.Line = "asleep", pick("Haku is asleep, sprawled across as much sofa as possible.", "Haku is dreaming of tuna. Or of Milo's dinner.")
		case petting >= 3:
			p.Mood, p.Line = "bongoed", pick("Haku has been bongoed and is deeply, quietly pleased.", "Haku would like one more bongo. Then he'll pretend he didn't ask.")
		case recent >= 20:
			p.Mood, p.Line = "smug", pick("Haku is sitting right next to Milo's bowl. Purely by chance.", "Haku watched everyone being busy. Very satisfying, from the sofa.")
		case recent >= 5:
			p.Mood, p.Line = "chill", pick("Haku is chilling in a sunbeam, one paw stretched out.", "Haku is loafing. Do not disturb the loaf.")
		default:
			p.Mood, p.Line = "dozing", pick("Haku is dozing. He'd perk up for a bongo.", "Haku is keeping an eye on things, with both eyes closed.")
		}
	case petMilo:
		switch {
		case night:
			p.Mood, p.Line = "asleep", pick("Milo is curled up in a tight little donut.", "Milo is asleep, tail over his nose.")
		case petting >= 3:
			p.Mood, p.Line = "cuddly", pick("Milo is in full cuddle mode and purring like an engine.", "Milo wants to sit on whoever just cuddled him.")
		case recent >= 20:
			p.Mood, p.Line = "zoomies", pick("Milo has the zoomies and is chasing Haku around the flat.", "Milo is at the top of the cat tree, then the bookshelf, then who knows.")
		case recent >= 5:
			p.Mood, p.Line = "playful", pick("Milo is stalking a shopping list. It doesn't stand a chance.", "Milo is climbing things, because they're there.")
		default:
			p.Mood, p.Line = "waiting", pick("Milo is waiting by the door for someone to come and play.", "Milo would love a cuddle. And a snack. And another cuddle.")
		}
	}
	return p
}
