package admin

import (
	"context"
	"net/http"

	"github.com/ggmolly/belfast/internal/game"
)

func (server *Server) registerProjects(api apiFunc) {
	api("GET /api/commanders/{id}/island", server.handleIsland)
	api("POST /api/commanders/{id}/island", func(r *http.Request) (any, error) {
		return commanderEdit(server, r, server.Game.SetIsland)
	})
	api("POST /api/commanders/{id}/island/tasks/{task}/finish", server.otherEdit("task", server.Game.FinishIslandTask))
	api("POST /api/commanders/{id}/island/story/finish", server.commanderAction(server.Game.FinishIslandStory))
	api("POST /api/commanders/{id}/island/technologies/finish", server.commanderAction(server.Game.FinishIslandTechnologies))

	api("GET /api/commanders/{id}/identity", server.handleIdentity)
	api("POST /api/commanders/{id}/identity/values", func(r *http.Request) (any, error) {
		return commanderEdit(server, r, func(ctx context.Context, id uint32, body struct {
			Character uint32                   `json:"character"`
			Values    []game.IdentityValueEdit `json:"values"`
		}) (bool, error) {
			return server.Game.SetIdentityValues(ctx, id, body.Character, body.Values)
		})
	})
	api("POST /api/commanders/{id}/identity/collection", func(r *http.Request) (any, error) {
		return commanderEdit(server, r, func(ctx context.Context, id uint32, body struct {
			Character uint32   `json:"character"`
			Kind      string   `json:"kind"`
			IDs       []uint32 `json:"ids"`
			Unlocked  bool     `json:"unlocked"`
		}) (bool, error) {
			return server.Game.SetIdentityCollection(ctx, id, body.Character, body.Kind, body.IDs, body.Unlocked)
		})
	})
}

func (server *Server) handleIsland(r *http.Request) (any, error) {
	commander, err := server.commander(r)
	if err != nil {
		return nil, err
	}
	return server.Game.AdminIsland(r.Context(), commander.ID)
}

func (server *Server) handleIdentity(r *http.Request) (any, error) {
	commander, err := server.commander(r)
	if err != nil {
		return nil, err
	}
	return server.Game.AdminIdentity(r.Context(), commander.ID)
}
