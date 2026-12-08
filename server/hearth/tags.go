package hearth

import (
	"sort"
	"strings"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
)

func dbxHousehold(hid string) dbx.Expression { return dbx.HashExp{"household": hid} }

func normalizeTag(t string) string {
	return strings.TrimPrefix(strings.Join(strings.Fields(strings.ToLower(t)), " "), "#")
}

func normalizeTags(tags []string) []string {
	seen := map[string]bool{}
	out := []string{}
	for _, t := range tags {
		n := normalizeTag(t)
		if n != "" && !seen[n] {
			seen[n] = true
			out = append(out, n)
		}
	}
	return out
}

// KnownTags lists the household's tags, most used first.
func KnownTags(recipes []*core.Record) []string {
	count := map[string]int{}
	for _, r := range recipes {
		var tags []string
		_ = r.UnmarshalJSONField("tags", &tags)
		for _, t := range normalizeTags(tags) {
			count[t]++
		}
	}
	out := make([]string, 0, len(count))
	for t := range count {
		out = append(out, t)
	}
	sort.Slice(out, func(i, j int) bool {
		if count[out[i]] != count[out[j]] {
			return count[out[i]] > count[out[j]]
		}
		return out[i] < out[j]
	})
	return out
}
