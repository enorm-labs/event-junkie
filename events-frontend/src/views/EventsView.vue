<script lang="ts" setup>
import { Rss } from '@lucide/vue'
import { computed, onMounted } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { Button } from '@/components/ui/button'
import AlsoRunning from '@/components/AlsoRunning.vue'
import CalendarSubscribeMenu from '@/components/CalendarSubscribeMenu.vue'
import ClearAllFilters from '@/components/ClearAllFilters.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import SaveSearch from '@/components/SaveSearch.vue'
import ShareList from '@/components/ShareList.vue'
import EventCard from '@/components/EventCard.vue'
import EventRow from '@/components/EventRow.vue'
import { useCompactView } from '@/composables/useCompactView'
import {
  CARD_GRID_CLASS,
  CARD_LIST_UNDER_BAR_CLASS,
  RESULTS_BAR_CLASS,
  TEXT_LINK_CLASS,
} from '@/lib/utils'
import { todayIso } from '@/lib/format'
import { splitDayList } from '@/lib/longRuns'
import EventFilterBar from '@/components/EventFilterBar.vue'
import ListPage from '@/components/ListPage.vue'
import ShowMoreEvents from '@/components/ShowMoreEvents.vue'
import SortControl, { type SortOption } from '@/components/SortControl.vue'
import { useAsync } from '@/composables/useAsync'
import { useCurrentFestivals } from '@/composables/useCurrentFestivals'
import {
  type EventSearchParams,
  fetchOnNowPage,
  type FoldedEventPage,
  growFoldedSearch,
} from '@/composables/useEvents'
import { useEventFilters } from '@/composables/useEventFilters'
import { useFilterLabels } from '@/composables/useFilterLabels'
import { provideFilterLists } from '@/composables/useFilterLists'
import { usePagedList } from '@/composables/usePagedList'
import { useI18n } from 'vue-i18n'
import type { Locale } from '@/i18n/locales'
import { calendarName, calendarPath, eventsListUrl, FEED_TYPE, feedPath } from '@/lib/seo'
import { APP_NAME } from '@/lib/pageMeta'
import { useLocalePath } from '@/composables/useLocalePath'

const PAGE_SIZE = 20

const route = useRoute()

// Filters live in the URL query so list views are shareable and survive back/forward; the
// filter bar writes them and `useEventFilters` reads them back (see EventFilterBar.vue).
const { queryString, filters, dateRange, applyFilters } = useEventFilters()

const EARLIEST_FIRST = 'eventDate,asc'
const LATEST_FIRST = 'eventDate,desc'
/** When the importer first stored the event, as the feed orders (#2721). */
const NEWEST_ADDED = 'createdAt,desc'

const onNow = computed(() => queryString('now') === '1')

/**
 * A festival chip shows only while its festival runs (#3273). The BFF also lists the ones that
 * start within 14 days, for the home page, so the days decide here.
 */
const { festivals: currentFestivals, run: loadFestivals } = useCurrentFestivals()
const runningFestivals = computed(() => {
  const today = todayIso()
  return currentFestivals.value.filter(
    (f) => f.firstDay && f.lastDay && f.firstDay <= today && today <= f.lastDay,
  )
})
onMounted(loadFestivals)

/**
 * A range that ends before today is an archive and reads latest first; a range that reaches into
 * the past lets the visitor flip it. Without a lower bound the BFF reads back through every year,
 * so `to` alone reaches the past too (#360). Newest added is for a list of what has not ended, so
 * a range into the past does not offer it.
 */
const reachesPast = computed(() => {
  if (onNow.value) return false
  const { from, to } = dateRange.value
  return from ? from < todayIso() : !!to
})
const defaultSort = computed(() => {
  const { to } = dateRange.value
  return to && to < todayIso() ? LATEST_FIRST : EARLIEST_FIRST
})
const sortValues = computed(() =>
  reachesPast.value ? [EARLIEST_FIRST, LATEST_FIRST] : [EARLIEST_FIRST, NEWEST_ADDED],
)
const sort = computed(() => {
  const requested = queryString('sort')
  return sortValues.value.includes(requested) ? requested : defaultSort.value
})

/**
 * A run of weeks folds into "Running for weeks" between its opening and its last days (#2594). On now
 * folds on today, and a range folds on its first day, which a run that opened earlier reaches.
 * With no range the list is everything not yet ended, so it folds on today too: otherwise an
 * exhibition open since April is its first tile (#4656). `to` alone reads back through the years.
 */
const foldDay = computed(() => {
  if (onNow.value) return todayIso()
  const { from, to } = dateRange.value
  return from || (to ? undefined : todayIso())
})
// The list owns its dates, so it merges the range in; the BFF defaults to today onwards when
// both bounds are absent, which is the right empty state here. `running` keeps a weekend that
// opened the night before `from` in the range (#2674).
const params = computed<EventSearchParams>(() => ({
  ...filters.value,
  ...dateRange.value,
  running: dateRange.value.from ? true : undefined,
  sort: sort.value === EARLIEST_FIRST ? undefined : [sort.value],
  page: queryString('page') ? Number(queryString('page')) : 0,
  size: PAGE_SIZE,
}))

/**
 * On now is today's running events in one list, so it replaces the range, the sort and the paging.
 * Otherwise `?page=` is how far the list has grown by "Show more events", not a page on its own.
 */
const {
  data: page,
  error,
  loading,
  retrying,
  run,
} = useAsync<FoldedEventPage>(
  async (): Promise<FoldedEventPage> =>
    onNow.value
      ? { ...(await fetchOnNowPage(filters.value)), firstPage: 0, query: 'on-now', folded: [] }
      : growFoldedSearch(params.value, foldDay.value, page.value),
  'errors.subject.events',
  () =>
    onNow.value
      ? `on-now:${todayIso()}?${JSON.stringify(filters.value)}`
      : `/api/events?${JSON.stringify(params.value)}`,
)

// On now is one unpaged list, so it folds here; a paged list leaves the fold to the BFF (#6906).
const listed = computed(() =>
  onNow.value && foldDay.value
    ? splitDayList(page.value?.content ?? [], foldDay.value)
    : { cards: page.value?.content ?? [], alsoRunning: page.value?.folded ?? [] },
)

// Paging, the clamp on an out-of-range `?page=`, and the reload on any query change.
const { currentPage, totalPages, pageLink } = usePagedList(page, run)

/** The list keeps its cards while the next page loads under them; a new search starts over. */
const growing = computed(
  () =>
    !onNow.value &&
    page.value?.query ===
      JSON.stringify({ ...params.value, fold: foldDay.value, page: undefined }) &&
    page.value.page === (params.value.page ?? 0) - 1,
)
const hasMore = computed(() => !onNow.value && currentPage.value < totalPages.value - 1)

const localePath = useLocalePath()

const { t, locale } = useI18n()

/** Date flips only where the range reaches into the past; a list of what is still ahead reads earliest first. */
const sortOptions = computed<SortOption[]>(() =>
  reachesPast.value
    ? [
        {
          label: t('common.sort.date'),
          directions: [
            { value: EARLIEST_FIRST, ascending: true, label: t('common.sort.earliest') },
            { value: LATEST_FIRST, ascending: false, label: t('common.sort.latest') },
          ],
        },
      ]
    : [
        { label: t('common.sort.date'), value: EARLIEST_FIRST },
        { label: t('common.sort.newest'), value: NEWEST_ADDED },
      ],
)

/** The default order stays out of the URL, so a shared link follows its range. */
function applySort(value: string) {
  applyFilters({ sort: value === defaultSort.value ? '' : value })
}
// The compact view is a global display preference — see `useCompactView`.
const { compact } = useCompactView()

/**
 * The curated pick that leads the first page at double width (#1262). The BFF sends it only on the
 * first page and only when it matches the filters; it is left out of the grid below so it does not
 * show twice. The compact view is a plain list, so it keeps the page as it is.
 */
const lead = computed(() => (compact.value ? undefined : (page.value?.lead ?? undefined)))
const withoutLead = <T extends { slug?: string }>(events: T[]) =>
  lead.value ? events.filter((event) => event.slug !== lead.value?.slug) : events
const gridCards = computed(() => withoutLead(listed.value.cards))
const alsoRunning = computed(() => withoutLead(listed.value.alsoRunning))

/**
 * The feed of new events for these filters (#368), a saved search a reader polls. The feed has
 * no dates, so the date range stays out of it.
 */
const feedHref = computed(() => feedPath(locale.value as Locale, filters.value))
const feedLabel = computed(() =>
  Object.values(filters.value).some((value) => value !== undefined)
    ? t('events.feedFiltered')
    : t('events.feedAll'),
)

/** The calendar subscription for these filters (#2719), named after them (#2772). */
const { filterLabels } = useFilterLabels(provideFilterLists())
const calendarLabels = computed(() => filterLabels(filters.value, currentFestivals.value))
const calendarHref = computed(() =>
  calendarPath(locale.value as Locale, filters.value, calendarLabels.value),
)
// The name the BFF gives the calendar, for Outlook.com, which asks for one; Share's title too.
const calendarTitle = computed(() => calendarName([APP_NAME, ...calendarLabels.value]))
const subscribeLabel = computed(() =>
  Object.values(filters.value).some((value) => value !== undefined)
    ? t('events.calendar.filtered')
    : t('events.calendar.all'),
)

/** The list as shown, for Share: dates and order too, but not how far it has grown. */
const shareUrl = computed(() =>
  eventsListUrl(locale.value as Locale, {
    ...filters.value,
    ...(onNow.value ? { now: '1' } : dateRange.value),
    sort: onNow.value || sort.value === defaultSort.value ? undefined : sort.value,
  }),
)

// "Near me" lives on the map, which measures distance on the device (#358); the filters go with it.
const mapLink = computed(() => ({
  path: localePath('/map'),
  query: { ...route.query, page: undefined, sort: undefined },
}))
</script>

<template>
  <ListPage :subtitle="t('events.subtitle')" :title="t('events.title')">
    <EventFilterBar :festivals="runningFestivals" :result-count="page?.totalElements" show-on-now />

    <p v-if="loading && !growing" class="text-body text-muted-foreground">
      {{ retrying ? t('errors.retrying') : t('common.states.loading') }}
    </p>
    <ErrorLine v-else-if="error">{{ error }}</ErrorLine>
    <!--
      An empty result has to offer something to do. It used to be one sentence and no control at
      all, under a filter bar six rows tall on a phone — the visitor had to work out which of eight
      inputs to undo (#1266).
    -->
    <div v-else-if="!page?.content?.length" class="space-y-3">
      <p class="text-body text-muted-foreground">{{ t('events.empty') }}</p>
      <div class="flex flex-wrap gap-3">
        <ClearAllFilters empty-state />
        <ShareList :title="calendarTitle" :url="shareUrl" />
        <Button as-child variant="outline">
          <RouterLink :to="localePath('/')">{{ t('common.actions.browseToday') }}</RouterLink>
        </Button>
      </div>
    </div>
    <template v-else>
      <div :class="RESULTS_BAR_CLASS">
        <p class="text-body text-muted-foreground">
          {{ t('events.resultCount', { count: page.totalElements }) }}
        </p>
        <!-- On a phone the links take their own row under the count and the sort control (#2887). -->
        <div
          class="order-last flex w-full flex-wrap items-center gap-x-3 gap-y-1 text-body sm:order-none sm:w-auto"
        >
          <RouterLink :to="mapLink" :class="TEXT_LINK_CLASS">
            {{ t('events.nearMe') }}
          </RouterLink>
          <CalendarSubscribeMenu
            :description="subscribeLabel"
            :name="calendarTitle"
            :path="calendarHref"
          />
          <SaveSearch :filters="filters" :labels="calendarLabels" :range="dateRange" />
          <ShareList :title="calendarTitle" :url="shareUrl" as-link />
          <a
            :aria-label="feedLabel"
            :href="feedHref"
            :title="feedLabel"
            :type="FEED_TYPE"
            :class="['inline-flex items-center gap-1 self-center', TEXT_LINK_CLASS]"
          >
            <Rss aria-hidden="true" class="size-4" />
            {{ t('events.feed') }}
          </a>
        </div>
        <SortControl
          v-if="!onNow"
          class="ml-auto"
          :model-value="sort"
          :options="sortOptions"
          @update:model-value="applySort"
        />
      </div>
      <!-- No section heading sits between the page `h1` and the grid here (unlike the home and
           detail pages), so the cards are the second level of the outline. The compact view swaps
           the whole grid rather than hiding the posters: a hidden image is still downloaded. -->
      <!-- A link that names a page past GROW_RELOAD_PAGES starts the list there. -->
      <p v-if="page.firstPage > 0" class="text-body">
        <RouterLink :aria-current="undefined" :class="TEXT_LINK_CLASS" :to="pageLink(0)">
          {{ t('common.pagination.fromStart') }}
        </RouterLink>
      </p>
      <div v-if="compact" :class="CARD_LIST_UNDER_BAR_CLASS">
        <EventRow
          v-for="event in listed.cards"
          :key="event.slug"
          :event="event"
          as="h2"
          marks-pick
        />
      </div>
      <div v-else :class="CARD_GRID_CLASS">
        <!-- The lead keeps the cards' `h2`: a bigger tile is not a higher rank in the outline. -->
        <EventCard v-if="lead" :key="`lead-${lead.slug}`" :event="lead" lead priority as="h2" />
        <EventCard
          v-for="(event, index) in gridCards"
          :key="event.slug"
          :event="event"
          :priority="!lead && index === 0"
          as="h2"
        />
      </div>

      <AlsoRunning :events="alsoRunning" as="h2" />

      <ShowMoreEvents
        v-if="hasMore"
        :loading="growing && loading"
        :next="pageLink(currentPage + 1)"
      />
    </template>
  </ListPage>
</template>
