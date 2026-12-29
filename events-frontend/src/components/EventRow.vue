<script lang="ts" setup>
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import type { EventSummary } from '@/api/types'
import BaseBadge from '@/components/BaseBadge.vue'
import EventRowWhen from '@/components/EventRowWhen.vue'
import LiveDot from '@/components/LiveDot.vue'
import PickBadge from '@/components/PickBadge.vue'
import { eventLabel } from '@/lib/format'
import { useEventState } from '@/composables/useEventState'
import { useRsvps } from '@/composables/useRsvps'
import { useLocalePath } from '@/composables/useLocalePath'
import { useI18n } from 'vue-i18n'

/**
 * One event as a line of text, for the compact view (#1371).
 *
 * It carries what `EventCard` carries below its poster, and nothing else: no surface, no border of
 * its own, no image. The container draws the hairline between two rows, so a row that ends a list
 * has no trailing rule.
 */
const props = withDefaults(
  defineProps<{
    event: EventSummary
    /** Heading level, which belongs to the page rather than to the row — see `EventCard.vue`. */
    as?: 'h2' | 'h3' | 'h4'
    /**
     * Whether a featured event shows its "Our pick" pill (#3065). The page decides: `/events` marks
     * a pick, and the home page, the map and the calendar do not.
     */
    marksPick?: boolean
    /** How far the event is from the visitor's chosen origin, already formatted (#5010). */
    distance?: string
    /**
     * A state word the page knows and the event does not, such as a market's "Last day" (#5006). It takes the
     * coloured slot in place of the event's own state, but not a past or a cancelled one.
     */
    marker?: string
  }>(),
  { as: 'h3', marksPick: false, marker: undefined },
)

const { t } = useI18n()
const localePath = useLocalePath()

const { eventTypes, isFree, isLive, isPast, language, liveLabel, price, state, status, timeHint } =
  useEventState(() => props.event)

const showsMarker = computed(() => !!props.marker && !isPast.value && !status.value)
const shownState = computed(() =>
  showsMarker.value ? { label: props.marker ?? '', class: 'text-primary' } : state.value,
)
// The marker can displace "on now", and then the dot has to say it again.
const dotLabel = computed(() => (showsMarker.value ? t('events.card.onNow') : liveLabel.value))

// Venue, kind of night and genres read as one list, as they do on the card (#1248).
const meta = computed(() =>
  [
    props.event.venue?.name,
    ...eventTypes.value,
    language.value,
    ...(props.event.genreTags ?? []),
  ].filter(Boolean),
)

// A running free event, or a market's marker, takes the state word, so the price slot says "Free" (#7663).
const showsFree = computed(() => isFree.value && shownState.value?.label !== t('events.card.free'))

const showsPick = computed(() => props.marksPick && props.event.featured === true)

// The visitor's own plan for this event (#3892): a mark, not a control, because the row is a link.
const { statuses } = useRsvps()
const rsvp = computed(() => (props.event.slug ? statuses.value[props.event.slug] : undefined))
</script>

<template>
  <!-- A container, so the row lays itself out by its own width: the map's side panel is narrow on a wide screen. -->
  <RouterLink
    :to="localePath(`/events/${event.slug}`)"
    class="group @container flex items-baseline gap-x-3 py-3 @lg:gap-x-8"
  >
    <!-- Wide: the date and time are a column of their own, so every title starts on one edge. -->
    <span class="hidden w-44 shrink-0 text-meta text-muted-foreground tabular-nums @lg:inline">
      <EventRowWhen :event="event" :time-hint="timeHint" />
    </span>
    <div class="min-w-0 flex-1">
      <!-- A pick's line may wrap, so on a phone the title moves under the pill instead of shrinking to a word. -->
      <div :class="['flex items-baseline gap-x-3', showsPick && 'flex-wrap gap-y-1']">
        <!-- Wide, the dot hangs in the gap before the title, so a live title starts on the same edge. -->
        <LiveDot v-if="isLive" :label="dotLabel" class="@lg:-ml-5" />
        <PickBadge v-if="showsPick" small class="shrink-0 self-center" />
        <component
          :is="as"
          :title="eventLabel(event.title, event.venue?.name)"
          :class="[
            'min-w-0 flex-1 truncate text-body font-medium group-hover:underline group-hover:underline-offset-4',
            showsPick && 'basis-40',
          ]"
        >
          {{ event.title }}
        </component>
        <span v-if="price" class="shrink-0 text-meta font-medium text-foreground">{{ price }}</span>
        <span v-else-if="showsFree" class="shrink-0 text-meta font-medium text-success">
          {{ t('events.card.free') }}
        </span>
        <span v-if="distance" class="shrink-0 text-meta text-muted-foreground tabular-nums">
          {{ distance }}
        </span>
      </div>
      <p class="truncate text-meta text-muted-foreground">
        <BaseBadge v-if="rsvp" class="mr-2 py-0" data-testid="rsvp-badge" variant="primary">
          {{ t(rsvp === 'going' ? 'account.rsvp.badgeGoing' : 'account.rsvp.badgeInterested') }}
        </BaseBadge>
        <!-- The row has no poster to carry it, so the festival's pill opens the second line and the
             title keeps its width on a phone (#3273). -->
        <BaseBadge
          v-if="event.festival?.name"
          :title="t('events.card.partOf', { name: event.festival.name })"
          class="mr-2 py-0"
          data-testid="festival-badge"
        >
          {{ event.festival.name }}
        </BaseBadge>
        <!-- Narrow: the date and time open the second line, so the title has the first to itself. -->
        <span class="tabular-nums @lg:hidden">
          <EventRowWhen :event="event" :time-hint="timeHint" />
          <span v-if="shownState || meta.length" aria-hidden="true"> · </span>
        </span>
        <span v-if="shownState" :class="['font-medium', shownState.class]">{{
          shownState.label
        }}</span>
        <span v-if="shownState && meta.length" aria-hidden="true"> · </span>
        <span v-if="meta.length">{{ meta.join(' · ') }}</span>
      </p>
    </div>
  </RouterLink>
</template>
