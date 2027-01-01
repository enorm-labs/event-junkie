<script lang="ts" setup>
import { computed, onBeforeUnmount, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Button } from '@/components/ui/button'
import { ButtonGroup } from '@/components/ui/button-group'
import EventTimetable from '@/components/EventTimetable.vue'
import LineupActs from '@/components/LineupActs.vue'
import LiveDot from '@/components/LiveDot.vue'
import ReportLine from '@/components/ReportLine.vue'
import PageSection from '@/components/PageSection.vue'
import ToggleButton from '@/components/ToggleButton.vue'
import type { EventDetail } from '@/api/types'
import { hasStarted, isPastEvent } from '@/lib/format'
import { foldFloors, runningOrder, setStates, slotRows } from '@/lib/runningOrder'
import { hasTimetableGrid } from '@/lib/timetableGrid'
import { CARD_LIST_CLASS, UNDERLINED_LINK_CLASS } from '@/lib/utils'
import { useFormat } from '@/composables/useFormat'

const props = defineProps<{ event: EventDetail }>()

const { t, te } = useI18n()
const { formatSetTime } = useFormat()

// Lineup arrives in billing order already, but sort defensively so headliners stay first.
const lineup = computed(() =>
  [...(props.event.lineup ?? [])].sort((a, b) => (a.billingOrder ?? 0) - (b.billingOrder ?? 0)),
)

/**
 * The entry whose role each row shows: the first of a slot. A featured guest shares its act's row and
 * label, so `Anna feat. Berta` alone is one headliner (#5751).
 */
const rowLeads = computed(() => slotRows(lineup.value).map((row) => row[0]!))

/**
 * Whether the lineup's role labels carry information: a co-bill like `Alibi + Onyon + Tense`
 * bills every act `HEADLINER`, and three "Headliner" tags say nothing the list does not. An
 * all-DJ night keeps its tags: `DJ` says the acts play records, not live.
 */
const showRoles = computed(() => rowLeads.value.some((entry) => entry.role !== 'HEADLINER'))

/**
 * The role label an act shows, or null. Two or more headliners are a co-bill, so their "Headliner" says nothing the
 * list does not, and only the other roles keep a label (event 16917, #5975).
 */
const coBilled = computed(
  () => rowLeads.value.filter((entry) => entry.role === 'HEADLINER').length > 1,
)

function shownRole(role: string | undefined): string | null {
  if (!showRoles.value || !role || (role === 'HEADLINER' && coBilled.value)) return null
  return enumLabel('events.role', role)
}

// Floors and set times where the venue published a running order (#2002); null for the rest.
const floors = computed(() => runningOrder(lineup.value))

// A night on two floors or more can show them side by side (#7952). The choice is not stored.
const offersGrid = computed(() => hasTimetableGrid(floors.value))
const gridChosen = ref(false)
const gridShown = computed(() => offersGrid.value && gridChosen.value)

// The clock the running order is read against, a minute at a time, so the dot moves on by itself.
const now = ref(Date.now())
const clock = setInterval(() => (now.value = Date.now()), 60_000)
onBeforeUnmount(() => clearInterval(clock))

// Which set plays now, and which are over, only while the night is on and still at its venue: a
// past night's sets are all over, and saying so adds nothing. `isOnNow` would cut published set
// times at an assumed end.
const setState = computed(() => {
  const e = props.event
  if (!floors.value || (e.status ?? 'SCHEDULED') !== 'SCHEDULED') return null
  return hasStarted(e) ? setStates(floors.value, now.value) : null
})

/**
 * An upcoming club night of two acts or more with no running order asks for one (#4631). A concert's
 * start time is its running order, so a request there would be noise.
 */
const asksForSetTimes = computed(() => {
  const e = props.event
  return (
    e.eventType === 'PARTY' &&
    lineup.value.length >= 2 &&
    !floors.value &&
    (e.status ?? 'SCHEDULED') === 'SCHEDULED' &&
    !isPastEvent(e) &&
    Boolean(e.slug)
  )
})

// The lineup sits above the tickets and the venue, so a festival bill opens folded to keep them near.
const LINEUP_FOLD_ABOVE = 10
const LINEUP_FOLDED_SIZE = 8
const lineupExpanded = ref(false)
const lineupFolded = computed(
  () => !lineupExpanded.value && lineup.value.length > LINEUP_FOLD_ABOVE,
)
/** The plain lineup's rows, a `b2b` slot as one (#5745), cut to the folded size. */
const shownRows = computed(() => {
  const rows = slotRows(lineup.value)
  return lineupFolded.value ? rows.slice(0, LINEUP_FOLDED_SIZE) : rows
})
const shownFloors = computed(() =>
  floors.value && lineupFolded.value
    ? foldFloors(floors.value, LINEUP_FOLDED_SIZE, setState.value)
    : floors.value,
)

/** The host of the page the lineup came from when it is not the venue's, credited under it (ADR-036). */
const lineupCredit = computed(() => {
  const url = props.event.lineupSourceUrl
  if (!url || !lineup.value.length) return null
  try {
    return { url, host: new URL(url).host }
  } catch {
    return null
  }
})

/**
 * A backend enum's label, falling back to the raw value: `ArtistRole` lives in `events-core` and
 * can gain a value in a release that ships first. `HEADLINER` is poor; `events.role.HEADLINER` is
 * a bug report.
 */
function enumLabel(namespace: string, value: string): string {
  const key = `${namespace}.${value}`
  return te(key) ? t(key) : value
}
</script>

<template>
  <PageSection v-if="floors" :title="t('events.detail.runningOrder')">
    <template v-if="offersGrid" #actions>
      <ButtonGroup :aria-label="t('events.detail.timetable.view')">
        <ToggleButton :pressed="!gridChosen" size="sm" @click="gridChosen = false">
          {{ t('events.detail.timetable.list') }}
        </ToggleButton>
        <ToggleButton :pressed="gridChosen" size="sm" @click="gridChosen = true">
          {{ t('events.detail.timetable.grid') }}
        </ToggleButton>
      </ButtonGroup>
    </template>
    <EventTimetable v-if="gridShown" :floors="floors" :states="setState" />
    <div v-for="floor in shownFloors" v-else :key="floor.stage ?? ''" class="space-y-1">
      <h3 v-if="floor.stage" class="pt-2 text-body font-medium text-muted-foreground">
        {{ floor.stage }}
      </h3>
      <ul :class="CARD_LIST_CLASS">
        <li
          v-for="(set, index) in floor.sets"
          :key="set.entry.artist?.slug ?? set.entry.artist?.name"
          :class="[
            'flex items-baseline gap-3 py-3',
            setState?.get(set) === 'past' && 'text-muted-foreground',
          ]"
        >
          <span
            class="flex w-28 shrink-0 items-center gap-2 text-meta text-muted-foreground tabular-nums"
          >
            <LiveDot v-if="setState?.get(set) === 'live'" :label="t('events.detail.playingNow')" />
            <!-- The dot's room on every other timed row, so the times stay in one column. -->
            <span v-else-if="setState?.has(set)" class="size-2 shrink-0" aria-hidden="true" />
            {{ formatSetTime(floor.sets, index) }}
          </span>
          <span
            :class="[
              'min-w-0 flex-1 text-card-title font-medium',
              setState?.get(set) === 'live' && 'text-primary',
            ]"
          >
            <LineupActs :entries="set.entries" />
          </span>
          <span v-if="shownRole(set.entry.role)" class="shrink-0 text-meta text-muted-foreground">
            {{ shownRole(set.entry.role) }}
          </span>
        </li>
      </ul>
    </div>
  </PageSection>

  <PageSection v-else-if="lineup.length" :title="t('events.detail.lineup')">
    <ul :class="CARD_LIST_CLASS">
      <li
        v-for="row in shownRows"
        :key="row[0]!.artist?.slug ?? row[0]!.artist?.name"
        class="flex items-baseline justify-between gap-3 py-3"
      >
        <span class="min-w-0 text-card-title font-medium">
          <LineupActs :entries="row" />
        </span>
        <div class="flex shrink-0 items-center gap-2 text-meta text-muted-foreground">
          <span v-if="row[0]!.stage">{{ row[0]!.stage }}</span>
          <span v-if="row[0]!.stage && shownRole(row[0]!.role)" aria-hidden="true">·</span>
          <span v-if="shownRole(row[0]!.role)">
            {{ shownRole(row[0]!.role) }}
          </span>
        </div>
      </li>
    </ul>
  </PageSection>

  <Button
    v-if="lineupFolded && !gridShown"
    data-testid="lineup-show-all"
    type="button"
    variant="outline"
    @click="lineupExpanded = true"
  >
    {{ t('events.detail.lineupShowAll', { count: lineup.length }) }}
  </Button>

  <ReportLine
    v-if="asksForSetTimes"
    :path="`/events/${event.slug}`"
    :text="t('events.detail.setTimesAsk')"
    :title="event.title ?? event.slug ?? ''"
    body-key="detail.setTimesBody"
    data-testid="set-times-call"
    subject-key="detail.setTimesSubject"
  />

  <p v-if="lineupCredit" class="text-meta text-muted-foreground">
    {{ t('events.detail.lineupFrom') }}
    <a :class="UNDERLINED_LINK_CLASS" :href="lineupCredit.url" rel="noopener" target="_blank">{{
      lineupCredit.host
    }}</a>
  </p>
</template>
