<script lang="ts" setup>
/**
 * "My calendar" (#3892): the events the visitor is interested in or going to, as a list (coming up,
 * then the history) or in the calendar the public calendar page uses. Private, so never indexed.
 * Signed out, it sends the visitor to sign-in and back. A header button opens the private link a calendar
 * app subscribes to (#4023) in a sheet, so a long list does not push it out of reach. Back from an
 * event, the list repaints from memory before it refetches, so the scroll lands where it was.
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { CalendarPlus, X } from '@lucide/vue'
import type { EventInput } from '@fullcalendar/vue3'
import CalendarLinkSettings from '@/components/CalendarLinkSettings.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import EventCalendar from '@/components/EventCalendar.vue'
import EventCard from '@/components/EventCard.vue'
import EventRow from '@/components/EventRow.vue'
import ListPage from '@/components/ListPage.vue'
import PageSection from '@/components/PageSection.vue'
import RsvpMap from '@/components/RsvpMap.vue'
import ToggleButton from '@/components/ToggleButton.vue'
import { Button } from '@/components/ui/button'
import { Sheet, SheetContent, SheetTitle } from '@/components/ui/sheet'
import { fetchRsvpCalendar, fetchRsvpPast, fetchRsvpUpcoming } from '@/api/account'
import { ApiError, describeError } from '@/api/client'
import type { EventSummary, EventSummaryPage } from '@/api/types'
import { useCalendarReturn } from '@/composables/useCalendarReturn'
import { useReturnSnapshot } from '@/composables/useReturnSnapshot'
import { useCompactView } from '@/composables/useCompactView'
import { useLocalePath } from '@/composables/useLocalePath'
import { useSession } from '@/composables/useSession'
import { toCalendarInput } from '@/lib/calendarEvent'
import { clampToCalendarWindow } from '@/lib/dateRanges'
import { CARD_GRID_CLASS, CARD_LIST_CLASS, SECTION_STACK_CLASS, TEXT_LINK_CLASS } from '@/lib/utils'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const localePath = useLocalePath()
const { account, ready } = useSession()
const { compact } = useCompactView()

type View = 'list' | 'calendar' | 'map'
const VIEWS: readonly View[] = ['list', 'calendar', 'map']

/** The view lives in the URL, as the venues page's does, so a reload and a link to the list both work. */
const view = computed<View>(() => VIEWS.find((name) => name === route.query.view) ?? 'list')
const showCalendar = computed(() => view.value === 'calendar')
const linkOpen = ref(false)

interface ListSnapshot {
  upcoming: EventSummary[]
  past: EventSummary[]
  upcomingPage: number
  upcomingMore: boolean
  pastPage: number
  pastMore: boolean
}

// Another account's events must not flash up, so the account scopes both snapshots.
const scope = () => account.value?.email ?? ''
const listMemory = useReturnSnapshot<ListSnapshot>('my-calendar-list', scope)
const kept = listMemory.restored

const upcoming = ref<EventSummary[] | null>(kept?.upcoming ?? null)
const past = ref<EventSummary[]>(kept?.past ?? [])
const upcomingPage = ref(kept?.upcomingPage ?? 0)
const upcomingMore = ref(kept?.upcomingMore ?? false)
const pastPage = ref(kept?.pastPage ?? 0)
const pastMore = ref(kept?.pastMore ?? false)
const problem = ref('')
listMemory.keepOnLeave(() =>
  problem.value || upcoming.value === null
    ? undefined
    : {
        upcoming: upcoming.value,
        past: past.value,
        upcomingPage: upcomingPage.value,
        upcomingMore: upcomingMore.value,
        pastPage: pastPage.value,
        pastMore: pastMore.value,
      },
)
const memory = useCalendarReturn('my-calendar', scope)
const calendarEvents = ref<EventInput[]>(memory.restored?.events ?? [])
memory.keepOnLeave(() => (problem.value || !showCalendar.value ? undefined : calendarEvents.value))

/** Pages 0 to `last` again, so a list the visitor had grown keeps its length on a refetch. */
async function fetchThrough(fetchPage: (page: number) => Promise<EventSummaryPage>, last: number) {
  const pages = await Promise.all(Array.from({ length: last + 1 }, (_, page) => fetchPage(page)))
  // A plan withdrawn meanwhile shifts the pages, so one event can come back twice.
  const events = [
    ...new Map(pages.flatMap((page) => page.content ?? []).map((e) => [e.slug, e])).values(),
  ]
  return { events, more: last + 1 < (pages[last]?.totalPages ?? 0) }
}

async function loadList() {
  problem.value = ''
  try {
    const [ahead, behind] = await Promise.all([
      fetchThrough(fetchRsvpUpcoming, upcomingPage.value),
      fetchThrough(fetchRsvpPast, pastPage.value),
    ])
    upcoming.value = ahead.events
    upcomingMore.value = ahead.more
    past.value = behind.events
    pastMore.value = behind.more
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) await toSignIn()
    else problem.value = describeError(e, 'errors.subject.myCalendar')
  }
}

async function more(which: 'upcoming' | 'past') {
  try {
    if (which === 'upcoming') {
      const next = await fetchRsvpUpcoming(upcomingPage.value + 1)
      upcoming.value = [...(upcoming.value ?? []), ...(next.content ?? [])]
      upcomingPage.value += 1
      upcomingMore.value = upcomingPage.value + 1 < (next.totalPages ?? 0)
    } else {
      const next = await fetchRsvpPast(pastPage.value + 1)
      past.value = [...past.value, ...(next.content ?? [])]
      pastPage.value += 1
      pastMore.value = pastPage.value + 1 < (next.totalPages ?? 0)
    }
  } catch (e) {
    problem.value = describeError(e, 'errors.subject.myCalendar')
  }
}

// Driven by EventCalendar's `datesSet`, which also fires on its first render.
async function loadRange(next: { from: string; to: string; view: string; date: string }) {
  memory.track(next)
  const { from, to } = next
  try {
    const data = await fetchRsvpCalendar(from, clampToCalendarWindow(from, to))
    calendarEvents.value = data.map((event) => toCalendarInput(event, localePath))
  } catch (e) {
    problem.value = describeError(e, 'errors.subject.myCalendar')
  }
}

function setView(next: View) {
  void router.replace({ query: { ...route.query, view: next === 'list' ? undefined : next } })
}

function openEvent(slug: string) {
  void router.push(localePath(`/events/${slug}`))
}

function toSignIn() {
  return router.replace({
    path: localePath('/sign-in'),
    query: { next: localePath('/my-calendar') },
  })
}

onMounted(async () => {
  await ready()
  if (!account.value) await toSignIn()
  else await loadList()
})
</script>

<template>
  <ListPage :title="t('pageTitle.myCalendar')">
    <template #header>
      <p class="text-body text-muted-foreground">{{ t('account.rsvp.page.intro') }}</p>
      <!-- An action, not a view: a link under the intro, so it does not read as a fourth view. -->
      <button
        v-if="account"
        :class="['inline-flex items-center gap-1.5 text-body', TEXT_LINK_CLASS]"
        data-testid="calendar-link-open"
        type="button"
        @click="linkOpen = true"
      >
        <CalendarPlus aria-hidden="true" class="size-4" />
        {{ t('account.rsvp.feed.heading') }}
      </button>
      <div class="pt-2">
        <div :aria-label="t('pageTitle.myCalendar')" class="flex gap-2" role="group">
          <ToggleButton
            v-for="name in VIEWS"
            :key="name"
            :pressed="view === name"
            size="sm"
            @click="setView(name)"
          >
            {{ t(`account.rsvp.page.${name}`) }}
          </ToggleButton>
        </div>
      </div>
    </template>

    <div :class="SECTION_STACK_CLASS">
      <ErrorLine v-if="problem">{{ problem }}</ErrorLine>

      <RsvpMap v-if="view === 'map'" />

      <EventCalendar
        v-else-if="showCalendar"
        :events="calendarEvents"
        :initial-date="memory.restored?.date"
        :initial-view="memory.restored?.view"
        @dates-set="loadRange"
        @event-click="openEvent"
      />

      <p v-else-if="upcoming === null" class="text-body text-muted-foreground">
        {{ t('common.states.loading') }}
      </p>

      <template v-else>
        <PageSection :title="t('account.rsvp.page.upcoming')">
          <p v-if="!upcoming.length" class="text-body text-muted-foreground">
            {{ t('account.rsvp.page.none') }}
          </p>
          <div v-else-if="compact" :class="CARD_LIST_CLASS">
            <EventRow v-for="event in upcoming" :key="event.slug" :event="event" />
          </div>
          <div v-else :class="CARD_GRID_CLASS">
            <EventCard v-for="event in upcoming" :key="event.slug" :event="event" />
          </div>
          <Button v-if="upcomingMore" variant="outline" @click="more('upcoming')">
            {{ t('common.actions.showMore') }}
          </Button>
        </PageSection>

        <PageSection v-if="past.length" :title="t('account.rsvp.page.past')">
          <div :class="CARD_LIST_CLASS">
            <EventRow v-for="event in past" :key="event.slug" :event="event" />
          </div>
          <Button v-if="pastMore" variant="outline" @click="more('past')">
            {{ t('common.actions.showMore') }}
          </Button>
        </PageSection>
      </template>
    </div>

    <Sheet v-model:open="linkOpen">
      <SheetContent :aria-describedby="undefined">
        <div class="flex items-center justify-between gap-3 border-b border-border px-4 py-3">
          <SheetTitle>{{ t('account.rsvp.feed.heading') }}</SheetTitle>
          <Button
            :aria-label="t('account.rsvp.feed.close')"
            size="icon"
            type="button"
            variant="ghost"
            @click="linkOpen = false"
          >
            <X aria-hidden="true" />
          </Button>
        </div>
        <div class="flex-1 overflow-y-auto p-4">
          <CalendarLinkSettings />
        </div>
      </SheetContent>
    </Sheet>
  </ListPage>
</template>
