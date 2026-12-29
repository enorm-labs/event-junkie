<script lang="ts" setup>
import { computed } from 'vue'
import type { EventSummary } from '@/api/types'
import EventPoster from '@/components/EventPoster.vue'
import PosterCardShell from '@/components/PosterCardShell.vue'
import BaseBadge from '@/components/BaseBadge.vue'
import LiveDot from '@/components/LiveDot.vue'
import PickBadge from '@/components/PickBadge.vue'
import { eventLabel } from '@/lib/format'
import { useEventState } from '@/composables/useEventState'
import { useRsvps } from '@/composables/useRsvps'
import { useFormat } from '@/composables/useFormat'
import { useGenreFamilies } from '@/composables/useGenreFamilies'
import { useLocalePath } from '@/composables/useLocalePath'
import { useI18n } from 'vue-i18n'
import { CARD_LEAD_CLASS, CARD_LEAD_POSTER_ASPECT } from '@/lib/utils'

const props = withDefaults(
  defineProps<{
    event: EventSummary
    /**
     * Heading level for the card's title: which level is a property of the page, not the card. On
     * the home and detail pages a section `h2` sits above the grid, so `h3`; on `/events` the
     * cards hang off the page `h1`, so `h2`, or axe's `heading-order` trips. Sets the heading
     * element, not the card's root.
     */
    as?: 'h2' | 'h3' | 'h4'
    /** The first card of a list, whose poster is a likely LCP element: see `CachedImage`. */
    priority?: boolean
    /**
     * The curated pick that leads `/events` (#1262): both grid columns, a 2:1 poster, an "Our pick"
     * pill on the poster and a larger title. The heading level stays `as`, because a bigger tile is not a
     * higher rank in the outline.
     */
    lead?: boolean
  }>(),
  { as: 'h3', priority: false, lead: false },
)

const { formatEventDates, formatEventTime, formatShortDate } = useFormat()

const posterDate = computed(() => formatShortDate(props.event.eventDate))
// Empty for a run without a time, whose date range already says enough (#4987).
const time = computed(() => formatEventTime(props.event))
const genreFamilies = useGenreFamilies()

const { eventTypes, isFree, isLive, language, liveLabel, price, state, timeHint } = useEventState(
  () => props.event,
)

// Type and genre are different taxonomies, but both are filter values in the query string, so
// they read as one list (#1248).
const taxonomy = computed(() =>
  [...eventTypes.value, language.value, ...(props.event.genreTags ?? [])].filter(Boolean),
)

const localePath = useLocalePath()

// The visitor's own plan for this event (#3892): a mark, not a control, because the card is a link.
const { statuses } = useRsvps()
const rsvp = computed(() => (props.event.slug ? statuses.value[props.event.slug] : undefined))

const { t } = useI18n()

// A running free event spends the state word on the run, so the price slot says "Free" (#7663).
const showsFree = computed(() => isFree.value && state.value?.label !== t('events.card.free'))
</script>

<template>
  <PosterCardShell
    :to="localePath(`/events/${event.slug}`)"
    :class="lead && CARD_LEAD_CLASS"
    :image-url="event.imageUrl"
    :image-sources="event.imageSources"
    :priority="priority"
    :aspect="lead ? CARD_LEAD_POSTER_ASPECT : undefined"
    :sizes="lead ? '(min-width: 640px) 960px, 100vw' : undefined"
  >
    <template #fallback>
      <EventPoster
        :title="event.title"
        :eyebrow="posterDate"
        :event-type="event.eventType"
        :families="genreFamilies(event.genreTags)"
        :aspect="lead ? CARD_LEAD_POSTER_ASPECT : undefined"
      />
    </template>
    <template #overlay>
      <!-- Siblings of the image, not inside it, so they keep their colour while the poster is grey. The
           lead's pill says why this tile is larger: a person chose it (#1262). The festival's says
           which city-wide week the night is part of (#3273). -->
      <div
        v-if="lead || event.festival?.name || rsvp"
        class="absolute top-3 right-3 left-3 z-10 flex flex-col items-start gap-2"
      >
        <PickBadge v-if="lead" />
        <!-- Right-aligned, so it never covers the drawn poster's date in the top-left corner. -->
        <BaseBadge v-if="rsvp" class="self-end" data-testid="rsvp-badge" variant="primary">
          {{ t(rsvp === 'going' ? 'account.rsvp.badgeGoing' : 'account.rsvp.badgeInterested') }}
        </BaseBadge>
        <BaseBadge
          v-if="event.festival?.name"
          :title="t('events.card.partOf', { name: event.festival.name })"
          class="max-w-full truncate"
          data-testid="festival-badge"
          variant="primary"
        >
          {{ event.festival.name }}
        </BaseBadge>
      </div>
    </template>
    <div class="min-w-0 space-y-1">
      <div class="flex min-w-0 items-center gap-2">
        <LiveDot v-if="isLive" :label="liveLabel" />
        <!--
            Both lines are `truncate`d, so the native `title` spells each out on hover, sharing
            `eventLabel` with the calendar cells. Scoped to the clipped elements, not the card.
          -->
        <component
          :is="as"
          :title="eventLabel(event.title, event.venue?.name)"
          :class="['truncate font-semibold', lead ? 'text-section' : 'text-lede']"
        >
          {{ event.title }}
        </component>
      </div>
      <p
        v-if="event.subtitle"
        :title="event.subtitle"
        class="truncate text-body text-muted-foreground"
      >
        {{ event.subtitle }}
      </p>
      <p class="text-body text-muted-foreground">
        {{ formatEventDates(event) }}
        <template v-if="time">
          ·
          <span :title="timeHint ?? undefined">
            {{ time }}
            <span v-if="timeHint" class="sr-only">({{ timeHint }})</span>
          </span>
        </template>
        <template v-if="event.venue?.name"> · {{ event.venue.name }}</template>
      </p>
      <p
        v-if="state || taxonomy.length || price || showsFree"
        class="flex flex-wrap items-baseline gap-x-2 text-body text-muted-foreground"
      >
        <span v-if="state" :class="['font-medium', state.class]">{{ state.label }}</span>
        <span v-if="state && taxonomy.length" aria-hidden="true">·</span>
        <span v-if="taxonomy.length">{{ taxonomy.join(' · ') }}</span>
        <span v-if="price" class="ml-auto text-body font-medium text-foreground">
          {{ price }}
        </span>
        <span v-else-if="showsFree" class="ml-auto text-body font-medium text-success">
          {{ t('events.card.free') }}
        </span>
      </p>
    </div>
  </PosterCardShell>
</template>
