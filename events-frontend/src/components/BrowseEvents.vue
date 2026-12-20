<script lang="ts" setup>
/**
 * A page that lists every upcoming event of one fixed filter: the children's page (#5079) and the
 * topic pages (#6994). No filter bar: the page is for browsing, and the events list with the same
 * filter is one click away.
 */
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { RouterLink, useRoute } from 'vue-router'
import AlsoRunning from '@/components/AlsoRunning.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import EventCard from '@/components/EventCard.vue'
import EventRow from '@/components/EventRow.vue'
import ListPage from '@/components/ListPage.vue'
import ShowMoreEvents from '@/components/ShowMoreEvents.vue'
import { Button } from '@/components/ui/button'
import { useAsync } from '@/composables/useAsync'
import { useCompactView } from '@/composables/useCompactView'
import {
  type EventSearchParams,
  type FoldedEventPage,
  growFoldedSearch,
} from '@/composables/useEvents'
import { useLocalePath } from '@/composables/useLocalePath'
import { usePagedList } from '@/composables/usePagedList'
import type { ErrorSubjectKey } from '@/i18n'
import { todayIso } from '@/lib/format'
import { CARD_GRID_CLASS, CARD_LIST_CLASS, RESULTS_BAR_CLASS, TEXT_LINK_CLASS } from '@/lib/utils'

const props = defineProps<{
  title: string
  subtitle: string
  /** What the page says when nothing is listed. */
  empty: string
  filters: EventSearchParams
  /** What could not be loaded, for the error line. */
  subject: ErrorSubjectKey
}>()

const PAGE_SIZE = 20

const route = useRoute()
const { t } = useI18n()
const localePath = useLocalePath()
const { compact } = useCompactView()

const params = computed<EventSearchParams>(() => ({
  ...props.filters,
  // As on the events list: a weekend that opened the night before `from` stays in the range (#2674).
  running: props.filters.from ? true : undefined,
  page: Number(route.query.page) || 0,
  size: PAGE_SIZE,
}))

const {
  data: page,
  error,
  loading,
  retrying,
  run,
} = useAsync<FoldedEventPage>(
  (): Promise<FoldedEventPage> =>
    growFoldedSearch(params.value, props.filters.from ?? todayIso(), page.value),
  props.subject,
  () => `/api/events?${JSON.stringify(params.value)}`,
)

const { currentPage, totalPages, pageLink } = usePagedList(page, run)

// A run of weeks, such as a Christmas show, folds into "Running for weeks" after its first days (#2594); the BFF folds it (#6906).
const listed = computed(() => ({
  cards: page.value?.content ?? [],
  alsoRunning: page.value?.folded ?? [],
}))

/** The list keeps its cards while the next page loads under them. */
const growing = computed(() => page.value?.page === (params.value.page ?? 0) - 1)
const hasMore = computed(() => currentPage.value < totalPages.value - 1)

/** The events list with this page's filter, in the query names `useEventFilters` reads. */
const onEvents = computed(() => ({
  path: localePath('/events'),
  query: Object.fromEntries(
    Object.entries(props.filters).map(([name, value]) => [
      name,
      Array.isArray(value) ? value : String(value),
    ]),
  ),
}))
</script>

<template>
  <ListPage :subtitle="subtitle" :title="title">
    <p v-if="loading && !growing" class="text-body text-muted-foreground">
      {{ retrying ? t('errors.retrying') : t('common.states.loading') }}
    </p>
    <ErrorLine v-else-if="error">{{ error }}</ErrorLine>
    <div v-else-if="!page?.content?.length" class="space-y-3">
      <p class="text-body text-muted-foreground">{{ empty }}</p>
      <Button as-child variant="outline">
        <RouterLink :to="localePath('/events')">{{ t('browse.allEvents') }}</RouterLink>
      </Button>
    </div>
    <template v-else>
      <div :class="RESULTS_BAR_CLASS">
        <p class="text-body text-muted-foreground">
          {{ t('browse.resultCount', { count: page.totalElements }) }}
        </p>
        <!-- The events list carries the filters (day, district, price) this page leaves out. -->
        <RouterLink :class="['text-body', TEXT_LINK_CLASS]" :to="onEvents">
          {{ t('browse.filterOnEvents') }}
        </RouterLink>
      </div>
      <p v-if="page.firstPage > 0" class="text-body">
        <RouterLink :class="TEXT_LINK_CLASS" :to="pageLink(0)">
          {{ t('common.pagination.fromStart') }}
        </RouterLink>
      </p>
      <div v-if="compact" :class="CARD_LIST_CLASS">
        <EventRow v-for="event in listed.cards" :key="event.slug" :event="event" as="h2" />
      </div>
      <div v-else :class="CARD_GRID_CLASS">
        <EventCard
          v-for="(event, index) in listed.cards"
          :key="event.slug"
          :event="event"
          :priority="index === 0"
          as="h2"
        />
      </div>

      <AlsoRunning :events="listed.alsoRunning" as="h2" />

      <ShowMoreEvents
        v-if="hasMore"
        :loading="growing && loading"
        :next="pageLink(currentPage + 1)"
      />
    </template>
  </ListPage>
</template>
