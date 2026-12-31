package game

import (
	"context"
	"slices"
	"strings"
	"sync"

	"google.golang.org/protobuf/proto"

	"github.com/ggmolly/belfast/internal/gamedata"
	"github.com/ggmolly/belfast/internal/protobuf"
)

type AdminIslandTarget struct {
	Count uint32 `json:"count"`
	Num   uint32 `json:"num"`
}

type AdminIslandTask struct {
	ID      uint32              `json:"id"`
	Type    uint32              `json:"type"`
	Name    string              `json:"name"`
	Series  string              `json:"series"`
	Targets []AdminIslandTarget `json:"targets"`
}

type AdminIsland struct {
	Exists       bool              `json:"exists"`
	Name         string            `json:"name"`
	Level        uint32            `json:"level"`
	MaxLevel     uint32            `json:"max_level"`
	Exp          uint32            `json:"exp"`
	Next         uint32            `json:"next"`
	Funds        uint32            `json:"funds"`
	SeasonPt     uint32            `json:"season_pt"`
	Storage      uint32            `json:"storage"`
	MaxStorage   uint32            `json:"max_storage"`
	Plaza        uint32            `json:"plaza"`
	MaxPlaza     uint32            `json:"max_plaza"`
	Technologies int               `json:"technologies"`
	AllTechs     int               `json:"all_technologies"`
	Available    int               `json:"available_technologies"`
	Finished     int               `json:"finished_tasks"`
	Story        int               `json:"unfinished_story"`
	Tasks        []AdminIslandTask `json:"tasks"`
}

type AdminIslandEdit struct {
	Level    uint32 `json:"level"`
	Exp      uint32 `json:"exp"`
	Funds    uint32 `json:"funds"`
	SeasonPt uint32 `json:"season_pt"`
	Storage  uint32 `json:"storage"`
	Plaza    uint32 `json:"plaza"`
}

type islandTaskName struct {
	Name   string `json:"name"`
	Series string `json:"series_name"`
}

var loadIslandTaskNames = sync.OnceValues(func() (map[uint32]islandTaskName, error) {
	return gamedata.Table[islandTaskName]("island_task")
})

func islandMaxStorage() uint32 {
	var level uint32
	for id := range islandStorages {
		level = max(level, id)
	}
	return level
}

func (state *islandState) availableTechs() []uint32 {
	var ids []uint32
	for _, id := range sortedKeys(productionTechs) {
		config := productionTechs[id]
		if config.once() && state.techFinished(id) == 0 && config.IslandLevel <= state.public().GetLevel() {
			ids = append(ids, id)
		}
	}
	return ids
}

func (game *Game) AdminIsland(ctx context.Context, commanderID uint32) (AdminIsland, error) {
	state, err := readIsland(ctx, game.DB.Queries, commanderID)
	if err != nil {
		return AdminIsland{}, err
	}
	names, err := loadIslandTaskNames()
	if err != nil {
		return AdminIsland{}, err
	}
	view := AdminIsland{
		Exists: state != nil, MaxLevel: islandMaxLevel, MaxStorage: islandMaxStorage(),
		MaxPlaza: uint32(len(islandSocialConfig.agoraCost)) + 1, Tasks: []AdminIslandTask{},
	}
	for _, tech := range productionTechs {
		if tech.once() {
			view.AllTechs++
		}
	}
	if state == nil {
		return view, nil
	}
	public, private := state.public(), state.private()
	view.Name = public.GetName()
	view.Level, view.Exp, view.Next = public.GetLevel(), public.GetExp(), islandLevels[public.GetLevel()].Exp
	view.Funds, view.SeasonPt = state.islandItemCount(islandItemFunds), private.GetSeason().GetPt()
	view.Storage, view.Plaza = public.GetStorageLevel(), public.GetAgoraLevel()
	view.Available = len(state.availableTechs())
	view.Technologies = len(public.GetTech().GetFinishList())
	view.Story = len(state.unfinishedStory())
	view.Finished = len(public.GetTaskInfo().GetTaskIdListFinish())
	for _, task := range public.GetTaskInfo().GetTaskList() {
		config, ok := islandTasks[task.GetId()]
		if !ok {
			continue
		}
		row := AdminIslandTask{
			ID: task.GetId(), Type: config.Type, Targets: []AdminIslandTarget{},
			Name: strings.TrimSpace(names[task.GetId()].Name), Series: strings.TrimSpace(names[task.GetId()].Series),
		}
		for _, target := range config.Targets {
			var count uint32
			for _, process := range task.GetProcessList() {
				if process.GetTargetId() == target {
					count = process.GetTargetCount()
				}
			}
			row.Targets = append(row.Targets, AdminIslandTarget{Count: count, Num: islandTaskTargets[target].Num})
		}
		view.Tasks = append(view.Tasks, row)
	}
	return view, nil
}

func (state *islandState) setIslandItem(id, count uint32) {
	private := state.private()
	private.ItemList = slices.DeleteFunc(private.ItemList, func(item *protobuf.PB_ISLAND_ITEM) bool { return item.GetId() == id })
	if count > 0 {
		state.addIslandItem(id, count)
	}
}

func (game *Game) SetIsland(ctx context.Context, commanderID uint32, edit AdminIslandEdit) (bool, error) {
	config, ok := islandLevels[edit.Level]
	switch {
	case !ok || edit.Level > islandMaxLevel:
		return false, adminRefused("the island's level goes from 1 to %d", islandMaxLevel)
	case edit.Level < islandMaxLevel && edit.Exp >= config.Exp:
		return false, adminRefused("level %d needs less than %d development EXP", edit.Level, config.Exp)
	case edit.Storage == 0 || edit.Storage > islandMaxStorage():
		return false, adminRefused("the warehouse's level goes from 1 to %d", islandMaxStorage())
	case edit.Plaza == 0 || int(edit.Plaza) > len(islandSocialConfig.agoraCost)+1:
		return false, adminRefused("the plaza's level goes from 1 to %d", len(islandSocialConfig.agoraCost)+1)
	}
	return game.AdminWrite(ctx, commanderID, func(tx *Tx) error {
		state, err := tx.island()
		if err != nil {
			return err
		}
		public := state.public()
		if private := state.private(); private.Season != nil {
			private.Season.Pt = proto.Uint32(edit.SeasonPt)
		}
		state.setIslandItem(islandItemFunds, edit.Funds)
		public.StorageLevel, public.AgoraLevel = proto.Uint32(edit.Storage), proto.Uint32(edit.Plaza)
		for public.GetLevel() < edit.Level {
			if err := tx.islandLevelUp(state); err != nil {
				return err
			}
		}
		public.Level, public.Exp = proto.Uint32(edit.Level), proto.Uint32(edit.Exp)
		if edit.Level == islandMaxLevel {
			public.Exp = proto.Uint32(0)
		}
		return nil
	})
}

func (game *Game) FinishIslandTask(ctx context.Context, commanderID, id uint32) (bool, error) {
	return game.AdminWrite(ctx, commanderID, func(tx *Tx) error {
		state, err := tx.island()
		if err != nil {
			return err
		}
		if islandTask(state, id) == nil {
			return adminRefused("the island has no task %d running", id)
		}
		if err := tx.forceIslandTask(state, id); err != nil {
			return err
		}
		return tx.redeemIslandExp(state, 0)
	})
}

func (tx *Tx) forceIslandTask(state *islandState, id uint32) error {
	running := islandTask(state, id)
	if running == nil {
		running = &protobuf.PB_TASK{Id: proto.Uint32(id), Timestamp: proto.Uint32(uint32(serverNow().Unix()))}
		state.public().TaskInfo.TaskList = append(state.public().TaskInfo.TaskList, running)
	}
	for _, target := range islandTasks[id].Targets {
		config := islandTaskTargets[target]
		if config.Type == IslandTargetRecycle && len(config.params) > 0 {
			if held := state.islandItemCount(config.params[0]); held < config.Num {
				state.addIslandItem(config.params[0], config.Num-held)
			}
		}
		islandTaskProgress(running, target).TargetCount = proto.Uint32(config.Num)
	}
	_, err := submitIslandTask(tx, state, id)
	return err
}

func (state *islandState) unfinishedStory() []uint32 {
	var ids []uint32
	for _, id := range sortedKeys(islandTasks) {
		if islandTasks[id].Type == islandTaskMain && !slices.Contains(state.public().GetTaskInfo().GetTaskIdListFinish(), id) {
			ids = append(ids, id)
		}
	}
	return ids
}

func (game *Game) FinishIslandStory(ctx context.Context, commanderID uint32) (bool, error) {
	return game.AdminWrite(ctx, commanderID, func(tx *Tx) error {
		state, err := tx.island()
		if err != nil {
			return err
		}
		ids := state.unfinishedStory()
		if len(ids) == 0 {
			return adminRefused("the main story is finished")
		}
		for _, id := range ids {
			if err := tx.forceIslandTask(state, id); err != nil {
				return err
			}
		}
		return tx.redeemIslandExp(state, 0)
	})
}

func (game *Game) FinishIslandTechnologies(ctx context.Context, commanderID uint32) (bool, error) {
	return game.AdminWrite(ctx, commanderID, func(tx *Tx) error {
		state, err := tx.island()
		if err != nil {
			return err
		}
		ids := state.availableTechs()
		if len(ids) == 0 {
			return adminRefused("every technology up to the island's level is finished")
		}
		for _, id := range ids {
			drops, err := tx.finishTech(state, id)
			if err != nil {
				return err
			}
			if ability := productionFormulas[productionTechs[id].FormulaID].UnlockType; ability != 0 {
				drops = append(drops, dropInfo(dropTypeIslandAbility, ability, 1))
			}
			if err := tx.grantDrops(drops); err != nil {
				return err
			}
		}
		return nil
	})
}
