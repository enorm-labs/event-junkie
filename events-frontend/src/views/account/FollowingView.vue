<script lang="ts">
import type { SavedSearch, Watch } from '@/api/account'
import type { EventSummary, SeriesFollow } from '@/api/types'
import type { Followed } from '@/components/FollowedList.vue'

/** What the page last showed. Back from an event repaints it, so the router's restored scroll has the height to land on (#1111). */
interface Snapshot {
  token: number
  email: string | undefined
  query: string
  today: EventSummary[]
  todayExpanded: boolean
  filtersOpen: boolean
  events: EventSummary[]
  page: number
  hasMore: boolean
  total: number | undefined
  follows: Followed[]
  watches: Watch[]
  nights: SeriesFollow[]
  searches: SavedSearch[]
  counts: Record<string, number>
}
// Memory only, never stored on the device. The history entry carries just the token, so a fresh visit starts collapsed.
let snapshot: Snapshot | undefined
let lastToken = 0
const SNAPSHOT_STATE_KEY = 'followingSnapshot'
</script>

<script lang="ts" setup>
/**
 * "Following" (#3889): today's events of everything the visitor follows, as on the home page (#3922),
 * then the upcoming ones by date; what they follow is a tab of its own, `?tab=follows` (#4080). No ranking, so not "For you". Signed out, it
 * sends the visitor to sign-in and back. Empty, it suggests the venues with the most events in the next 30 days. The upcoming list takes the
 * events page's filters and sort from the URL, behind one Filter button (#4079); Today stays as it is. Below `sm` the bar shows without that
 * button, since its own Filters button already hides it in a sheet. The count and the sort sit under the open bar, as on the events page.
 * Saved searches show as chips beside the filters, and as a list to rename and delete on the follows tab (#4099).
 * The follows tab also lists the acts watched before their first Berlin date, and picks a new one (#5214).
 */
import { SlidersHorizontal } from '@lucide/vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import ClearAllFilters from '@/components/ClearAllFilters.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import EventCard from '@/components/EventCard.vue'
import EventFilterBar from '@/components/EventFilterBar.vue'
import EventRow from '@/components/EventRow.vue'
import FollowButton from '@/components/FollowButton.vue'
import FollowedList from '@/components/FollowedList.vue'
import ListPage from '@/components/ListPage.vue'
import PageSection from '@/components/PageSection.vue'
import SavedSearchChips from '@/components/SavedSearchChips.vue'
import SavedSearchList from '@/components/SavedSearchList.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import SortControl, { type SortOption } from '@/components/SortControl.vue'
import TodayEvents from '@/components/TodayEvents.vue'
import SeriesFollowList from '@/components/SeriesFollowList.vue'
import WatchList from '@/components/WatchList.vue'
import { Button } from '@/components/ui/button'
import {
  fetchFollowing,
  fetchFollowingToday,
  fetchFollowNotify,
  fetchFollows,
  fetchSeriesFollows,
  fetchWatches,
  type FollowingQuery,
  type FollowKind,
  type Notify,
} from '@/api/account'
import { api, ApiError, describeError, unwrap } from '@/api/client'
import type { EventSummaryPage } from '@/api/types'
import { useCompactView } from '@/composables/useCompactView'
import { useEventFilters } from '@/composables/useEventFilters'
import { useLocalePath } from '@/composables/useLocalePath'
import { useNarrowViewport } from '@/composables/useNarrowViewport'
import { usePush } from '@/composables/usePush'
import { useSavedSearches } from '@/composables/useSavedSearches'
import { useSession } from '@/composables/useSession'
import { tomorrowIso } from '@/lib/format'
import {
  CARD_GRID_CLASS,
  CARD_LIST_CLASS,
  CARD_LIST_UNDER_BAR_CLASS,
  RESULTS_BAR_CLASS,
  SECTION_STACK_CLASS,
  UNDERLINED_LINK_CLASS,
  cn,
} from '@/lib/utils'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const localePath = useLocalePath()
const { account, ready } = useSession()
const { compact } = useCompactView()
const push = usePush()
const saved = useSavedSearches()

const { filters, dateRange, queryString, applyFilters } = useEventFilters()

const EARLIEST_FIRST = 'eventDate,asc'
/** When the importer first stored the event, as on the events page (#2721). */
const NEWEST_ADDED = 'createdAt,desc'
const sort = computed(() => (queryString('sort') === NEWEST_ADDED ? NEWEST_ADDED : EARLIEST_FIRST))
// The list starts tomorrow, so it never reaches the past and the date does not flip.
const sortOptions = computed<SortOption[]>(() => [
  { label: t('common.sort.date'), value: EARLIEST_FIRST },
  { label: t('common.sort.newest'), value: NEWEST_ADDED },
])
function applySort(value: string) {
  applyFilters({ sort: value === EARLIEST_FIRST ? '' : value })
}

/** How many filters narrow the list, the range counting once, so the closed button still says so. */
const filterCount = computed(
  () =>
    Object.values(filters.value).filter((value) => value !== undefined).length +
    (dateRange.value.from || dateRange.value.to ? 1 : 0),
)
// Open by itself only when a link brings filters, so the bar stays out of the way until asked for.
const filtersOpen = ref(filterCount.value > 0)
// The bar's own breakpoint: below it the bar is one Filters button, and a second one in front of it says nothing more.
const narrow = useNarrowViewport()
// Below `sm` the bar shows by itself; from `sm` up, when the Filter button opens it.
const barShown = computed(() =>
  narrow.value ? events.value.length > 0 || filterCount.value > 0 : filtersOpen.value,
)

/**
 * Upcoming starts tomorrow: today's events have their own section above it. A range that starts
 * earlier starts tomorrow here, so Today keeps them and they never show twice.
 */
function upcomingQuery(): FollowingQuery {
  const tomorrow = tomorrowIso()
  const { from, to } = dateRange.value
  return {
    ...filters.value,
    from: from && from > tomorrow ? from : tomorrow,
    to,
    sort: sort.value === EARLIEST_FIRST ? undefined : [sort.value],
  }
}

/** The snapshot, when this history entry is the one it was taken on and nothing it depends on has changed. */
function restorable(): Snapshot | undefined {
  const last = snapshot
  if (!last || window.history.state?.[SNAPSHOT_STATE_KEY] !== last.token) return undefined
  if (last.email !== account.value?.email) return undefined
  return last.query === JSON.stringify(upcomingQuery()) ? last : undefined
}
const restored = restorable()
const token = restored?.token ?? ++lastToken
if (restored) {
  filtersOpen.value = restored.filtersOpen
  saved.searches.value = restored.searches
  saved.counts.value = restored.counts
}

const today = ref<EventSummary[]>(restored?.today ?? [])
const todayExpanded = ref(restored?.todayExpanded ?? false)
const events = ref<EventSummary[]>(restored?.events ?? [])
const page = ref(restored?.page ?? 0)
const hasMore = ref(restored?.hasMore ?? false)
const total = ref<number | undefined>(restored?.total)
const follows = ref<Followed[] | null>(restored?.follows ?? null)
const watches = ref<Watch[]>(restored?.watches ?? [])
const nights = ref<SeriesFollow[]>(restored?.nights ?? [])
const suggestions = ref<{ slug: string; name: string }[]>([])
const loadingMore = ref(false)
const problem = ref('')

const ROUTE: Record<FollowKind, string> = {
  artist: 'artists',
  venue: 'venues',
  promoter: 'promoters',
}

type Tab = 'events' | 'follows'
const TABS: Tab[] = ['events', 'follows']
// Events is the default, so its URL stays bare and its own query stays alone.
const tab = computed<Tab>(() => (route.query.tab === 'follows' ? 'follows' : 'events'))
const tabButtons = ref<HTMLButtonElement[]>([])
// Saved searches (#3890), watched acts (#5214) and followed nights (#6935) count as following something, and the tab
// lists them too.
const followedCount = computed(
  () =>
    (follows.value?.filter((item) => item.following).length ?? 0) +
    saved.searches.value.length +
    watches.value.length +
    nights.value.length,
)

function selectTab(next: Tab, focus = false) {
  void router.replace({ query: { ...route.query, tab: next === 'events' ? undefined : next } })
  if (focus) tabButtons.value[TABS.indexOf(next)]?.focus()
}

/** Arrow keys, Home and End move between the tabs, as the WAI-ARIA tabs pattern has them. */
function onTabKey(event: KeyboardEvent) {
  const index = TABS.indexOf(tab.value)
  const moves: Record<string, number> = {
    ArrowRight: (index + 1) % TABS.length,
    ArrowLeft: (index - 1 + TABS.length) % TABS.length,
    Home: 0,
    End: TABS.length - 1,
  }
  const next = moves[event.key]
  if (next === undefined) return
  event.preventDefault()
  selectTab(TABS[next]!, true)
}

// A row unfollowed on the tab stays for an undo; leaving the tab reloads, which drops it and its events.
let followsChanged = false
function onFollowChange(item: Followed, following: boolean) {
  item.following = following
  if (!following) item.notify = 'off'
  followsChanged = true
}
watch(tab, (_, before) => {
  if (before !== 'follows' || !followsChanged) return
  followsChanged = false
  void load()
})

/**
 * A watch came or went, or a pick followed an artist already on the site. The list of watches reloads now, and a followed
 * artist joins the list at once (#6783); the rest of the follows reload on leaving the tab, so a row kept for an undo stays.
 */
async function onWatchChange(followed?: { slug: string; name: string }) {
  followsChanged = true
  try {
    const [waiting, notify] = await Promise.all([
      fetchWatches(),
      followed ? fetchFollowNotify('artist', followed.slug) : null,
    ])
    watches.value = waiting
    if (followed && follows.value) addFollowed(followed, notify ?? 'off')
  } catch (e) {
    problem.value = describeError(e, 'errors.subject.following')
  }
}

/** A night was unfollowed: its list reloads now, and its dates leave the events tab on the next load. */
async function onNightsChange() {
  followsChanged = true
  try {
    nights.value = await fetchSeriesFollows()
  } catch (e) {
    problem.value = describeError(e, 'errors.subject.following')
  }
}

function addFollowed(artist: { slug: string; name: string }, notify: Notify) {
  const list = follows.value!
  const row = list.find((item) => item.kind === 'artist' && item.slug === artist.slug)
  if (row) Object.assign(row, { following: true, notify })
  else list.push({ kind: 'artist', ...artist, notify, following: true })
}

/** The bells show once the site is known to send push (#3894); unknown or off, they would promise nothing. */
const bells = computed(() => !['loading', 'unavailable'].includes(push.state.value))

const empty = computed(
  () =>
    follows.value !== null &&
    follows.value.length === 0 &&
    saved.searches.value.length === 0 &&
    watches.value.length === 0 &&
    nights.value.length === 0,
)

/** Counts the upcoming loads, so a slower answer to an older filter never replaces a newer one. */
let upcomingTicket = 0

/** Loads the page, with as many upcoming pages as `pages`, so a restored list keeps what "Show more" added. */
async function load(pages = 1) {
  problem.value = ''
  try {
    const ticket = ++upcomingTicket
    const [day, list, waiting, followedNights, ...upcoming] = await Promise.all([
      fetchFollowingToday(),
      fetchFollows(),
      fetchWatches(),
      fetchSeriesFollows(),
      ...Array.from({ length: pages }, (_, n) => fetchFollowing(n, upcomingQuery())),
    ])
    today.value = day
    watches.value = waiting
    nights.value = followedNights
    if (ticket === upcomingTicket) showPages(upcoming)
    follows.value = list.flatMap((item) =>
      item.kind && item.kind in ROUTE && item.slug && item.name
        ? [
            {
              kind: item.kind as FollowKind,
              slug: item.slug,
              name: item.name,
              notify: (item.notify === 'instant' ? 'instant' : 'off') as Notify,
              following: true,
            },
          ]
        : [],
    )
    if (follows.value.length === 0 && suggestions.value.length === 0) await loadSuggestions()
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) await toSignIn()
    else problem.value = describeError(e, 'errors.subject.following')
  }
}

function showPages(pages: EventSummaryPage[]) {
  events.value = pages.flatMap((one) => one.content ?? [])
  total.value = pages[0]?.totalElements
  page.value = pages.length - 1
  hasMore.value = pages.length < (pages[0]?.totalPages ?? 0)
}

/** A filter or the sort changed in the URL: only the upcoming list reloads. */
async function loadUpcoming() {
  const ticket = ++upcomingTicket
  try {
    const first = await fetchFollowing(0, upcomingQuery())
    if (ticket === upcomingTicket) showPages([first])
  } catch (e) {
    if (ticket === upcomingTicket) problem.value = describeError(e, 'errors.subject.following')
  }
}

watch(
  () => JSON.stringify(upcomingQuery()),
  () => {
    if (follows.value !== null) void loadUpcoming()
  },
)

/** A help, not the page: if the venues do not load, the empty page shows its text without them. */
async function loadSuggestions() {
  try {
    const venues = await unwrap(
      api.GET('/api/venues', { params: { query: { sort: ['upcomingEvents,desc'], size: 6 } } }),
    )
    suggestions.value = (venues.content ?? []).flatMap((venue) =>
      venue.slug && venue.name ? [{ slug: venue.slug, name: venue.name }] : [],
    )
  } catch {
    suggestions.value = []
  }
}

async function loadMore() {
  if (loadingMore.value) return
  loadingMore.value = true
  const ticket = upcomingTicket
  try {
    const next = await fetchFollowing(page.value + 1, upcomingQuery())
    if (ticket !== upcomingTicket) return
    events.value = [...events.value, ...(next.content ?? [])]
    page.value += 1
    hasMore.value = page.value + 1 < (next.totalPages ?? 0)
  } catch (e) {
    problem.value = describeError(e, 'errors.subject.following')
  } finally {
    loadingMore.value = false
  }
}

function toSignIn() {
  return router.replace({ path: localePath('/sign-in'), query: { next: localePath('/following') } })
}

onMounted(async () => {
  window.history.replaceState({ ...window.history.state, [SNAPSHOT_STATE_KEY]: token }, '')
  await ready()
  if (!account.value) await toSignIn()
  else
    await Promise.all([
      load(restored ? page.value + 1 : 1),
      saved.load(),
      push.load().catch(() => undefined),
    ])
})

onBeforeUnmount(() => {
  if (problem.value || follows.value === null || !account.value) return
  snapshot = {
    token,
    email: account.value.email,
    query: JSON.stringify(upcomingQuery()),
    today: today.value,
    todayExpanded: todayExpanded.value,
    filtersOpen: filtersOpen.value,
    events: events.value,
    page: page.value,
    hasMore: hasMore.value,
    total: total.value,
    follows: follows.value,
    watches: watches.value,
    nights: nights.value,
    searches: saved.searches.value,
    counts: saved.counts.value,
  }
})
</script>

<template>
  <ListPage :title="t('pageTitle.following')">
    <template #header>
      <p class="text-body text-muted-foreground">
        {{ t('account.follow.page.intro') }}
        <RouterLink :class="UNDERLINED_LINK_CLASS" :to="localePath('/account')">
          {{ t('account.follow.page.account') }}
        </RouterLink>
      </p>
    </template>

    <ErrorLine v-if="problem">{{ problem }}</ErrorLine>

    <p v-else-if="follows === null" class="text-body text-muted-foreground">
      {{ t('common.states.loading') }}
    </p>

    <template v-else>
      <div
        :aria-label="t('pageTitle.following')"
        class="flex gap-4 border-b border-border"
        role="tablist"
      >
        <button
          v-for="name in TABS"
          :id="`following-tab-${name}`"
          :key="name"
          ref="tabButtons"
          :aria-controls="`following-panel-${name}`"
          :aria-selected="tab === name"
          :class="
            cn(
              '-mb-px border-b-2 py-2 text-body font-medium focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none',
              tab === name
                ? 'border-primary text-foreground'
                : 'border-transparent text-muted-foreground hover:text-foreground',
            )
          "
          role="tab"
          :tabindex="tab === name ? 0 : -1"
          type="button"
          @click="selectTab(name)"
          @keydown="onTabKey"
        >
          {{
            name === 'events'
              ? t('common.nav.events')
              : t('account.follow.page.list', { count: followedCount })
          }}
        </button>
      </div>

      <div
        v-show="tab === 'events'"
        id="following-panel-events"
        aria-labelledby="following-tab-events"
        :class="SECTION_STACK_CLASS"
        role="tabpanel"
      >
        <section v-if="empty" class="space-y-4">
          <p class="text-body">{{ t('account.follow.page.empty') }}</p>
          <SectionLabel v-if="suggestions.length" as="h2">{{
            t('account.follow.page.suggestions')
          }}</SectionLabel>
          <ul :class="CARD_LIST_CLASS">
            <li
              v-for="venue in suggestions"
              :key="venue.slug"
              class="flex items-center justify-between gap-4 py-3"
            >
              <RouterLink
                class="text-body font-medium hover:underline"
                :to="localePath(`/venues/${venue.slug}`)"
              >
                {{ venue.name }}
              </RouterLink>
              <FollowButton
                no-hint
                :initially-following="false"
                kind="venue"
                :slug="venue.slug"
                @change="load()"
              />
            </li>
          </ul>
        </section>

        <!-- Left out when empty: a heading over nothing says less than no heading. -->
        <PageSection v-if="!empty && today.length" :title="t('home.today')">
          <TodayEvents v-model:expanded="todayExpanded" :events="today" />
        </PageSection>

        <PageSection v-if="!empty" :title="t('common.upcomingEvents')">
          <SavedSearchChips :counts="saved.counts.value" :searches="saved.searches.value" />
          <!-- Wide screens only: a phone shows the bar directly. Nothing to narrow or order until something is upcoming, or a filter emptied it. -->
          <div
            v-if="!narrow && (events.length || filterCount)"
            class="flex flex-wrap items-center gap-3"
          >
            <Button
              :aria-expanded="filtersOpen"
              aria-controls="following-filters"
              :variant="filterCount ? 'default' : 'outline'"
              size="sm"
              type="button"
              @click="filtersOpen = !filtersOpen"
            >
              <SlidersHorizontal aria-hidden="true" />
              {{
                filterCount
                  ? t('account.follow.page.filterCount', { n: filterCount })
                  : t('account.follow.page.filter')
              }}
            </Button>
            <!-- The open bar carries its own clear, and the sort moves under it. -->
            <template v-if="!filtersOpen">
              <ClearAllFilters />
              <SortControl
                v-if="events.length"
                class="ml-auto"
                :model-value="sort"
                :options="sortOptions"
                @update:model-value="applySort"
              />
            </template>
          </div>
          <template v-if="barShown">
            <!-- No Today preset: Upcoming starts tomorrow, so it would always empty the list. -->
            <div :id="narrow ? undefined : 'following-filters'">
              <EventFilterBar hide-today-preset :result-count="total" />
            </div>
            <!-- Under the bar's rule, as on the events page: the count, then the sort. -->
            <div v-if="events.length" :class="RESULTS_BAR_CLASS">
              <p v-if="total !== undefined" class="text-body text-muted-foreground">
                {{ t('events.resultCount', { count: total }) }}
              </p>
              <SortControl
                class="ml-auto"
                :model-value="sort"
                :options="sortOptions"
                @update:model-value="applySort"
              />
            </div>
          </template>
          <div v-if="!events.length && filterCount" class="space-y-3">
            <p class="text-body text-muted-foreground">
              {{ t('account.follow.page.noneFiltered') }}
            </p>
            <ClearAllFilters empty-state />
          </div>
          <p v-else-if="!events.length" class="text-body text-muted-foreground">
            {{ t('account.follow.page.none') }}
          </p>
          <div v-else-if="compact" :class="barShown ? CARD_LIST_UNDER_BAR_CLASS : CARD_LIST_CLASS">
            <EventRow v-for="event in events" :key="event.slug" :event="event" />
          </div>
          <div v-else :class="CARD_GRID_CLASS">
            <EventCard v-for="event in events" :key="event.slug" :event="event" />
          </div>
          <Button v-if="hasMore" :disabled="loadingMore" variant="outline" @click="loadMore">
            {{ t('common.actions.showMore') }}
          </Button>
        </PageSection>
      </div>

      <div
        v-if="tab === 'follows'"
        id="following-panel-follows"
        aria-labelledby="following-tab-follows"
        :class="SECTION_STACK_CLASS"
        role="tabpanel"
      >
        <!-- The bells only where the site sends push. Off in this browser, they still reach the others. -->
        <p v-if="bells && push.state.value !== 'on'" class="text-meta text-muted-foreground">
          {{ t('account.push.bellHint') }}
          <RouterLink :class="UNDERLINED_LINK_CLASS" :to="localePath('/account')">
            {{ t('account.push.bellHintLink') }}
          </RouterLink>
        </p>
        <FollowedList :bells="bells" :follows="follows" @change="onFollowChange" />
        <SeriesFollowList :bells="bells" :nights="nights" @change="onNightsChange" />
        <WatchList :watches="watches" @change="onWatchChange" />
        <SavedSearchList :saved="saved" />
      </div>
    </template>
  </ListPage>
</template>
