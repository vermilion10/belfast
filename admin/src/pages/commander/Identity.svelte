<script lang="ts">
  import { createQuery } from '@tanstack/svelte-query'
  import CommanderPage from '../../components/CommanderPage.svelte'
  import Panel from '../../components/Panel.svelte'
  import Seg from '../../components/Seg.svelte'
  import Stepper from '../../components/Stepper.svelte'
  import { fuzzy } from '../../lib/fuzzy'
  import { createCommanderWrite, get, keys } from '../../lib/query'
  import { collectionNames, type IdentityEntry, type IdentityGame, type IdentityValue } from '../../lib/projects'

  let { id }: { id: number } = $props()

  const query = createQuery(() => ({
    queryKey: keys.screen(id, 'identity'),
    queryFn: get<IdentityGame[]>(`/commanders/${id}/identity`),
  }))
  const { mutation: edit, run } = createCommanderWrite(() => id)

  let character = $state(0)
  let kind = $state('ending')
  let search = $state('')
  let edits = $state<Record<string, number>>({})

  const game = $derived(query.data?.find((g) => g.character === character))
  const collection = $derived(game?.collections.find((c) => c.kind === kind) ?? game?.collections[0])
  const shown = $derived(collection ? (search.trim() ? fuzzy(collection.entries, search, (entry: IdentityEntry) => [entry.name, entry.id]) : collection.entries) : [])
  const unlocked = $derived(collection?.entries.filter((entry) => entry.unlocked).length ?? 0)

  $effect(() => {
    void game
    edits = {}
  })
  const key = (value: IdentityValue) => `${value.kind}:${value.id}`
  const changed = $derived((game?.values ?? []).filter((value) => edits[key(value)] !== undefined && edits[key(value)] !== value.value))

  const saveValues = () =>
    run('/identity/values', `${game?.name} saved`, { character, values: changed.map((value) => ({ kind: value.kind, id: value.id, value: edits[key(value)] })) })
  const set = (ids: number[], next: boolean, what: string) => run('/identity/collection', `${what} ${next ? 'unlocked' : 'locked'}`, { character, kind: collection?.kind, ids, unlocked: next })
</script>

<CommanderPage {id} title="Project Identity">
  {#snippet children()}
    {#if query.data && game && collection}
      <div class="flex flex-col gap-[18px]">
        <Seg label="Character" bind:value={character} options={query.data.map((g) => ({ value: g.character, label: g.name }))} />
        <div class="grid grid-cols-1 items-start gap-[18px] xl:grid-cols-[minmax(0,1fr)_360px]">
          <Panel title={collectionNames[collection.kind] ?? collection.kind} sub={`${unlocked} / ${collection.entries.length}`}>
            {#snippet actions()}
              <button type="button" class="ip-btn ip-sm" disabled={edit.isPending || unlocked === collection!.entries.length} onclick={() => set(collection!.entries.filter((e) => !e.unlocked).map((e) => e.id), true, collectionNames[collection!.kind])}>Unlock all</button>
              <button type="button" class="ip-danger ip-sm" disabled={edit.isPending || !unlocked} onclick={() => set(collection!.entries.filter((e) => e.unlocked).map((e) => e.id), false, collectionNames[collection!.kind])}>Lock all</button>
            {/snippet}
            <div class="flex flex-col gap-2.5 p-2.5">
              <Seg boxes label="Collection" value={collection.kind} onchange={(next) => (kind = next)} options={game.collections.map((c) => ({ value: c.kind, label: collectionNames[c.kind] ?? c.kind }))} />
              {#if collection.entries.length > 12}<input class="ip-field" type="search" placeholder="Name or id" aria-label="Search" bind:value={search} />{/if}
              <ul class="m-0 grid max-h-[640px] list-none grid-cols-1 gap-1.5 overflow-y-auto p-0 lg:grid-cols-2">
                {#each shown as entry (entry.id)}
                  <li class="ip-row flex items-center gap-3 px-3 py-2">
                    <span class="flex min-w-0 flex-1 flex-col">
                      <span class="line-clamp-2 text-[17px] leading-tight">{entry.name || `#${entry.id}`}</span>
                      <span class="num text-sm text-dim">#{entry.id}</span>
                    </span>
                    {#if entry.unlocked}<span class="text-sm text-ok">Unlocked</span>{/if}
                    <button type="button" class={[entry.unlocked ? 'ip-danger' : 'ip-btn', 'ip-sm']} disabled={edit.isPending} onclick={() => set([entry.id], !entry.unlocked, entry.name || `#${entry.id}`)}>{entry.unlocked ? 'Lock' : 'Unlock'}</button>
                  </li>
                {:else}
                  <li class="px-3 py-2 text-dim">Nothing found</li>
                {/each}
              </ul>
            </div>
          </Panel>
          <section aria-labelledby="identity-h" class="ip-card">
            <div class="ip-card-head"><h2 id="identity-h" class="truncate">{game.name}</h2></div>
            <div class="ip-card-body">
              <p class="m-0 text-sm text-[#6b7386]">{game.started ? `${game.progress}, playthrough ${game.games}` : 'Not started yet: saving starts it'}</p>
              {#each game.values as value (key(value))}
                <div class="ip-strip">{(value.name || `#${value.id}`).toUpperCase()}</div>
                <Stepper label={value.name} bind:value={() => edits[key(value)] ?? value.value, (next) => (edits[key(value)] = next)} min={value.min} max={value.max} />
              {/each}
              <button type="button" class="ip-btn" disabled={edit.isPending || !changed.length} onclick={saveValues}>Save</button>
            </div>
          </section>
        </div>
      </div>
    {:else if query.error}
      <p class="text-bad">{query.error.message}</p>
    {/if}
  {/snippet}
</CommanderPage>
