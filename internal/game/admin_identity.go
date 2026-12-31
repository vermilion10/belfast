package game

import (
	"context"
	"fmt"
	"slices"
	"strings"
	"sync"

	"github.com/ggmolly/belfast/internal/db"
	"github.com/ggmolly/belfast/internal/gamedata"
)

const identityTB = 0

const (
	identityEnding    = "ending"
	identityMemory    = "memory"
	identityPolaroid  = "polaroid"
	identityReading   = "reading"
	identityTalent    = "talent"
	identityEntry     = "entry"
	identitySecretary = "secretary"

	identityAttr  = "attr"
	identityRes   = "res"
	identityFavor = "favor"
)

type IdentityEntry struct {
	ID       uint32 `json:"id"`
	Name     string `json:"name"`
	Unlocked bool   `json:"unlocked"`
}

type IdentityCollection struct {
	Kind    string          `json:"kind"`
	Entries []IdentityEntry `json:"entries"`
}

type IdentityValue struct {
	Kind  string `json:"kind"`
	ID    uint32 `json:"id"`
	Name  string `json:"name"`
	Value int64  `json:"value"`
	Min   int64  `json:"min"`
	Max   int64  `json:"max"`
}

type IdentityGame struct {
	Character   uint32               `json:"character"`
	Name        string               `json:"name"`
	Started     bool                 `json:"started"`
	Games       uint32               `json:"games"`
	Progress    string               `json:"progress"`
	Values      []IdentityValue      `json:"values"`
	Collections []IdentityCollection `json:"collections"`
}

type identityRow struct {
	Character uint32 `json:"character"`
	Name      string `json:"name"`
	Title     string `json:"title"`
	Desc      string `json:"desc"`
	Lua       string `json:"lua"`
}

func (row identityRow) label() string {
	for _, text := range []string{row.Name, row.Title, row.Desc} {
		if text = strings.Join(strings.Fields(text), " "); text != "" {
			return text
		}
	}
	return ""
}

type identityTables struct {
	attrs, resources, endings, memories, polaroids      map[uint32]identityRow
	attrs2, resources2, endings2, memories2, polaroids2 map[uint32]identityRow
	characters                                          map[uint32]identityRow
}

func identityTable(name string, table *map[uint32]identityRow) error {
	raw, err := gamedata.Table[map[string]any](name)
	if err != nil {
		return err
	}
	*table = make(map[uint32]identityRow, len(raw))
	for id, fields := range raw {
		text := func(key string) string {
			value, _ := fields[key].(string)
			return value
		}
		character, _ := fields["character"].(float64)
		(*table)[id] = identityRow{Character: uint32(character), Name: text("name"), Title: text("title"), Desc: text("desc"), Lua: text("lua")}
	}
	return nil
}

var loadIdentityTables = sync.OnceValues(func() (*identityTables, error) {
	tables := &identityTables{}
	for _, entry := range []struct {
		name  string
		table *map[uint32]identityRow
	}{
		{"child_attr", &tables.attrs}, {"child_resource", &tables.resources}, {"child_ending", &tables.endings},
		{"child_memory", &tables.memories}, {"child_polaroid", &tables.polaroids},
		{"child2_attr", &tables.attrs2}, {"child2_resource", &tables.resources2}, {"child2_ending", &tables.endings2},
		{"child2_memory", &tables.memories2}, {"child2_polaroid", &tables.polaroids2}, {"child2_data", &tables.characters},
	} {
		if err := identityTable(entry.name, entry.table); err != nil {
			return nil, err
		}
	}
	return tables, nil
})

const identityAttrMax = 90000

func identityEntries(rows map[uint32]identityRow, character uint32, unlocked func(id uint32) bool) []IdentityEntry {
	entries := []IdentityEntry{}
	for _, id := range sortedKeys(rows) {
		if row := rows[id]; row.Character == character {
			entries = append(entries, IdentityEntry{ID: id, Name: row.label(), Unlocked: unlocked(id)})
		}
	}
	return entries
}

func in(list []uint32) func(uint32) bool {
	return func(id uint32) bool { return slices.Contains(list, id) }
}

func (tables *identityTables) tb(state *educateState) IdentityGame {
	view := IdentityGame{Character: identityTB, Name: "TB", Started: state != nil}
	if state == nil {
		state = newEducateGame(nil)
	}
	view.Games = state.Games
	view.Progress = fmt.Sprintf("Month %d, week %d", state.Time.Month, state.Time.Week)
	for _, id := range educateAttrs {
		view.Values = append(view.Values, IdentityValue{Kind: identityAttr, ID: id, Name: tables.attrs[id].label(), Value: int64(state.Attrs[id]), Max: identityAttrMax})
	}
	for _, entry := range []struct{ id, value uint32 }{{educateResMoney, state.Money}, {educateResMood, state.Mood}, {educateResSite, state.Site}} {
		config := educateResources[entry.id]
		view.Values = append(view.Values, IdentityValue{Kind: identityRes, ID: entry.id, Name: tables.resources[entry.id].label(), Value: int64(entry.value), Min: max(config.Min, 0), Max: config.Max})
	}
	view.Values = append(view.Values, IdentityValue{Kind: identityFavor, Name: "Favor level", Value: int64(state.FavorLv), Min: 1, Max: int64(educateTB.FavorLevel)})
	view.Collections = []IdentityCollection{
		{Kind: identityEnding, Entries: identityEntries(tables.endings, 0, in(state.Endings))},
		{Kind: identityMemory, Entries: identityEntries(tables.memories, 0, in(state.Memories))},
		{Kind: identityPolaroid, Entries: identityEntries(tables.polaroids, 0, func(id uint32) bool { _, ok := state.Polaroids[id]; return ok })},
		{Kind: identitySecretary, Entries: []IdentityEntry{{ID: 1, Name: "TB as a secretary", Unlocked: state.Secretary}}},
	}
	return view
}

func identityBuffs(character, kind uint32, owned []uint32) []IdentityEntry {
	entries := []IdentityEntry{}
	for _, id := range sortedKeys(neBuffs) {
		if buff := neBuffs[id]; buff.Character == character && buff.Type == kind && buff.visible {
			entries = append(entries, IdentityEntry{ID: id, Name: strings.TrimSpace(buff.Name), Unlocked: slices.Contains(owned, id)})
		}
	}
	return entries
}

func (tables *identityTables) character(char uint32, ne *neGame, stories map[string]uint32, played map[uint32]bool) IdentityGame {
	view := IdentityGame{Character: char, Name: tables.characters[char].label(), Started: ne != nil}
	if ne == nil {
		ne = &neGame{neState: newNeGame(char, 0), perm: &nePermanent{Games: 1}}
	}
	if view.Name == "" {
		view.Name = fmt.Sprintf("#%d", char)
	}
	view.Games = max(ne.perm.Games, 1)
	view.Progress = fmt.Sprintf("Round %d of %d", ne.Round, ne.gameRounds())
	for _, id := range sortedKeys(neAttrs) {
		if config := neAttrs[id]; config.Character == char {
			view.Values = append(view.Values, IdentityValue{Kind: identityAttr, ID: id, Name: tables.attrs2[id].label(), Value: ne.Attrs[id], Min: config.Min, Max: config.Max})
		}
	}
	for _, id := range sortedKeys(neResources) {
		if config := neResources[id]; config.Character == char {
			view.Values = append(view.Values, IdentityValue{Kind: identityRes, ID: id, Name: tables.resources2[id].label(), Value: ne.Res[id], Min: config.Min, Max: config.Max})
		}
	}
	view.Values = append(view.Values, IdentityValue{Kind: identityFavor, Name: "Favor level", Value: int64(ne.FavorLv), Max: int64(neChars[char].FavorLevel)})
	view.Collections = []IdentityCollection{
		{Kind: identityEnding, Entries: identityEntries(tables.endings2, char, in(ne.perm.Endings))},
		{Kind: identityMemory, Entries: identityEntries(tables.memories2, char, func(id uint32) bool { return played[stories[tables.memories2[id].Lua]] })},
		{Kind: identityPolaroid, Entries: identityEntries(tables.polaroids2, char, in(ne.perm.Polaroids))},
	}
	for _, buffs := range []struct {
		kind string
		id   uint32
	}{{identityReading, neBuffTarot}, {identityTalent, neBuffTalent}, {identityEntry, neBuffEntry}} {
		if entries := identityBuffs(char, buffs.id, ne.perm.Archive); len(entries) > 0 {
			view.Collections = append(view.Collections, IdentityCollection{Kind: buffs.kind, Entries: entries})
		}
	}
	return view
}

func (game *Game) AdminIdentity(ctx context.Context, commanderID uint32) ([]IdentityGame, error) {
	tables, err := loadIdentityTables()
	if err != nil {
		return nil, err
	}
	state, err := loadEducate(ctx, game.DB.Queries, commanderID)
	if err != nil {
		return nil, err
	}
	stories := map[string]uint32{}
	if data, err := loadMemories(); err == nil {
		stories = data.stories
	}
	played, err := playedStories(ctx, game.DB.Queries, commanderID)
	if err != nil {
		return nil, err
	}
	views := []IdentityGame{tables.tb(state)}
	for _, char := range sortedKeys(neChars) {
		ne, err := loadNeGame(ctx, game.DB.Queries, commanderID, char)
		if err != nil {
			return nil, err
		}
		views = append(views, tables.character(char, ne, stories, played))
	}
	return views, nil
}

func setListed(list []uint32, id uint32, listed bool) []uint32 {
	if !listed {
		return slices.DeleteFunc(list, func(other uint32) bool { return other == id })
	}
	if slices.Contains(list, id) {
		return list
	}
	return append(list, id)
}

func (tx *Tx) identityTB(fn func(state *educateState) error) error {
	state, err := loadEducate(tx.ctx, tx.Queries, tx.commanderID)
	if err != nil {
		return err
	}
	if state == nil {
		state = newEducateGame(nil)
	}
	if err := fn(state); err != nil {
		return err
	}
	return saveEducate(tx.ctx, tx.Queries, tx.commanderID, state)
}

func (tx *Tx) identityCharacter(char uint32, fn func(ne *neGame) error) error {
	ne, err := loadNeGame(tx.ctx, tx.Queries, tx.commanderID, char)
	if err != nil {
		return err
	}
	if ne == nil {
		ne = &neGame{neState: newNeGame(char, 0), perm: &nePermanent{Games: 1}}
	}
	if err := fn(ne); err != nil {
		return err
	}
	return saveNeGame(tx.ctx, tx.Queries, tx.commanderID, ne)
}

func (game *Game) SetIdentityCollection(ctx context.Context, commanderID, character uint32, kind string, ids []uint32, unlocked bool) (bool, error) {
	tables, err := loadIdentityTables()
	if err != nil {
		return false, err
	}
	if _, ok := neChars[character]; !ok && character != identityTB {
		return false, adminRefused("no Project Identity character %d", character)
	}
	var known IdentityGame
	if character == identityTB {
		known = tables.tb(nil)
	} else {
		known = tables.character(character, nil, nil, nil)
	}
	i := slices.IndexFunc(known.Collections, func(collection IdentityCollection) bool { return collection.Kind == kind })
	if i < 0 {
		return false, adminRefused("%s has no %s collection", known.Name, kind)
	}
	for _, id := range ids {
		if !slices.ContainsFunc(known.Collections[i].Entries, func(entry IdentityEntry) bool { return entry.ID == id }) {
			return false, adminRefused("%s has no %s %d", known.Name, kind, id)
		}
	}
	var stories map[string]uint32
	if character != identityTB && kind == identityMemory {
		data, err := loadMemories()
		if err != nil {
			return false, adminRefused("%s", err)
		}
		stories = data.stories
	}
	return game.AdminWrite(ctx, commanderID, func(tx *Tx) error {
		if character == identityTB {
			return tx.identityTB(func(state *educateState) error {
				for _, id := range ids {
					switch kind {
					case identityEnding:
						state.Endings = setListed(state.Endings, id, unlocked)
						if !unlocked {
							state.Completed = setListed(state.Completed, id, false)
						}
					case identityMemory:
						state.Memories = setListed(state.Memories, id, unlocked)
					case identityPolaroid:
						if _, owned := state.Polaroids[id]; unlocked && !owned {
							state.Polaroids[id] = state.Time
						} else if !unlocked {
							delete(state.Polaroids, id)
						}
					case identitySecretary:
						state.Secretary = unlocked
					}
				}
				return nil
			})
		}
		return tx.identityCharacter(character, func(ne *neGame) error {
			for _, id := range ids {
				switch kind {
				case identityEnding:
					ne.perm.Endings = setListed(ne.perm.Endings, id, unlocked)
					ne.perm.Finished = setListed(ne.perm.Finished, id, unlocked)
				case identityPolaroid:
					ne.perm.Polaroids = setListed(ne.perm.Polaroids, id, unlocked)
				case identityReading, identityTalent, identityEntry:
					ne.perm.Archive = setListed(ne.perm.Archive, id, unlocked)
				case identityMemory:
					story, ok := stories[tables.memories2[id].Lua]
					if !ok {
						return adminRefused("memory %d has no story in the game data", id)
					}
					var err error
					if unlocked {
						err = tx.AddStory(tx.ctx, db.AddStoryParams{CommanderID: tx.commanderID, StoryID: story})
					} else {
						err = tx.ArchivesDeleteStory(tx.ctx, db.ArchivesDeleteStoryParams{CommanderID: tx.commanderID, StoryID: story})
					}
					if err != nil {
						return err
					}
				}
			}
			return nil
		})
	})
}

type IdentityValueEdit struct {
	Kind  string `json:"kind"`
	ID    uint32 `json:"id"`
	Value int64  `json:"value"`
}

func (game *Game) SetIdentityValues(ctx context.Context, commanderID, character uint32, edits []IdentityValueEdit) (bool, error) {
	tables, err := loadIdentityTables()
	if err != nil {
		return false, err
	}
	if _, ok := neChars[character]; !ok && character != identityTB {
		return false, adminRefused("no Project Identity character %d", character)
	}
	var known IdentityGame
	if character == identityTB {
		known = tables.tb(nil)
	} else {
		known = tables.character(character, nil, nil, nil)
	}
	for _, edit := range edits {
		i := slices.IndexFunc(known.Values, func(value IdentityValue) bool { return value.Kind == edit.Kind && value.ID == edit.ID })
		if i < 0 {
			return false, adminRefused("%s has no %s %d", known.Name, edit.Kind, edit.ID)
		}
		if value := known.Values[i]; edit.Value < value.Min || edit.Value > value.Max {
			return false, adminRefused("%s goes from %d to %d", value.Name, value.Min, value.Max)
		}
	}
	return game.AdminWrite(ctx, commanderID, func(tx *Tx) error {
		if character == identityTB {
			return tx.identityTB(func(state *educateState) error {
				for _, edit := range edits {
					value := uint32(edit.Value)
					switch {
					case edit.Kind == identityAttr:
						state.Attrs[edit.ID] = value
					case edit.Kind == identityFavor:
						state.FavorLv = value
					case edit.ID == educateResMoney:
						state.Money = value
					case edit.ID == educateResMood:
						state.Mood = value
					case edit.ID == educateResSite:
						state.Site = value
					}
				}
				return nil
			})
		}
		return tx.identityCharacter(character, func(ne *neGame) error {
			for _, edit := range edits {
				switch edit.Kind {
				case identityAttr:
					ne.Attrs[edit.ID] = edit.Value
				case identityRes:
					ne.Res[edit.ID] = edit.Value
				case identityFavor:
					ne.FavorLv = uint32(edit.Value)
				}
			}
			ne.clamp()
			return nil
		})
	})
}
