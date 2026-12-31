package game

import (
	"encoding/json"
	"slices"
	"time"

	"google.golang.org/protobuf/proto"

	"github.com/ggmolly/belfast/internal/db"
	"github.com/ggmolly/belfast/internal/gamedata"
	"github.com/ggmolly/belfast/internal/protobuf"
)

const (
	activityTypeLevelAward      = 4
	activityTypeNPCCollection   = 15
	activityTypeStoryAward      = 59
	activityTypeBuySkinGiveGift = 138
)

const TaskSubEnterIsland = 350

type levelAwardConfig struct {
	FrontDrops [][]json.RawMessage `json:"front_drops"`
}

type chapterAwardConfig struct {
	Chapters []uint32     `json:"chapter"`
	Awards   [][][]uint32 `json:"award_display"`
}

type taskTriggerConfig struct {
	TaskID  uint32 `json:"task_id"`
	GroupID uint32 `json:"group_id"`
}

type skinGiftConfig struct {
	count uint32
	award []uint32
	skins []uint32
}

var (
	levelAwardConfigs   map[uint32]levelAwardConfig
	chapterAwardConfigs map[uint32]chapterAwardConfig
	secretaryTaskGroups map[uint32]uint32
)

func loadActivityClaimData() error {
	var triggers map[uint32]taskTriggerConfig
	err := gamedata.LoadAll(
		gamedata.Load("activity_level_award", &levelAwardConfigs),
		gamedata.Load("activity_event_chapter_award", &chapterAwardConfigs),
		gamedata.Load("task_data_trigger", &triggers),
	)
	if err != nil {
		return err
	}
	secretaryTaskGroups = make(map[uint32]uint32, len(triggers))
	for _, trigger := range triggers {
		if trigger.GroupID != 0 {
			secretaryTaskGroups[trigger.TaskID] = trigger.GroupID
		}
	}
	return nil
}

func (config levelAwardConfig) drops(level uint32) [][]uint32 {
	for _, entry := range config.FrontDrops {
		var at uint32
		if len(entry) == 0 || json.Unmarshal(entry[0], &at) != nil || at != level {
			continue
		}
		var drops [][]uint32
		for _, raw := range entry[1:] {
			var drop []uint32
			if json.Unmarshal(raw, &drop) == nil {
				drops = append(drops, drop)
			}
		}
		return drops
	}
	return nil
}

func (config chapterAwardConfig) drops(chapter uint32) [][]uint32 {
	i := slices.Index(config.Chapters, chapter)
	if i < 0 || i >= len(config.Awards) {
		return nil
	}
	return config.Awards[i]
}

func (config activityConfig) skinGift() (skinGiftConfig, bool) {
	var gift skinGiftConfig
	var parts []json.RawMessage
	if json.Unmarshal(config.ConfigData, &parts) != nil || len(parts) < 3 ||
		json.Unmarshal(parts[0], &gift.count) != nil ||
		json.Unmarshal(parts[1], &gift.award) != nil ||
		json.Unmarshal(parts[2], &gift.skins) != nil {
		return skinGiftConfig{}, false
	}
	return gift, len(gift.award) >= 3
}

func (tx *Tx) claimActivity(config activityConfig, arg uint32, now time.Time) ([]*protobuf.DROPINFO, error) {
	state, err := activityState(tx.ctx, tx.Queries, tx.commanderID, config)
	if err != nil {
		return nil, err
	}
	var drops [][]uint32
	switch config.Type {
	case activityTypeLevelAward:
		commander, err := tx.GetCommander(tx.ctx, tx.commanderID)
		if err != nil {
			return nil, err
		}
		drops = levelAwardConfigs[config.ConfigID].drops(arg)
		if drops == nil || commander.Level < arg || slices.Contains(state.Data1List, arg) {
			return nil, errRefused
		}
		state.Data1List = append(state.Data1List, arg)
	case activityTypeStoryAward:
		progress, err := chapterProgress(tx.ctx, tx.Queries, tx.commanderID, arg)
		if err != nil {
			return nil, err
		}
		drops = chapterAwardConfigs[config.ConfigID].drops(arg)
		if drops == nil || progress.Progress < 100 || slices.Contains(state.Data1List, arg) {
			return nil, errRefused
		}
		state.Data1List = append(state.Data1List, arg)
	case activityTypeBuySkinGiveGift:
		gift, ok := config.skinGift()
		if !ok || state.Data1 != 0 {
			return nil, errRefused
		}
		owned, err := ownedSkins(tx.ctx, tx.Queries, tx.commanderID, now)
		if err != nil {
			return nil, err
		}
		var count uint32
		for _, skin := range gift.skins {
			if end, ok := owned[skin]; ok && end == 0 {
				count++
			}
		}
		if count < gift.count {
			return nil, errRefused
		}
		drops, state.Data1 = [][]uint32{gift.award}, 1
	case activityTypeNPCCollection:
		if state.Data1 != 0 {
			return nil, errRefused
		}
		if _, ok := ownableShip(config.ConfigID); !ok {
			return nil, errRefused
		}
		ships, err := tx.ListShipsByCommander(tx.ctx, tx.commanderID)
		if err != nil {
			return nil, err
		}
		group := shipGroup(config.ConfigID)
		if !slices.ContainsFunc(ships, func(ship db.Ship) bool { return shipGroup(ship.TemplateID) == group }) {
			drops = [][]uint32{{dropTypeShip, config.ConfigID, 1}}
		}
		state.Data1 = 1
	default:
		return nil, errRefused
	}
	awards := configDrops(drops)
	if err := tx.grantDrops(awards); err != nil {
		return nil, err
	}
	return awards, tx.SaveActivity(tx.ctx, db.SaveActivityParams(state))
}

func (tx *Tx) triggerSecretaryTask(id, group uint32) (*protobuf.TASK_ADD, error) {
	ships, err := tx.ListShipsByCommander(tx.ctx, tx.commanderID)
	if err != nil {
		return nil, err
	}
	if !slices.ContainsFunc(ships, func(ship db.Ship) bool { return shipGroup(ship.TemplateID) == group }) {
		return nil, errRefused
	}
	added, err := acceptTasks(tx.ctx, tx.Queries, tx.commanderID, []uint32{id}, uint32(time.Now().Unix()))
	if err != nil {
		return nil, err
	}
	if added == nil {
		return nil, errRefused
	}
	return added.Info[0], nil
}

func islandSignTask(id uint32) bool {
	return taskConfigs[id].SubType == TaskSubEnterIsland
}

func islandSignTasks(activity *taskActivity, claimedAt uint32, now time.Time) {
	claimedToday := claimedAt != 0 && sameServerDay(time.Unix(int64(claimedAt), 0), now)
	open := !claimedToday
	activity.tasks = slices.DeleteFunc(activity.tasks, func(task activityTask) bool {
		if task.finished || !islandSignTask(task.taskID) {
			return false
		}
		if open {
			open = false
			return false
		}
		return true
	})
}

func (tx *Tx) islandSignClaimed(actID uint32, now time.Time) error {
	state, err := activityState(tx.ctx, tx.Queries, tx.commanderID, activityConfigs[actID])
	if err != nil {
		return err
	}
	state.Data2 = uint32(now.Unix())
	return tx.SaveActivity(tx.ctx, db.SaveActivityParams(state))
}

func (tx *Tx) shipTaskProgress() (*protobuf.SC_20002, error) {
	tasks, err := tx.ListTasks(tx.ctx, tx.commanderID)
	if err != nil {
		return nil, err
	}
	if !slices.ContainsFunc(tasks, func(task db.ListTasksRow) bool { return taskShipSubTypes[taskConfigs[task.TaskID].SubType] }) {
		return nil, nil
	}
	ships, err := tx.ListShipsByCommander(tx.ctx, tx.commanderID)
	if err != nil {
		return nil, err
	}
	push := &protobuf.SC_20002{}
	for _, task := range tasks {
		config := taskConfigs[task.TaskID]
		if !taskShipSubTypes[config.SubType] {
			continue
		}
		value := shipTaskValue(config, ships)
		if value <= task.Progress {
			continue
		}
		if err := tx.SetTaskProgress(tx.ctx, db.SetTaskProgressParams{Progress: value, CommanderID: tx.commanderID, TaskID: task.TaskID}); err != nil {
			return nil, err
		}
		push.Info = append(push.Info, &protobuf.TASK_PROGRESS{Id: proto.Uint32(task.TaskID), Progress: proto.Uint32(value)})
	}
	if len(push.Info) == 0 {
		return nil, nil
	}
	return push, nil
}

func shipTaskValue(config taskConfig, ships []db.Ship) uint32 {
	var best uint32
	for _, ship := range ships {
		group, star := shipGroup(ship.TemplateID), ownableShips[ship.TemplateID].Star
		if config.SubType == TaskSubFullLimitBreak {
			for _, id := range config.target.ids {
				if shipGroup(id) == group && star >= ownableShips[id].Star {
					best = 1
				}
			}
			continue
		}
		if !config.target.matches(group) {
			continue
		}
		switch config.SubType {
		case TaskSubShipStar:
			best = max(best, star)
		case TaskSubShipAffinity:
			best = max(best, ship.Intimacy)
		case TaskSubShipLevel:
			best = max(best, ship.Level)
		}
	}
	return min(best, config.TargetNum)
}
