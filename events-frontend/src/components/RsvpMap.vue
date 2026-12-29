<script lang="ts" setup>
/**
 * My calendar's map: every upcoming event the visitor is interested in or going to, pinned by venue.
 * No filters: the list is short, and the panel names each event's date.
 */
import { computed, onMounted, ref, useTemplateRef } from 'vue'
import { RouterLink } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { fetchRsvpCalendar } from '@/api/account'
import ErrorLine from '@/components/ErrorLine.vue'
import EventRow from '@/components/EventRow.vue'
import { LazyVenueMap as VenueMap } from '@/components/lazyVenueMap'
import MapPanel from '@/components/MapPanel.vue'
import { Button } from '@/components/ui/button'
import { useAsync } from '@/composables/useAsync'
import { useLocalePath } from '@/composables/useLocalePath'
import { useRsvps } from '@/composables/useRsvps'
import { clampToCalendarWindow } from '@/lib/dateRanges'
import { isPastEvent, todayIso, venueLocationLine } from '@/lib/format'
import { groupByVenue, type MapPin, strongestRsvp, venuePin } from '@/lib/mapPins'
import { CARD_LIST_CLASS, TEXT_LINK_CLASS } from '@/lib/utils'
import { webglSupported } from '@/lib/webgl'

const { t } = useI18n()
const localePath = useLocalePath()
const { statuses } = useRsvps()

/** Today to the end of the window the calendar endpoint accepts. */
function upcoming() {
  const from = todayIso()
  return fetchRsvpCalendar(from, clampToCalendarWindow(from, '9999-12-31'))
}

const { data, error, loading, run } = useAsync(upcoming, 'errors.subject.myCalendar')
onMounted(run)

const events = computed(() => (data.value ?? []).filter((event) => !isPastEvent(event)))
const groups = computed(() => groupByVenue(events.value))
const pinned = computed(() => groups.value.reduce((sum, group) => sum + group.events.length, 0))
const unpinned = computed(() => events.value.length - pinned.value)

const pins = computed<MapPin[]>(() =>
  groups.value
    .map(({ venue, events: atVenue }) => {
      const rsvp = strongestRsvp(atVenue.map((event) => statuses.value[event.slug]))
      const plan = rsvp ? `, ${t(`map.pinPlan.${rsvp}`)}` : ''
      const label = t('map.pinLabel', { venue: venue.name ?? '', count: atVenue.length })
      return venuePin(venue, label + plan, atVenue.length > 1 ? String(atVenue.length) : '', {
        rsvp,
        weight: atVenue.length,
        note: t('map.eventCount', { count: atVenue.length }),
      })
    })
    .filter((pin): pin is MapPin => pin !== null),
)

const unavailable = ref(!webglSupported())
const selected = ref<string | null>(null)
const venueMap = useTemplateRef<{ focusPin(slug: string): void }>('venueMap')
const selectedGroup = computed(
  () => groups.value.find((group) => group.venue.slug === selected.value) ?? null,
)
const location = computed(() => venueLocationLine(selectedGroup.value?.venue))

function closePanel() {
  const slug = selected.value
  selected.value = null
  if (slug) venueMap.value?.focusPin(slug)
}
</script>

<template>
  <div class="space-y-4">
    <p v-if="loading" class="text-body text-muted-foreground">{{ t('common.states.loading') }}</p>
    <ErrorLine v-else-if="error">{{ error }}</ErrorLine>
    <div v-else-if="!pins.length" class="space-y-3">
      <p class="text-body text-muted-foreground">{{ t('account.rsvp.map.empty') }}</p>
      <Button as-child variant="outline">
        <RouterLink :to="localePath('/map')">{{ t('account.rsvp.map.browse') }}</RouterLink>
      </Button>
    </div>
    <p v-else class="text-body text-muted-foreground">
      {{
        t('map.resultCount', {
          events: t('map.eventCount', { count: pinned }),
          venues: t('map.venueCount', { count: pins.length }),
        })
      }}
      <template v-if="unpinned">
        ·
        <RouterLink :class="TEXT_LINK_CLASS" :to="localePath('/my-calendar')">
          {{ t('map.unpinned', { count: unpinned }) }}
        </RouterLink>
      </template>
    </p>

    <div v-if="unavailable" class="space-y-3">
      <p class="text-body text-muted-foreground">{{ t('map.unavailable') }}</p>
      <Button as-child variant="outline">
        <RouterLink :to="localePath('/my-calendar')">{{ t('map.showList') }}</RouterLink>
      </Button>
    </div>
    <VenueMap
      v-else-if="pins.length"
      ref="venueMap"
      v-model:selected="selected"
      :pins="pins"
      @unavailable="unavailable = true"
    >
      <MapPanel
        v-if="selectedGroup"
        :subtitle="location"
        :title="selectedGroup.venue.name ?? undefined"
        :to="localePath(`/venues/${selectedGroup.venue.slug}`)"
        @close="closePanel"
      >
        <div :class="CARD_LIST_CLASS">
          <EventRow v-for="event in selectedGroup.events" :key="event.slug" :event="event" />
        </div>
      </MapPanel>
    </VenueMap>
  </div>
</template>
