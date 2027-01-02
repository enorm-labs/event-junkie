<script lang="ts" setup>
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, useId, useTemplateRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { ImageDown, ListChecks } from '@lucide/vue'
import ActionStatusLine from '@/components/ActionStatusLine.vue'
import { Button } from '@/components/ui/button'
import { ButtonGroup } from '@/components/ui/button-group'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import EventTimetable from '@/components/EventTimetable.vue'
import LineupActs from '@/components/LineupActs.vue'
import LiveDot from '@/components/LiveDot.vue'
import ReportLine from '@/components/ReportLine.vue'
import PageSection from '@/components/PageSection.vue'
import SetCheckbox from '@/components/SetCheckbox.vue'
import ToggleButton from '@/components/ToggleButton.vue'
import type { EventDetail } from '@/api/types'
import { hasStarted, isPastEvent } from '@/lib/format'
import { lineupCredit } from '@/lib/lineupCredit'
import { foldFloors, runningOrder, setKey, setStates, slotRows } from '@/lib/runningOrder'
import { hasTimetableGrid } from '@/lib/timetableGrid'
import { CARD_LIST_CLASS, UNDERLINED_LINK_CLASS, WHOLE_ROW_LABEL_CLASS } from '@/lib/utils'
import { useFollowedActs } from '@/composables/useFollowedActs'
import { useFormat } from '@/composables/useFormat'
import { useHistoryState } from '@/composables/useHistoryState'
import { useTimetableImage } from '@/composables/useTimetableImage'

const props = defineProps<{ event: EventDetail }>()

const { t, te } = useI18n()
const { formatSetTime } = useFormat()

// Lineup arrives in billing order already, but sort defensively so headliners stay first.
const lineup = computed(() =>
  [...(props.event.lineup ?? [])].sort((a, b) => (a.billingOrder ?? 0) - (b.billingOrder ?? 0)),
)

const { followedActs } = useFollowedActs(() => lineup.value.length > 0)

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

// A night on two floors or more can show them side by side (#7952). Back from an act
// finds the view, the floor and the unfolded lineup as they were, so the scroll position fits them.
const offersGrid = computed(() => hasTimetableGrid(floors.value))
const gridChosen = useHistoryState('timetableChosen', false)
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
  // Read before `hasStarted`, which asks the clock itself: a page opened before the night must look again each minute.
  const at = now.value
  return hasStarted(e) ? setStates(floors.value, at) : null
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

/** The keys of the picked sets while the visitor picks, else null (#7965). They live in this component only. */
const picks = shallowRef<ReadonlySet<string> | null>(null)
const pickId = useId()

// The lineup sits above the tickets and the venue, so a festival bill opens folded to keep them near.
const LINEUP_FOLD_ABOVE = 10
const LINEUP_FOLDED_SIZE = 8
const lineupExpanded = useHistoryState('lineupExpanded', false)
const lineupFolded = computed(
  () => !lineupExpanded.value && lineup.value.length > LINEUP_FOLD_ABOVE,
)
/** The plain lineup's rows, a `b2b` slot as one (#5745), cut to the folded size. */
const shownRows = computed(() => {
  const rows = slotRows(lineup.value)
  return lineupFolded.value ? rows.slice(0, LINEUP_FOLDED_SIZE) : rows
})
const shownFloors = computed(() =>
  floors.value && lineupFolded.value && !picks.value
    ? foldFloors(floors.value, LINEUP_FOLDED_SIZE, setState.value)
    : floors.value,
)

// The same picture as in the Share menu, where the reader of a timetable would not look for it.
const { save } = useTimetableImage(() => props.event)
const saveButton = useTemplateRef<{ $el: HTMLElement }>('saveButton')
const savePicksButton = useTemplateRef<{ $el: HTMLElement }>('savePicksButton')
const saveStatus = ref('')
async function saveTimetable(): Promise<void> {
  const { saved, message } = await save(picks.value)
  // A closed share sheet or a failure keeps the picks for another try.
  if (saved && picks.value) await stopPicking()
  saveStatus.value = message
}

const runningOrderSection = useTemplateRef<{ $el: HTMLElement }>('runningOrderSection')
function startPicking(): void {
  saveStatus.value = ''
  picks.value = new Set()
}

/** The menu's button is hidden while picking, so the focus it would get back goes to the first set instead. */
function focusAfterMenu(event: Event): void {
  if (!picks.value) return
  event.preventDefault()
  const boxes = runningOrderSection.value!.$el.querySelectorAll<HTMLElement>('input[type=checkbox]')
  // A box on a floor that a phone hides does not take the focus.
  for (const box of boxes) {
    box.focus()
    if (document.activeElement === box) return
  }
}

async function stopPicking(): Promise<void> {
  saveStatus.value = ''
  picks.value = null
  await nextTick()
  saveButton.value?.$el.focus()
}

const followedSets = computed(() =>
  (floors.value ?? [])
    .flatMap(({ sets }) => sets)
    .filter(({ entries }) =>
      entries.some(({ artist }) => followedActs.value.has(artist?.slug ?? '')),
    )
    .map(setKey),
)
function pickFollowed(): void {
  picks.value = new Set([...picks.value!, ...followedSets.value])
}

/** Credited under the lineup, where it came from another page than the venue's. */
const credit = computed(() => lineupCredit(props.event))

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
  <PageSection v-if="floors" ref="runningOrderSection" :title="t('events.detail.runningOrder')">
    <template #actions>
      <div class="flex items-center gap-1 sm:gap-2">
        <ButtonGroup v-if="offersGrid" :aria-label="t('events.detail.timetable.view')">
          <ToggleButton :pressed="!gridChosen" size="sm" @click="gridChosen = false">
            {{ t('events.detail.timetable.list') }}
          </ToggleButton>
          <ToggleButton :pressed="gridChosen" size="sm" @click="gridChosen = true">
            {{ t('events.detail.timetable.grid') }}
          </ToggleButton>
        </ButtonGroup>
        <DropdownMenu>
          <DropdownMenuTrigger as-child>
            <Button
              ref="saveButton"
              :class="picks && 'hidden'"
              data-testid="timetable-save"
              size="sm"
              type="button"
              variant="outline"
            >
              <ImageDown aria-hidden="true" />
              <!-- Beside the switch a phone has room for the icon only. -->
              <span :class="offersGrid && 'sr-only sm:not-sr-only'">{{
                t('events.detail.timetable.saveShort')
              }}</span>
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" @close-auto-focus="focusAfterMenu">
            <DropdownMenuItem @select="saveTimetable">
              <ImageDown aria-hidden="true" />
              {{ t('events.detail.timetable.whole') }}
            </DropdownMenuItem>
            <DropdownMenuItem @select="startPicking">
              <ListChecks aria-hidden="true" />
              {{ t('events.detail.timetable.pick') }}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </template>
    <!-- Always there for a screen reader; empty, it adds no gap. -->
    <ActionStatusLine
      v-if="!picks"
      v-model="saveStatus"
      :class="!saveStatus && 'mb-0'"
      @close="saveButton?.$el.focus()"
    />
    <EventTimetable
      v-if="gridShown"
      v-model:picks="picks"
      :floors="floors"
      :followed="followedActs"
      :states="setState"
    />
    <div
      v-for="(floor, floorIndex) in shownFloors"
      v-else
      :key="floor.stage ?? ''"
      class="space-y-1"
    >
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
            picks && 'relative',
          ]"
        >
          <SetCheckbox
            v-if="picks"
            :id="`${pickId}-${floorIndex}-${index}`"
            v-model="picks"
            :aria-describedby="`${pickId}-${floorIndex}-${index}-time`"
            :value="setKey(set)"
            class="top-0.5"
          />
          <span
            :id="picks ? `${pickId}-${floorIndex}-${index}-time` : undefined"
            class="flex w-28 shrink-0 items-center gap-2 text-meta text-muted-foreground tabular-nums"
          >
            <LiveDot v-if="setState?.get(set) === 'live'" :label="t('events.detail.playingNow')" />
            <!-- The dot's room on every other timed row, so the times stay in one column. -->
            <span v-else-if="setState?.has(set)" class="size-2 shrink-0" aria-hidden="true" />
            {{ formatSetTime(floor.sets, index) }}
          </span>
          <component
            :is="picks ? 'label' : 'span'"
            :class="[
              'min-w-0 flex-1 text-card-title font-medium wrap-break-word',
              setState?.get(set) === 'live' && 'text-primary',
              picks && WHOLE_ROW_LABEL_CLASS,
            ]"
            :for="picks ? `${pickId}-${floorIndex}-${index}` : undefined"
          >
            <LineupActs
              :entries="set.entries"
              :followed="followedActs"
              :names-only="!!picks"
              :plain="!!picks"
            />
          </component>
          <span v-if="shownRole(set.entry.role)" class="shrink-0 text-meta text-muted-foreground">
            {{ shownRole(set.entry.role) }}
          </span>
        </li>
      </ul>
    </div>
    <div
      v-if="picks"
      :aria-label="t('events.detail.timetable.pick')"
      class="sticky bottom-0 z-10 space-y-2 border-t border-border bg-background py-3"
      data-testid="set-picks"
      role="group"
    >
      <ActionStatusLine
        v-model="saveStatus"
        :class="!saveStatus && 'mb-0'"
        @close="savePicksButton?.$el.focus()"
      />
      <div class="flex flex-wrap items-center gap-2">
        <p class="mr-auto text-body" role="status">
          {{ t('events.detail.timetable.picked', picks.size) }}
        </p>
        <Button v-if="followedSets.length" type="button" variant="outline" @click="pickFollowed">
          {{ t('events.detail.timetable.pickFollowed') }}
        </Button>
        <div class="flex gap-2">
          <Button
            ref="savePicksButton"
            :disabled="!picks.size"
            type="button"
            @click="saveTimetable"
          >
            {{ t('events.detail.timetable.savePicks') }}
          </Button>
          <Button type="button" variant="outline" @click="stopPicking">
            {{ t('events.detail.timetable.cancel') }}
          </Button>
        </div>
      </div>
    </div>
  </PageSection>

  <PageSection v-else-if="lineup.length" :title="t('events.detail.lineup')">
    <ul :class="CARD_LIST_CLASS">
      <li
        v-for="row in shownRows"
        :key="row[0]!.artist?.slug ?? row[0]!.artist?.name"
        class="flex items-baseline justify-between gap-3 py-3"
      >
        <span class="min-w-0 text-card-title font-medium wrap-break-word">
          <LineupActs :entries="row" :followed="followedActs" />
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
    v-if="lineupFolded && !gridShown && !picks"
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

  <p v-if="credit" class="text-meta text-muted-foreground">
    {{ t('events.detail.lineupFrom') }}
    <a :class="UNDERLINED_LINK_CLASS" :href="credit.url" rel="noopener" target="_blank">{{
      credit.host
    }}</a>
  </p>
</template>
