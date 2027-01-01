<script lang="ts" setup>
/**
 * The running order with its floors side by side on one time axis (#7952). Below `md` there is no
 * room for columns, so one floor shows at a time and a row of buttons picks it.
 */
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import LineupActs from '@/components/LineupActs.vue'
import ToggleButton from '@/components/ToggleButton.vue'
import { useFormat } from '@/composables/useFormat'
import type { RunningOrderFloor, RunningOrderSet, SetState } from '@/lib/runningOrder'
import { timetableGrid } from '@/lib/timetableGrid'

const props = defineProps<{
  floors: RunningOrderFloor[]
  states: ReadonlyMap<RunningOrderSet, SetState> | null
  /** The slugs of the acts the visitor follows. */
  followed: ReadonlySet<string>
}>()

const { t } = useI18n()
const { formatSetTime, formatWeekday } = useFormat()

const grid = computed(() => timetableGrid(props.floors))
const chosen = ref(0)

const floorName = (stage: string | null) => stage ?? t('events.detail.timetable.noFloor')

/** The heading, a row per step of the axis, then a row per set without a time. A longer step is taller, and every row grows with its text. */
const layout = computed(() => {
  const steps = grid.value.rows.map((minutes) => `minmax(${Math.max(8, minutes / 4)}px, auto)`)
  const untimed = Math.max(...grid.value.floors.map((floor) => floor.untimed.length))
  return {
    rows: ['auto', ...steps, ...Array<string>(untimed).fill('auto')].join(' '),
    columns: `${grid.value.days.length ? '2rem ' : ''}repeat(${grid.value.floors.length}, minmax(8rem, 1fr))`,
  }
})

/** The sets of a floor with their lines, the untimed ones below the axis. */
const columns = computed(() =>
  grid.value.floors.map(({ stage, cells, untimed }) => {
    const below = grid.value.rows.length
    const all = [
      ...cells,
      ...untimed.map((set, index) => ({ set, from: below + index, to: below + index + 1 })),
    ]
    return { stage, cells: all, sets: all.map(({ set }) => set) }
  }),
)
</script>

<template>
  <div class="space-y-4">
    <div
      :aria-label="t('events.detail.timetable.floor')"
      class="flex flex-wrap gap-2 md:hidden"
      role="group"
    >
      <ToggleButton
        v-for="(floor, index) in columns"
        :key="floor.stage ?? ''"
        :pressed="chosen === index"
        @click="chosen = index"
      >
        {{ floorName(floor.stage) }}
      </ToggleButton>
    </div>

    <div class="md:overflow-x-auto">
      <div
        :style="{ '--timetable-rows': layout.rows, '--timetable-columns': layout.columns }"
        class="md:grid md:grid-cols-(--timetable-columns) md:grid-rows-(--timetable-rows)"
        data-testid="timetable"
      >
        <div
          v-for="{ day, line } in grid.days"
          :key="day"
          :style="{ '--day-line': line + 2 }"
          aria-hidden="true"
          class="col-span-full col-start-1 row-start-(--day-line) hidden border-t border-border pt-1 text-meta font-medium md:block"
          data-testid="timetable-day"
        >
          {{ formatWeekday(day) }}
        </div>
        <div
          v-for="(floor, index) in columns"
          :key="floor.stage ?? ''"
          :class="[
            'col-start-(--floor-column) row-span-full row-start-1 md:grid md:grid-rows-subgrid',
            chosen !== index && 'max-md:hidden',
          ]"
          :style="{ '--floor-column': index + (grid.days.length ? 2 : 1) }"
          data-testid="timetable-floor"
        >
          <h3 class="px-1.5 pb-2 text-body font-medium text-muted-foreground max-md:sr-only">
            {{ floorName(floor.stage) }}
          </h3>
          <ul class="row-start-2 -row-end-1 md:grid md:grid-rows-subgrid">
            <li
              v-for="({ set, from, to }, row) in floor.cells"
              :key="set.entry.artist?.slug ?? set.entry.artist?.name"
              :class="[
                'row-(--set-rows) border-t border-border py-2 md:border-t-0 md:px-1.5 md:py-1',
                states?.get(set) === 'past' && 'text-muted-foreground',
                states?.get(set) === 'live' &&
                  'border-l-2 border-l-primary pl-2 md:self-start md:pl-1.5',
              ]"
              :style="{ '--set-rows': `${from + 1} / ${to + 1}` }"
            >
              <span class="block text-meta text-muted-foreground tabular-nums">
                <span v-if="states?.get(set) === 'live'" class="font-medium text-primary">
                  {{ t('events.detail.timetable.now') }} ·
                </span>
                {{ formatSetTime(floor.sets, row) }}
              </span>
              <span
                :class="[
                  'block text-body font-medium wrap-break-word',
                  states?.get(set) === 'live' && 'text-primary',
                ]"
              >
                <LineupActs :entries="set.entries" :followed="followed" names-only />
              </span>
            </li>
          </ul>
        </div>
      </div>
    </div>
  </div>
</template>
