package game

import (
	"database/sql"
	"errors"
	"slices"

	"github.com/ggmolly/belfast/internal/db"
)

type ShipAugment struct {
	UID        uint32
	TemplateID uint32
}

func equipChain(id uint32) []uint32 {
	if id == 0 {
		return nil
	}
	start := id
	for range 64 {
		config, ok := equipTemplates[start]
		if !ok || config.Prev == 0 {
			break
		}
		start = config.Prev
	}
	var chain []uint32
	for next := start; next != 0 && len(chain) < 64; {
		chain = append(chain, next)
		config, ok := equipTemplates[next]
		if !ok || slices.Contains(chain, config.Next) {
			break
		}
		next = config.Next
	}
	return chain
}

func augmentTemplatesFor(ship db.Ship) []uint32 {
	var ids []uint32
	for id, config := range spweapons {
		if config.Prev == 0 && config.fits(ship) {
			ids = append(ids, id)
		}
	}
	slices.Sort(ids)
	return ids
}

func (tx *Tx) shipAugment(ship db.Ship) (*ShipAugment, []ShipAugment, error) {
	var worn *ShipAugment
	uid, err := tx.GetShipSpWeapon(tx.ctx, ship.ID)
	switch {
	case err == nil:
		row, err := tx.GetSpWeapon(tx.ctx, db.GetSpWeaponParams{CommanderID: tx.commanderID, ID: uid})
		if err != nil {
			return nil, nil, err
		}
		worn = &ShipAugment{UID: row.ID, TemplateID: row.TemplateID}
	case !errors.Is(err, sql.ErrNoRows):
		return nil, nil, err
	}
	bag, err := tx.ListBagSpWeapons(tx.ctx, tx.commanderID)
	if err != nil {
		return nil, nil, err
	}
	fits := []ShipAugment{}
	for _, row := range bag {
		if config, ok := spweapons[row.TemplateID]; ok && config.fits(ship) {
			fits = append(fits, ShipAugment{UID: row.ID, TemplateID: row.TemplateID})
		}
	}
	return worn, fits, nil
}

func (tx *Tx) editShipGearPlus(ship db.Ship, plus map[uint32]uint32) error {
	if len(plus) == 0 {
		return nil
	}
	slots, err := shipEquipments(tx.ctx, tx.Queries, tx.commanderID, ship.ID)
	if err != nil {
		return err
	}
	for pos, level := range plus {
		i := slices.IndexFunc(slots, func(slot db.ShipEquipment) bool { return slot.Pos == pos })
		if i < 0 || slots[i].EquipID == 0 {
			return adminRefused("slot %d holds no equipment", pos)
		}
		chain := equipChain(slots[i].EquipID)
		if int(level) >= len(chain) {
			return adminRefused("the equipment in slot %d goes up to +%d", pos, max(len(chain), 1)-1)
		}
		next := chain[level]
		if next == slots[i].EquipID {
			continue
		}
		if !fitsSlot(ship.TemplateID, next, pos) {
			return adminRefused("equipment %d doesn't fit slot %d", next, pos)
		}
		if err := tx.SetShipEquipment(tx.ctx, db.SetShipEquipmentParams{ShipID: ship.ID, Pos: pos, EquipID: next, SkinID: slots[i].SkinID}); err != nil {
			return err
		}
	}
	return nil
}

func (tx *Tx) editShipAugment(ship db.Ship, uid *uint32, templateID uint32) error {
	if templateID != 0 {
		config, ok := spweapons[templateID]
		if !ok {
			return adminRefused("no augment %d", templateID)
		}
		if !config.fits(ship) {
			return adminRefused("augment %d doesn't fit this ship", templateID)
		}
		attr1, attr2 := rollSpWeapon(config, 0)
		row, err := tx.CreateSpWeapon(tx.ctx, db.CreateSpWeaponParams{CommanderID: tx.commanderID, TemplateID: templateID, Attr1: attr1, Attr2: attr2})
		if err != nil {
			return err
		}
		uid = &row.ID
	}
	if uid == nil {
		return nil
	}
	if *uid == 0 {
		return tx.UnequipShipSpWeapon(tx.ctx, ship.ID)
	}
	row, err := tx.GetSpWeapon(tx.ctx, db.GetSpWeaponParams{CommanderID: tx.commanderID, ID: *uid})
	if errors.Is(err, sql.ErrNoRows) {
		return adminRefused("no augment module %d", *uid)
	} else if err != nil {
		return err
	}
	if config, ok := spweapons[row.TemplateID]; !ok || !config.fits(ship) {
		return adminRefused("augment %d doesn't fit this ship", row.TemplateID)
	}
	if wearer, err := tx.GetSpWeaponShip(tx.ctx, row.ID); err == nil {
		if wearer == ship.ID {
			return nil
		}
		if err := tx.UnequipShipSpWeapon(tx.ctx, wearer); err != nil {
			return err
		}
	} else if !errors.Is(err, sql.ErrNoRows) {
		return err
	}
	if err := tx.UnequipShipSpWeapon(tx.ctx, ship.ID); err != nil {
		return err
	}
	return tx.EquipSpWeapon(tx.ctx, db.EquipSpWeaponParams{ShipID: ship.ID, SpweaponID: row.ID})
}
