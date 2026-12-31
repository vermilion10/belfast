package admin

import "net/http"

// apiFunc registers a JSON API handler behind the session (see authed).
type apiFunc func(pattern string, handler func(*http.Request) (any, error))

// registerAreas registers each back-office area's API.
func (server *Server) registerAreas(api apiFunc) {
	server.registerOverview(api)
	server.registerPlayers(api)
	server.registerDock(api)
	server.registerProgress(api)
	server.registerLife(api)
	server.registerProjects(api)
	server.registerSocial(api)
	server.registerWorld(api)
	server.registerMeta(api)
	server.registerMetaShips(api)
	server.registerBackyard(api)
	server.registerShops(api)
	server.registerArchives(api)
	server.registerActivities(api)
	server.registerModeration(api)
	server.registerContent(api)
	server.registerServer(api)
}
