export interface IslandTask {
  id: number
  type: number
  name: string
  series: string
  targets: { count: number; num: number }[]
}

export interface IslandView {
  exists: boolean
  name: string
  level: number
  max_level: number
  exp: number
  next: number
  funds: number
  season_pt: number
  storage: number
  max_storage: number
  plaza: number
  max_plaza: number
  technologies: number
  all_technologies: number
  available_technologies: number
  finished_tasks: number
  unfinished_story: number
  tasks: IslandTask[]
}

export const islandTaskTypes: Record<number, string> = { 1: 'Main', 2: 'Side', 3: 'Daily', 4: 'Weekly' }

export interface IdentityEntry {
  id: number
  name: string
  unlocked: boolean
}

export interface IdentityValue {
  kind: 'attr' | 'res' | 'favor'
  id: number
  name: string
  value: number
  min: number
  max: number
}

export interface IdentityGame {
  character: number
  name: string
  started: boolean
  games: number
  progress: string
  values: IdentityValue[]
  collections: { kind: string; entries: IdentityEntry[] }[]
}

export const collectionNames: Record<string, string> = {
  ending: 'Endings',
  memory: 'Memories',
  polaroid: 'Moments',
  secretary: 'Secretary',
  reading: 'Readings',
  talent: 'Talents',
  entry: 'Affixes',
}
