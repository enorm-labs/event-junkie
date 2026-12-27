<script lang="ts" setup>
import { LocateFixed } from '@lucide/vue'
import { computed, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import type { VenueListItem } from '@/api/types'
import { describeError } from '@/api/client'
import { retryTransient } from '@/api/retry'
import { Button } from '@/components/ui/button'
import AccessFilter, { type WheelchairChoice } from '@/components/AccessFilter.vue'
import ClearAllFilters from '@/components/ClearAllFilters.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import { LazyVenueMap as VenueMap } from '@/components/lazyVenueMap'
import ListFilterBar from '@/components/ListFilterBar.vue'
import ListPage from '@/components/ListPage.vue'
import MapPanel from '@/components/MapPanel.vue'
import LocateStatus from '@/components/LocateStatus.vue'
import MultiSelectFilter from '@/components/MultiSelectFilter.vue'
import NearOriginControls from '@/components/NearOriginControls.vue'
import PaginationControls from '@/components/PaginationControls.vue'
import SortControl from '@/components/SortControl.vue'
import ToggleButton from '@/components/ToggleButton.vue'
import VenueCard from '@/components/VenueCard.vue'
import VenueFeaturesEmpty from '@/components/VenueFeaturesEmpty.vue'
import VenueRow from '@/components/VenueRow.vue'
import { useCompactView } from '@/composables/useCompactView'
import { useListQuery } from '@/composables/useListQuery'
import { useLocalePath } from '@/composables/useLocalePath'
import { useLocation } from '@/composables/useLocation'
import { usePagedList } from '@/composables/usePagedList'
import { useFilterOptions } from '@/composables/useFilterOptions'
import {
  type FeatureCounts,
  fetchAllVenues,
  fetchVenueFeatureCounts,
  useVenueSearch,
  type VenueSearchParams,
} from '@/composables/useVenues'
import { districtLabel } from '@/lib/districts'
import { feedbackMailto } from '@/lib/feedback'
import { venueLocationLine } from '@/lib/format'
import { formatDistance, type Position } from '@/lib/geo'
import { coarseAccuracy } from '@/lib/nearOrigin'
import { CONTROLLER } from '@/lib/legal'
import { type MapPin, nearby, radiusFromQuery, radiusQuery, venuePin } from '@/lib/mapPins'
import { ACCESS_FILTERS } from '@/lib/venueCharacters'
import { webglSupported } from '@/lib/webgl'
import { useI18n } from 'vue-i18n'
import {
  CARD_GRID_CLASS,
  CARD_LIST_CLASS,
  CARD_LIST_UNDER_BAR_CLASS,
  RESULTS_BAR_CLASS,
  SECTION_TITLE_CLASS,
  TEXT_LINK_CLASS,
  UNDERLINED_LINK_CLASS,
} from '@/lib/utils'

const PAGE_SIZE = 24

/** The selects behind "More filters", laid out as `EventFilterBar` lays out its own (#1830). */
const SELECT_ROW_CLASS = 'grid w-full grid-cols-2 gap-3 sm:flex sm:w-auto sm:flex-wrap'
const SELECT_CLASS = 'w-full min-w-0 truncate sm:w-auto'

// Loaded only when the map is shown: MapLibre is the heaviest dependency the site has.
const venueMap = useTemplateRef<{ center(): Position | null; focusPin(slug: string): void }>(
  'venueMap',
)

const route = useRoute()
const router = useRouter()

const { queryString, queryList, applyFilters, sort, sortParam, sortOptions } = useListQuery()

/** The multi-value filters, undefined when empty so they drop out of the request. */
function listParam(key: string): string[] | undefined {
  const values = queryList(key)
  return values.length ? values : undefined
}

/**
 * The listing filter as the BFF takes it: one of the two options chosen is that side, none or both
 * is every venue (#2766).
 */
const LISTINGS = ['imported', 'not-imported'] as const
const imported = computed(() => {
  const chosen = queryList('listing')
  if (chosen.length !== 1) return undefined
  return chosen[0] === 'imported' ? true : chosen[0] === 'not-imported' ? false : undefined
})

/** `full` or `partial` (#7094); any other value is dropped rather than sent, so a stale link shows every venue. */
const wheelchair = computed<WheelchairChoice | undefined>(() => {
  const value = queryString('wheelchair')
  return value === 'full' || value === 'partial' ? value : undefined
})

const params = computed<VenueSearchParams>(() => ({
  q: queryString('q') || undefined,
  district: listParam('district'),
  sort: sortParam.value,

  type: listParam('type'),
  family: listParam('family'),
  eventType: listParam('eventType'),
  character: listParam('character'),
  wheelchair: wheelchair.value,
  imported: imported.value,
  page: queryString('page') ? Number(queryString('page')) : 0,
  size: PAGE_SIZE,
}))

const { data: page, error, loading, retrying, run } = useVenueSearch(() => params.value)

// Paging, the clamp on an out-of-range `?page=`, and the reload on any query change.
const { currentPage, totalPages, pageLink } = usePagedList(page, run)

/** A filter beyond the name search, so an empty list can name the filters as its cause. */
const FILTER_KEYS = [
  'district',
  'type',
  'character',
  'wheelchair',
  'family',
  'eventType',
  'listing',
]
const hasFilters = computed(() => FILTER_KEYS.some((key) => queryList(key).length))
/** How many of them are set, for the "More filters" toggle; each counts once, however many values it holds. */
const moreCount = computed(() => FILTER_KEYS.filter((key) => queryList(key).length).length)

// Features combine with AND (#2670): with two or more chosen, an empty list names them as the cause.
const features = computed(() => queryList('character'))

function removeFeature(feature: string) {
  applyFilters({ character: features.value.filter((value) => value !== feature) })
}

// A link from before #7094 carries the wheelchair level as a feature: move it to `wheelchair`, so the access filter shows
// it. "Not accessible" is no filter, so it drops out.
const LEGACY_LEVELS: Record<string, WheelchairChoice | undefined> = {
  'wheelchair-accessible': 'full',
  'partly-wheelchair-accessible': 'partial',
  'not-wheelchair-accessible': undefined,
}

watch(
  features,
  (values) => {
    const legacy = values.filter((value) => value in LEGACY_LEVELS)
    if (!legacy.length) return
    router.replace({
      query: {
        ...route.query,
        character: values.filter((value) => !(value in LEGACY_LEVELS)),
        wheelchair: wheelchair.value ?? LEGACY_LEVELS[legacy[0]!],
      },
    })
  },
  { immediate: true },
)

// Both filters write `character`; each one replaces only its own tags and keeps the other's.
const accessTags = computed(() => features.value.filter((value) => ACCESS_FILTERS.includes(value)))
const characterTags = computed(() =>
  features.value.filter((value) => !ACCESS_FILTERS.includes(value)),
)

function applyCharacters(tags: string[]) {
  applyFilters({ character: [...tags, ...accessTags.value] })
}

function applyAccess(value: { wheelchair?: WheelchairChoice; tags: string[] }) {
  applyFilters({ character: [...characterTags.value, ...value.tags], wheelchair: value.wheelchair })
}

// The map is a second view of the same search, in the URL so a shared link opens on it.
const showMap = computed(() => queryString('view') === 'map')

function setView(view: 'list' | 'map') {
  router.push({
    query: { ...route.query, view: view === 'map' ? 'map' : undefined, page: undefined },
  })
}

/** The list's filters without its paging: the map shows every match. */
const mapFilters = computed(() => ({
  q: params.value.q,
  district: params.value.district,
  type: params.value.type,
  family: params.value.family,
  eventType: params.value.eventType,
  character: params.value.character,
  wheelchair: params.value.wheelchair,
  imported: params.value.imported,
}))

// How many venues each feature leaves (#2671). A failed request, such as a BFF without the
// endpoint during a rollout, leaves the filter without counts and every option enabled.
const featureCounts = shallowRef<FeatureCounts>()
let countsCall = 0

async function loadFeatureCounts() {
  const call = ++countsCall
  const counts = await fetchVenueFeatureCounts(mapFilters.value)
  if (call === countsCall) featureCounts.value = counts
}

watch(() => JSON.stringify(mapFilters.value), loadFeatureCounts, { immediate: true })

const mapVenues = shallowRef<VenueListItem[]>([])
const mapLoading = ref(false)
const mapRetrying = ref(false)
const mapError = ref<string | null>(null)
const mapUnavailable = ref(!webglSupported())
const selected = ref<string | null>(null)

let mapGeneration = 0

async function loadMap() {
  if (!showMap.value) return
  const call = ++mapGeneration
  mapLoading.value = true
  mapRetrying.value = false
  try {
    const venues = await retryTransient(() => fetchAllVenues(mapFilters.value), {
      isStale: () => call !== mapGeneration,
      onRetry: () => (mapRetrying.value = true),
    })
    if (call !== mapGeneration) return
    mapVenues.value = venues
    mapError.value = null
  } catch (e) {
    if (call !== mapGeneration) return
    mapVenues.value = []
    mapError.value = describeError(e, 'errors.subject.venues')
  } finally {
    if (call === mapGeneration) {
      mapLoading.value = false
      mapRetrying.value = false
    }
  }
}

watch(() => [showMap.value, JSON.stringify({ ...params.value, page: undefined })], loadMap, {
  immediate: true,
})

const { t, locale } = useI18n()

const emptyText = computed(() => t(hasFilters.value ? 'venues.emptyFiltered' : 'venues.empty'))

const {
  venueTypeOptions,
  venueCharacterOptions,
  accessOptions,
  familyOptions,
  eventTypeOptions,
  districtOptions,
} = useFilterOptions()
// OTHER is no type a venue is chosen by; the derivation never stores it.
const hostOptions = computed(() => eventTypeOptions.value.filter(({ value }) => value !== 'OTHER'))
const listingOptions = computed(() =>
  LISTINGS.map((value) => ({
    value,
    label: t(value === 'imported' ? 'venues.listing.imported' : 'venues.listing.notImported'),
  })),
)

// The same origin as the events map's "near me": a position chosen there is still chosen here.
const { origin, state: locateState, locate, clear: clearOrigin } = useLocation()
const radiusKm = computed(() => radiusFromQuery(queryString('radius')))

/** The map's venues within the radius, nearest first; null until the visitor picks an origin. */
const near = computed(() =>
  origin.value
    ? nearby(
        mapVenues.value.map((venue) => ({ venue })),
        origin.value,
        radiusKm.value,
      )
    : null,
)
const nearSlugs = computed(() => new Set(near.value?.map(({ venue }) => venue.slug)))

const pins = computed<MapPin[]>(() =>
  mapVenues.value
    .map((venue) =>
      venuePin(venue, venue.name ?? '', undefined, {
        dimmed: !!near.value && !nearSlugs.value.has(venue.slug),
        // A venue we do not import has nothing to show here, so its pin is the muted one (#2766).
        quiet: venue.imported === false,
        note: districtLabel(venue.district),
      }),
    )
    .filter((pin): pin is MapPin => pin !== null),
)

const coarse = computed(() => coarseAccuracy(origin.value, radiusKm.value, locale.value))

function distance(km: number): string {
  return formatDistance(km, locale.value)
}

function selectRadius(radius: number) {
  applyFilters({ radius: radiusQuery(radius) })
}

/** Venues without a coordinate: named, so a venue missing from the map is not taken for one we lack. */
const unpinnedCount = computed(() => mapVenues.value.length - pins.value.length)

const selectedVenue = computed(
  () => mapVenues.value.find((venue) => venue.slug === selected.value) ?? null,
)

const selectedLocation = computed(() => venueLocationLine(selectedVenue.value))

// The panel goes with the click, so focus goes back to the pin that opened it.
function closePanel() {
  const slug = selected.value
  selected.value = null
  if (slug) venueMap.value?.focusPin(slug)
}

// The compact view is a global display preference — see `useCompactView`.
const { compact } = useCompactView()
const localePath = useLocalePath()
</script>

<template>
  <ListPage :subtitle="t('venues.subtitle')" :title="t('venues.title')">
    <template #header>
      <p class="text-body text-muted-foreground">
        {{ t('venues.missing') }}
        <a
          :href="feedbackMailto(t('venues.missingSubject'), t('venues.missingBody'))"
          :class="[UNDERLINED_LINK_CLASS, 'text-foreground']"
          >{{ CONTROLLER.email }}</a
        >
      </p>
    </template>

    <ListFilterBar :more-count="moreCount" :placeholder="t('venues.searchPlaceholder')">
      <template #more>
        <div :class="SELECT_ROW_CLASS">
          <MultiSelectFilter
            :all-label="t('venues.allDistricts')"
            :class="SELECT_CLASS"
            :clear-label="t('venues.clearDistricts')"
            :count-label="(n) => t('venues.districtsSelected', { n })"
            :label="t('venues.byDistrict')"
            :options="districtOptions"
            :selected="queryList('district')"
            @change="applyFilters({ district: $event })"
          />
          <MultiSelectFilter
            :all-label="t('venues.allTypes')"
            :class="SELECT_CLASS"
            :clear-label="t('venues.clearTypes')"
            :count-label="(n) => t('venues.typesSelected', { n })"
            :label="t('venues.byType')"
            :options="venueTypeOptions"
            :selected="queryList('type')"
            @change="applyFilters({ type: $event })"
          />
          <MultiSelectFilter
            :all-label="t('venues.allCharacters')"
            :class="SELECT_CLASS"
            :clear-label="t('venues.clearCharacters')"
            :count-label="(n) => t('venues.charactersSelected', { n })"
            :counts="featureCounts"
            :hint="t('venues.characterHint')"
            :label="t('venues.byCharacter')"
            :options="venueCharacterOptions"
            :selected="characterTags"
            @change="applyCharacters"
          />
          <AccessFilter
            :class="SELECT_CLASS"
            :counts="featureCounts"
            :options="accessOptions"
            :selected="accessTags"
            :wheelchair="wheelchair"
            @change="applyAccess"
          />
          <MultiSelectFilter
            :all-label="t('venues.allGenres')"
            :class="SELECT_CLASS"
            :clear-label="t('venues.clearFamilies')"
            :count-label="(n) => t('venues.familiesSelected', { n })"
            :label="t('venues.byGenre')"
            :options="familyOptions"
            :selected="queryList('family')"
            @change="applyFilters({ family: $event })"
          />
          <MultiSelectFilter
            :all-label="t('venues.allEventTypes')"
            :class="SELECT_CLASS"
            :clear-label="t('venues.clearEventTypes')"
            :count-label="(n) => t('venues.eventTypesSelected', { n })"
            :label="t('venues.byEventType')"
            :options="hostOptions"
            :selected="queryList('eventType')"
            @change="applyFilters({ eventType: $event })"
          />
          <MultiSelectFilter
            :all-label="t('venues.allListings')"
            :class="SELECT_CLASS"
            :clear-label="t('venues.clearListings')"
            :count-label="(n) => t('venues.listingsSelected', { n })"
            :label="t('venues.byListing')"
            :options="listingOptions"
            :selected="queryList('listing')"
            @change="applyFilters({ listing: $event })"
          />
        </div>
      </template>
      <template #actions>
        <div :aria-label="t('venues.view.label')" class="flex gap-2" role="group">
          <ToggleButton :pressed="!showMap" size="sm" @click="setView('list')">
            {{ t('venues.view.list') }}
          </ToggleButton>
          <ToggleButton :pressed="showMap" size="sm" @click="setView('map')">
            {{ t('venues.view.map') }}
          </ToggleButton>
        </div>
      </template>
    </ListFilterBar>

    <template v-if="showMap">
      <p v-if="mapLoading" class="text-body text-muted-foreground">
        {{ mapRetrying ? t('errors.retrying') : t('common.states.loadingVenues') }}
      </p>
      <ErrorLine v-else-if="mapError">{{ mapError }}</ErrorLine>
      <div v-else-if="!pins.length" class="space-y-3">
        <VenueFeaturesEmpty
          v-if="features.length > 1"
          :features="features"
          @remove="removeFeature"
        />
        <p v-else class="text-body text-muted-foreground">{{ emptyText }}</p>
        <ClearAllFilters empty-state />
      </div>
      <p v-else class="text-body text-muted-foreground">
        {{ t('venues.resultCount', { count: pins.length }) }}
        <template v-if="unpinnedCount">
          ·
          <button :class="TEXT_LINK_CLASS" type="button" @click="setView('list')">
            {{ t('venues.unpinned', { count: unpinnedCount }) }}
          </button>
        </template>
      </p>

      <section :aria-label="t('map.near.label')" class="space-y-3">
        <div class="flex flex-wrap items-center gap-2 text-body">
          <Button
            :disabled="locateState === 'locating'"
            size="sm"
            type="button"
            variant="outline"
            @click="locate"
          >
            <LocateFixed aria-hidden="true" />
            {{ t('map.near.useLocation') }}
          </Button>
          <NearOriginControls
            v-if="origin"
            :origin="origin"
            :radius-km="radiusKm"
            @clear="clearOrigin"
            @select="selectRadius"
          />
        </div>
        <LocateStatus :state="locateState" messages="venues.near" />
        <p v-if="coarse" class="text-body text-muted-foreground">
          {{ t('map.near.coarse', { accuracy: coarse }) }}
        </p>
      </section>

      <div v-if="mapUnavailable" class="space-y-3">
        <p class="text-body text-muted-foreground">{{ t('map.unavailable') }}</p>
        <Button variant="outline" @click="setView('list')">{{ t('map.showList') }}</Button>
      </div>
      <VenueMap
        v-else
        ref="venueMap"
        v-model:selected="selected"
        :origin="origin"
        :pins="pins"
        :radius-km="origin ? radiusKm : null"
        @unavailable="mapUnavailable = true"
      >
        <!-- Over the map, as on the events map: the filters and "near me" above push the map's
             lower edge to the fold, so a panel under it changed nothing in view (#2391). -->
        <MapPanel
          v-if="selectedVenue"
          :subtitle="selectedLocation"
          :title="selectedVenue.name"
          :to="localePath(`/venues/${selectedVenue.slug}`)"
          @close="closePanel"
        >
          <p v-if="selectedVenue.imported === false" class="text-body text-muted-foreground">
            {{ t('venues.notImported') }}
          </p>
          <RouterLink
            v-else
            :to="{ path: localePath('/map'), query: { venue: selectedVenue.slug } }"
            :class="['inline-block text-body', TEXT_LINK_CLASS]"
          >
            {{ t('venues.whatsOn') }}
          </RouterLink>
        </MapPanel>
      </VenueMap>

      <p
        v-if="!selectedVenue && pins.length && !mapUnavailable && !near"
        class="text-body text-muted-foreground"
      >
        {{ t('venues.pickPin') }}
      </p>

      <section v-if="near && !mapLoading && !mapError" aria-live="polite" class="space-y-2">
        <h2 :class="SECTION_TITLE_CLASS">
          {{ t('map.near.heading', { radius: distance(radiusKm) }) }}
        </h2>
        <p class="text-body text-muted-foreground">
          {{
            near.length
              ? t('venues.near.resultCount', { count: near.length })
              : t('venues.near.empty')
          }}
        </p>
        <div v-if="near.length" :class="CARD_LIST_CLASS">
          <VenueRow
            v-for="item in near"
            :key="item.venue.slug"
            :distance="distance(item.distanceKm)"
            :venue="item.venue"
            as="h3"
          />
        </div>
      </section>
    </template>

    <p v-else-if="loading" class="text-body text-muted-foreground">
      {{ retrying ? t('errors.retrying') : t('common.states.loadingVenues') }}
    </p>
    <ErrorLine v-else-if="error">{{ error }}</ErrorLine>
    <!-- An empty result offers a control, not only a sentence (#1266). -->
    <div v-else-if="!page?.content?.length" class="space-y-3">
      <VenueFeaturesEmpty v-if="features.length > 1" :features="features" @remove="removeFeature" />
      <p v-else class="text-body text-muted-foreground">{{ emptyText }}</p>
      <ClearAllFilters empty-state />
    </div>
    <template v-else>
      <div :class="RESULTS_BAR_CLASS">
        <p class="text-body text-muted-foreground">
          {{ t('venues.resultCount', { count: page.totalElements }) }}
        </p>
        <SortControl
          :model-value="sort"
          :options="sortOptions"
          @update:model-value="applyFilters({ sort: $event })"
        />
      </div>
      <!-- Second level of the outline: nothing sits between the page `h1` and this grid. -->
      <div v-if="compact" :class="CARD_LIST_UNDER_BAR_CLASS">
        <VenueRow v-for="venue in page.content" :key="venue.slug" :venue="venue" as="h2" />
      </div>
      <div v-else :class="CARD_GRID_CLASS">
        <VenueCard v-for="venue in page.content" :key="venue.slug" :venue="venue" as="h2" />
      </div>

      <PaginationControls
        :current-page="currentPage"
        :page-link="pageLink"
        :total-pages="totalPages"
      />
    </template>
  </ListPage>
</template>
