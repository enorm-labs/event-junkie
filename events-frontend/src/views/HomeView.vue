<script lang="ts">
import { ref } from 'vue'

// Module scope, not component state: going back from an event page remounts the view, and a list
// that collapsed again would put #1111's restored scroll position past its end.
const todayExpanded = ref(false)
// The last surprise, so the next press picks another. Memory only (#2722): never stored or sent.
let lastSurprise: string | undefined
</script>

<script lang="ts" setup>
import { computed, onMounted } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { ArrowRight, CalendarDays, Compass, Dices, Map as MapIcon, TreePine } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import ErrorLine from '@/components/ErrorLine.vue'
import EventCard from '@/components/EventCard.vue'
import { CARD_GRID_CLASS, CARD_LIST_CLASS, SECTION_TITLE_CLASS, TEXT_LINK_CLASS } from '@/lib/utils'
import ClubStamp from '@/components/ClubStamp'
import EventRow from '@/components/EventRow.vue'
import TodayEvents from '@/components/TodayEvents.vue'
import FestivalNotice from '@/components/FestivalNotice.vue'
import { useCompactView } from '@/composables/useCompactView'
import { useNarrowViewport } from '@/composables/useNarrowViewport'
import { useTodayEvents, useUpcomingEvents } from '@/composables/useEvents'
import { inChristmasMarketSeason } from '@/lib/christmasMarkets'
import { todayIso, tomorrowIso } from '@/lib/format'
import { splitDayList } from '@/lib/longRuns'
import { pickSurprise, SMALL_ROOM_CAPACITY, surpriseCandidates } from '@/lib/surpriseMe'
import { useLocalePath } from '@/composables/useLocalePath'
import { useI18n } from 'vue-i18n'
import { useStructuredData } from '@/composables/useStructuredData'
import { websiteJsonLd } from '@/lib/structuredData'
import type { Locale } from '@/i18n/locales'

const today = useTodayEvents()
// Upcoming starts tomorrow — today's events live in the "Today" section above.
const upcoming = useUpcomingEvents(tomorrowIso())

onMounted(() => {
  today.run()
  upcoming.run()
})

const localePath = useLocalePath()

const { t, locale } = useI18n()

// Site-level identity, so Search can show the site name rather than the bare domain. Deliberately
// `WebSite` and not `Organization` — see lib/structuredData.ts.
useStructuredData(() => websiteJsonLd(locale.value as Locale))
// The compact view is a global display preference — see `useCompactView`.
const { compact } = useCompactView()

// The markets have their own page, out of every list; in their season the home page points to it (#4972).
const christmasMarketSeason = inChristmasMarketSeason(todayIso())

const todayTotal = computed(() => today.data.value?.length ?? 0)

// One random event today in a small room (#2722), from the day's cards: a long run folded into
// "Also running" has been on for weeks and is not a night out. The pick happens here, on the device.
const surprises = computed(() =>
  surpriseCandidates(splitDayList(today.data.value ?? [], todayIso()).cards),
)
const router = useRouter()
// The header's icon size on a phone, so the button fits beside the heading.
const narrow = useNarrowViewport()

function surpriseMe() {
  const pick = pickSurprise(surprises.value, lastSurprise)
  if (!pick?.slug) return
  lastSurprise = pick.slug
  void router.push(localePath(`/events/${pick.slug}`))
}
</script>

<template>
  <main class="mx-auto max-w-5xl space-y-12 p-4 sm:p-8">
    <section class="relative pt-8 pb-12 sm:pt-6 sm:pb-16">
      <div class="relative flex flex-col items-center gap-5 text-center">
        <!-- The stamp carries both the name and the tagline as artwork, per locale. The ambient
             glow went with the pulse mark — its premise was that the mark is its light source, and
             a rubber stamp is ink, not light. -->
        <ClubStamp class="w-full max-w-lg text-foreground" />
        <!-- The accessible equivalent of the artwork above, so it says the same words. It replaces
             the separate tagline line the stamp now contains — which was hard-coded English and so
             showed the wrong language on /de; `footer.tagline` is the catalogue's tagline rather
             than a footer string, and the footer already reads it. -->
        <h1 class="sr-only">Event Junkie — {{ t('footer.tagline') }}</h1>
        <!-- The list is the primary way in: the sections below are already a list, and a visitor
             who wants more of it wants the filters, not a month grid. The calendar stays one click
             away for whoever has a date in mind (#366), the map for whoever asks what is near. -->
        <div class="flex flex-wrap justify-center gap-3">
          <Button as-child size="lg">
            <RouterLink :to="localePath('/events')">
              <Compass />
              {{ t('common.nav.events') }}
            </RouterLink>
          </Button>
          <Button as-child size="lg" variant="outline">
            <RouterLink :to="localePath('/calendar')">
              <CalendarDays />
              {{ t('common.nav.calendar') }}
            </RouterLink>
          </Button>
          <Button as-child size="lg" variant="outline">
            <RouterLink :to="localePath('/map')">
              <MapIcon />
              {{ t('common.nav.map') }}
            </RouterLink>
          </Button>
        </div>
      </div>
    </section>

    <!-- Pulled up into the hero's bottom padding: with the section rhythm on top it sat about
         100px below the buttons. `mb-8` replaces the rhythm's margin below, so Today follows the
         notice it belongs to. One block, so the festival notice and the market teaser share one
         rule; `empty:hidden` keeps an empty block from pulling the next section up. -->
    <div class="-mt-12 mb-8 empty:hidden sm:-mt-14">
      <FestivalNotice />

      <aside
        v-if="christmasMarketSeason"
        :aria-label="t('christmasMarkets.homeTeaser')"
        class="border-b border-border first:border-t"
        data-testid="christmas-market-teaser"
      >
        <div class="space-y-1 py-4 text-body">
          <RouterLink
            :to="localePath('/christmas-markets')"
            :class="['inline-flex items-center gap-1 font-medium', TEXT_LINK_CLASS]"
          >
            <TreePine aria-hidden="true" class="size-4" />
            {{ t('christmasMarkets.homeTeaser') }}
          </RouterLink>
          <p class="text-muted-foreground">{{ t('christmasMarkets.homeTeaserHint') }}</p>
        </div>
      </aside>
    </div>

    <!-- Headings by scale, not the mono eyebrow: at 14 px "Upcoming" sat in the grid's own rhythm
         and read as one more row of cards (#2347). The count stays outside the heading's name. -->
    <section class="space-y-4">
      <!-- One line at every width: below `sm` the button is icon-only, and a long count truncates
           before the heading would wrap. -->
      <div class="flex items-baseline gap-x-3">
        <h2 :class="[SECTION_TITLE_CLASS, 'shrink-0 whitespace-nowrap']">{{ t('home.today') }}</h2>
        <span
          v-if="todayTotal"
          class="min-w-0 truncate text-body text-muted-foreground tabular-nums"
        >
          {{ t('home.eventCount', { count: todayTotal }) }}
        </span>
        <!-- Hidden when no small room qualifies, rather than a button that leads nowhere. -->
        <Button
          v-if="surprises.length"
          class="ml-auto self-center"
          :size="narrow ? 'icon' : 'sm'"
          variant="outline"
          :title="t('home.surpriseMeHint', { capacity: SMALL_ROOM_CAPACITY })"
          @click="surpriseMe"
        >
          <Dices aria-hidden="true" />
          <!-- Still the button's name below `sm`, where only the dice show. -->
          <span class="sr-only sm:not-sr-only">{{ t('home.surpriseMe') }}</span>
        </Button>
      </div>
      <p v-if="today.loading.value" class="text-body text-muted-foreground">
        {{ today.retrying.value ? t('errors.retrying') : t('common.states.loading') }}
      </p>
      <ErrorLine v-else-if="today.error.value">
        {{ today.error.value }}
      </ErrorLine>
      <p v-else-if="!today.data.value?.length" class="text-body text-muted-foreground">
        {{ t('home.todayEmpty') }}
      </p>
      <TodayEvents v-else v-model:expanded="todayExpanded" :events="today.data.value ?? []" />
    </section>

    <section class="space-y-4 border-t border-border pt-8">
      <h2 :class="SECTION_TITLE_CLASS">{{ t('home.upcoming') }}</h2>
      <p v-if="upcoming.loading.value" class="text-body text-muted-foreground">
        {{ upcoming.retrying.value ? t('errors.retrying') : t('common.states.loading') }}
      </p>
      <ErrorLine v-else-if="upcoming.error.value">
        {{ upcoming.error.value }}
      </ErrorLine>
      <p v-else-if="!upcoming.data.value?.length" class="text-body text-muted-foreground">
        {{ t('home.upcomingEmpty') }}
      </p>
      <template v-else>
        <div v-if="compact" :class="CARD_LIST_CLASS">
          <EventRow v-for="event in upcoming.data.value" :key="event.slug" :event="event" />
        </div>
        <div v-else :class="CARD_GRID_CLASS">
          <EventCard v-for="event in upcoming.data.value" :key="event.slug" :event="event" />
        </div>
        <!-- Same family as Today's expand button; the arrow says these leave the page. -->
        <div class="flex flex-wrap gap-3">
          <Button as-child variant="outline">
            <RouterLink :to="localePath('/events')">
              {{ t('home.seeAllUpcoming') }}
              <ArrowRight aria-hidden="true" data-icon="inline-end" />
            </RouterLink>
          </Button>
          <Button as-child variant="outline">
            <RouterLink :to="localePath('/week')">
              {{ t('home.thisWeek') }}
              <ArrowRight aria-hidden="true" data-icon="inline-end" />
            </RouterLink>
          </Button>
        </div>
      </template>
    </section>
  </main>
</template>
