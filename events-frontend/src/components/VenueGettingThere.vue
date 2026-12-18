<script lang="ts" setup>
/**
 * How to reach a venue, the same on the event page and the venue page: "On the map · Directions" in one row, then the
 * nearby stations below a gap. Two links in one row read as actions. "Directions" alone above the stations read as
 * their heading.
 */
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { RouterLink } from 'vue-router'
import type { NearbyStop } from '@/api/types'
import DirectionsLink from '@/components/DirectionsLink.vue'
import NearbyStops from '@/components/NearbyStops.vue'
import { useLocalePath } from '@/composables/useLocalePath'
import { type Place, venuePosition } from '@/lib/mapPins'
import { TEXT_LINK_CLASS } from '@/lib/utils'

const props = defineProps<{
  place: Place | null | undefined
  stops?: readonly NearbyStop[] | null
}>()

const { t } = useI18n()
const localePath = useLocalePath()

const located = computed(() => venuePosition(props.place ?? undefined) !== null)
/** The map centred on this venue with its pin open; none without a coordinate to centre on. */
const mapLink = computed(() =>
  props.place?.slug && located.value
    ? { path: localePath('/map'), query: { focus: props.place.slug } }
    : null,
)
</script>

<template>
  <div v-if="located || stops?.length" class="space-y-3">
    <p v-if="located" class="text-body text-muted-foreground" data-testid="venue-map-links">
      <template v-if="mapLink">
        <RouterLink :to="mapLink" :class="TEXT_LINK_CLASS" data-testid="venue-map-link">{{
          t('detail.venue.onMap')
        }}</RouterLink
        >{{ ' · ' }}</template
      ><DirectionsLink :venue="place" />
    </p>
    <NearbyStops :stops="stops" />
  </div>
</template>
