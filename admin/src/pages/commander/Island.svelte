<script lang="ts">
  import { createQuery } from '@tanstack/svelte-query'
  import CommanderPage from '../../components/CommanderPage.svelte'
  import Panel from '../../components/Panel.svelte'
  import Stepper from '../../components/Stepper.svelte'
  import { count } from '../../lib/format'
  import { createCommanderWrite, get, keys } from '../../lib/query'
  import { islandTaskTypes, type IslandView } from '../../lib/projects'

  let { id }: { id: number } = $props()

  const query = createQuery(() => ({
    queryKey: keys.screen(id, 'island'),
    queryFn: get<IslandView>(`/commanders/${id}/island`),
  }))
  const data = $derived(query.data)
  const { mutation: edit, run } = createCommanderWrite(() => id)

  let level = $state(1)
  let exp = $state(0)
  let funds = $state(0)
  let seasonPt = $state(0)
  let storage = $state(1)
  let plaza = $state(1)
  $effect(() => {
    if (!data?.exists) return
    level = data.level
    exp = data.exp
    funds = data.funds
    seasonPt = data.season_pt
    storage = data.storage
    plaza = data.plaza
  })
  const changed = $derived(
    !!data && (level !== data.level || exp !== data.exp || funds !== data.funds || seasonPt !== data.season_pt || storage !== data.storage || plaza !== data.plaza),
  )

  function pickLevel(next: number) {
    if (next !== level) exp = 0
    level = next
  }
  const save = () => run('/island', 'Island saved', { level, exp: level === data?.max_level ? 0 : exp, funds, season_pt: seasonPt, storage, plaza })
</script>

<CommanderPage {id} title="Island">
  {#snippet children()}
    {#if data?.exists}
      <div class="grid grid-cols-1 items-start gap-[18px] xl:grid-cols-[minmax(0,1fr)_360px]">
        <Panel title="Running tasks" sub={`${count(data.finished_tasks)} finished`}>
          <ul class="m-0 flex list-none flex-col gap-1.5 p-2.5">
            {#each data.tasks as task (task.id)}
              <li class="ip-row flex flex-wrap items-center gap-3 px-3 py-2">
                <span class="ip-tag bg-strip text-soft">{islandTaskTypes[task.type] ?? 'Other'}</span>
                <span class="flex min-w-0 flex-1 basis-40 flex-col">
                  <span class="text-[17px] leading-tight">{task.name || `#${task.id}`}</span>
                  <span class="truncate text-[13px] text-dim">{task.series} #{task.id}</span>
                </span>
                <span class="num text-lg">{task.targets.map((t) => `${count(t.count)}/${count(t.num)}`).join(' · ')}</span>
                <button type="button" class="ip-btn ip-sm" disabled={edit.isPending} onclick={() => run(`/island/tasks/${task.id}/finish`, `${task.name || 'Task'} finished`)}>Finish</button>
              </li>
            {:else}
              <li class="px-3 py-2 text-dim">No task running. The game accepts the next ones when the commander enters the island.</li>
            {/each}
          </ul>
        </Panel>
        <div class="flex flex-col gap-[18px]">
          <section aria-labelledby="island-h" class="ip-card">
            <div class="ip-card-head"><h2 id="island-h" class="truncate">{data.name || 'Island'}</h2></div>
            <div class="ip-card-body">
              <div class="ip-strip">LEVEL (MAX {data.max_level})</div>
              <Stepper label="Level" bind:value={() => level, pickLevel} min={1} max={data.max_level} />
              {#if level < data.max_level}
                <div class="ip-strip">DEVELOPMENT EXP</div>
                <Stepper label="Development EXP" bind:value={exp} min={0} max={level === data.level ? Math.max(data.next - 1, 0) : undefined} />
              {/if}
              <div class="ip-strip">DEVELOPMENT FUNDS</div>
              <Stepper label="Development Funds" bind:value={funds} min={0} />
              <div class="ip-strip">SEASON POINTS</div>
              <Stepper label="Season points" bind:value={seasonPt} min={0} />
              {#if data.max_storage > 1}
                <div class="ip-strip">WAREHOUSE LEVEL</div>
                <Stepper label="Warehouse level" bind:value={storage} min={1} max={data.max_storage} />
              {/if}
              <div class="ip-strip">PLAZA LEVEL</div>
              <Stepper label="Plaza level" bind:value={plaza} min={1} max={data.max_plaza} />
              <p class="m-0 text-sm text-[#6b7386]">Raising the level also gives the rewards of every level passed.</p>
              <button type="button" class="ip-btn" disabled={edit.isPending || !changed} onclick={save}>Save</button>
            </div>
          </section>
          <Panel title="Main story" sub={data.unfinished_story ? `${data.unfinished_story} tasks left` : 'Finished'}>
            <div class="flex flex-col gap-2.5 p-3">
              <p class="m-0 text-soft">Finishes every main task with its rewards and EXP, which opens the characters, areas and technologies behind them.</p>
              <button type="button" class="ip-btn" disabled={edit.isPending || !data.unfinished_story} onclick={() => run('/island/story/finish', 'Main story finished')}>Finish the story</button>
            </div>
          </Panel>
          <Panel title="Technologies" sub={`${data.technologies} / ${data.all_technologies}`}>
            <div class="flex flex-col gap-2.5 p-3">
              <p class="m-0 text-soft">Marks every technology up to the island's level as researched, whatever it still requires.</p>
              <button type="button" class="ip-btn" disabled={edit.isPending || !data.available_technologies} onclick={() => run('/island/technologies/finish', 'Technologies finished')}>Finish {data.available_technologies}</button>
            </div>
          </Panel>
        </div>
      </div>
    {:else if data}
      <p class="text-lg text-soft">This commander hasn't opened the island yet. Enter it once in the game first.</p>
    {:else if query.error}
      <p class="text-bad">{query.error.message}</p>
    {/if}
  {/snippet}
</CommanderPage>
