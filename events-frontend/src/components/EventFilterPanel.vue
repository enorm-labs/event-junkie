<script lang="ts" setup>
/**
 * The filters behind "More filters": what kind of night, then where, then how much. The bar shows
 * them inline from `sm` up and in a bottom sheet below it (#2890), never both.
 */
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import BaseInput from '@/components/BaseInput.vue'
import AccessFilter, { type WheelchairChoice } from '@/components/AccessFilter.vue'
import MultiSelectFilter from '@/components/MultiSelectFilter.vue'
import ToggleButton from '@/components/ToggleButton.vue'
import { useEventFilters } from '@/composables/useEventFilters'
import type { FilterOption } from '@/components/MultiSelectFilter.vue'
import { SIZE_CLASSES, sizeClassKey } from '@/lib/sizeClasses'
import { activeFamilies as familiesShown, useFilterLists } from '@/composables/useFilterLists'
import { useFilterOptions } from '@/composables/useFilterOptions'
import { languageFilterApplies } from '@/lib/spokenLanguages'

const route = useRoute()
const { t } = useI18n()
const { queryString, queryList, applyFilters } = useEventFilters()
const { genres, venues } = useFilterLists()

/**
 * A native select is as wide as its longest option, and the venue list arrives after the first
 * paint. On a phone the grown select would wrap its row and drop the page (#1830). Two equal
 * columns there make every width the viewport's; from `sm` up the rows have the room.
 */
const SELECT_ROW_CLASS = 'grid w-full grid-cols-2 gap-3 sm:flex sm:w-auto sm:flex-wrap'
const SELECT_CLASS = 'w-full min-w-0 truncate sm:w-auto'

const {
  eventTypeOptions: typeOptions,
  familyOptions,
  districtOptions,
  venueTypeOptions,
  timeOfDayOptions,
  languageOptions,
  featureOptions,
  accessOptions,
} = useFilterOptions()

/** The room sizes (#7789); the labels state the figures. */
const sizeClassOptions = computed<FilterOption[]>(() =>
  SIZE_CLASSES.map((size) => ({ value: size, label: t(sizeClassKey(size)) })),
)

/** `full` or `partial`; any other value in the URL shows as no choice (#7490). */
const wheelchair = computed<WheelchairChoice | undefined>(() => {
  const value = queryString('wheelchair')
  return value === 'full' || value === 'partial' ? value : undefined
})

/**
 * The language filter, offered only when the type filter selects only comedy, readings, quizzes or
 * shows: the listings of other types never say (#2524). A type change that leaves those drops the
 * language, so no hidden filter narrows the list.
 */
const languageShown = computed(() => languageFilterApplies(queryList('eventType')))

function applyEventTypes(types: string[]) {
  applyFilters({
    eventType: types,
    language: languageFilterApplies(types) ? queryList('language') : [],
  })
}

const venueOptions = computed(() =>
  (venues.data.value ?? []).flatMap((v) =>
    v.slug ? [{ value: v.slug, label: v.name ?? v.slug }] : [],
  ),
)

const activeFamilies = computed(() =>
  familiesShown(queryList('family'), queryList('genre'), genres.data.value ?? []),
)

/**
 * The styles inside the chosen family, the second level of the genre filter (#363). Offered only
 * for exactly one family: a style across several has no clear reading (#1996). A tag without a
 * family is offered nowhere.
 */
const soleFamily = computed(() =>
  activeFamilies.value.length === 1 ? activeFamilies.value[0] : undefined,
)
const styleOptions = computed(() =>
  (genres.data.value ?? []).flatMap((tag) =>
    tag.family === soleFamily.value && tag.slug
      ? [{ value: tag.slug, label: tag.name ?? tag.slug }]
      : [],
  ),
)

/** Any family change invalidates every style, the one filter that depends on another. */
function applyFamilies(families: string[]) {
  applyFilters({ family: families, genre: [] })
}

// The price drafts are seeded from the URL and re-synced whenever it changes elsewhere.
const minPrice = ref(queryString('minPrice'))
const maxPrice = ref(queryString('maxPrice'))
watch(
  () => [route.query.minPrice, route.query.maxPrice],
  () => {
    minPrice.value = queryString('minPrice')
    maxPrice.value = queryString('maxPrice')
  },
)

function applyPrice() {
  if (minPrice.value !== queryString('minPrice') || maxPrice.value !== queryString('maxPrice')) {
    applyFilters({ minPrice: minPrice.value, maxPrice: maxPrice.value })
  }
}

/**
 * One-tap caps on the presale price. Of the priced events, about 7% cost €10 or less, 40% €20 and
 * 75% €30, so each step halves what is left. A cap and Free only exclude each other: free events
 * carry no price, so together they leave almost nothing.
 */
const PRICE_CAPS = [10, 20, 30] as const

/** Any bound drops the events that print no price, about half the list, so the panel says so. */
const priceBounded = computed(() => Boolean(queryString('minPrice') || queryString('maxPrice')))

function capActive(cap: number): boolean {
  return queryString('maxPrice') === String(cap) && !queryString('minPrice')
}

function toggleCap(cap: number) {
  applyFilters({ minPrice: '', maxPrice: capActive(cap) ? '' : String(cap), free: '' })
}

function toggleFlag(key: 'free' | 'excludeSoldOut') {
  const on = queryString(key) !== 'true'
  applyFilters({
    [key]: on ? 'true' : '',
    ...(key === 'free' && on ? { minPrice: '', maxPrice: '' } : {}),
  })
}
</script>

<template>
  <!--
    A funnel, one line each. Sharing lines, a select that grew when its options arrived re-wrapped
    the rows under it and moved the grid 44 px (#1830, #2347); on its own line it can only grow sideways.
  -->
  <div class="flex w-full flex-col items-start gap-3">
    <div :class="SELECT_ROW_CLASS">
      <MultiSelectFilter
        :all-label="t('events.filters.allTimes')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearTimes')"
        :count-label="(n) => t('events.filters.timesSelected', { n })"
        :hint="t('events.filters.timeHint')"
        :label="t('events.filters.byTime')"
        :options="timeOfDayOptions"
        :selected="queryList('timeOfDay')"
        @change="applyFilters({ timeOfDay: $event })"
      />

      <MultiSelectFilter
        :all-label="t('events.filters.allTypes')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearTypes')"
        :count-label="(n) => t('events.filters.typesSelected', { n })"
        :label="t('events.filters.byType')"
        :options="typeOptions"
        :selected="queryList('eventType')"
        @change="applyEventTypes"
      />

      <!-- What kind of night, as the event's own text says (#2631): every chosen feature must hold. -->
      <MultiSelectFilter
        :all-label="t('events.filters.allFeatures')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearFeatures')"
        :count-label="(n) => t('events.filters.featuresSelected', { n })"
        :hint="t('events.filters.featureHint')"
        :label="t('events.filters.byFeature')"
        :options="featureOptions"
        :selected="queryList('feature')"
        @change="applyFilters({ feature: $event })"
      />

      <MultiSelectFilter
        v-if="languageShown"
        :all-label="t('events.filters.allLanguages')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearLanguages')"
        :count-label="(n) => t('events.filters.languagesSelected', { n })"
        :hint="t('events.filters.languageHint')"
        :label="t('events.filters.byLanguage')"
        :options="languageOptions"
        :selected="queryList('language')"
        @change="applyFilters({ language: $event })"
      />

      <!--
        Genre is two levels: any of thirteen families, then the styles when exactly one is chosen.
        The family list is the constant, so a family link never lands on an empty list; style
        options carry the tag slug, so older `genre=` links keep working.
      -->
      <MultiSelectFilter
        :all-label="t('events.filters.allGenres')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearFamilies')"
        :count-label="(n) => t('events.filters.familiesSelected', { n })"
        :label="t('events.filters.byGenre')"
        :options="familyOptions"
        :selected="activeFamilies"
        @change="applyFamilies"
      />

      <!--
        Shown once the URL names one family, not once its styles load, so it cannot appear late.
        Several styles combine with "or" inside that family (#3980).
      -->
      <MultiSelectFilter
        v-if="soleFamily"
        :all-label="t('events.filters.allSubgenres')"
        :class="`${SELECT_CLASS} col-span-2`"
        :clear-label="t('events.filters.clearSubgenres')"
        :count-label="(n) => t('events.filters.subgenresSelected', { n })"
        :label="t('events.filters.bySubgenre')"
        :options="styleOptions"
        :selected="queryList('genre')"
        @change="applyFilters({ genre: $event })"
      />
    </div>

    <div :class="SELECT_ROW_CLASS">
      <!-- Well over a hundred venues (#2246), so this one list has a search field (#3979). -->
      <MultiSelectFilter
        :all-label="t('events.filters.allVenues')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearVenues')"
        :count-label="(n) => t('events.filters.venuesSelected', { n })"
        :label="t('events.filters.byVenue')"
        :no-match-label="t('events.filters.noVenueMatch')"
        :options="venueOptions"
        :search-label="t('events.filters.searchVenues')"
        :selected="queryList('venue')"
        searchable
        @change="applyFilters({ venue: $event })"
      />

      <MultiSelectFilter
        :all-label="t('events.filters.allDistricts')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearDistricts')"
        :count-label="(n) => t('events.filters.districtsSelected', { n })"
        :label="t('events.filters.byDistrict')"
        :options="districtOptions"
        :selected="queryList('district')"
        @change="applyFilters({ district: $event })"
      />

      <MultiSelectFilter
        :all-label="t('events.filters.allVenueTypes')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearVenueTypes')"
        :count-label="(n) => t('events.filters.venueTypesSelected', { n })"
        :label="t('events.filters.byVenueType')"
        :options="venueTypeOptions"
        :selected="queryList('venueType')"
        @change="applyFilters({ venueType: $event })"
      />

      <MultiSelectFilter
        :all-label="t('events.filters.allSizes')"
        :class="SELECT_CLASS"
        :clear-label="t('events.filters.clearSizes')"
        :count-label="(n) => t('events.filters.sizesSelected', { n })"
        :label="t('events.filters.bySize')"
        :options="sizeClassOptions"
        :selected="queryList('sizeClass')"
        @change="applyFilters({ sizeClass: $event })"
      />

      <!-- The venue's access, as its own page states it (#7490). No counts: the events list has no counts endpoint. -->
      <AccessFilter
        :class="SELECT_CLASS"
        :options="accessOptions"
        :selected="queryList('access')"
        :wheelchair="wheelchair"
        @change="applyFilters({ wheelchair: $event.wheelchair, access: $event.tags })"
      />
    </div>

    <!--
      The price range applies when a bound is left or on Enter, so it needs no button. The caps
      and "Free only" are points on the price axis, so they stay beside the range; they and the
      sold-out flag are toggles in the presets' style rather than checkboxes, as On now is. The caps
      wrap as one group, so a phone never strands the last one on a line of its own.
    -->
    <div class="flex flex-wrap items-center gap-2">
      <BaseInput
        v-model="minPrice"
        :aria-label="t('events.filters.minPrice')"
        :placeholder="t('events.filters.minPricePlaceholder')"
        class="w-20"
        inputmode="decimal"
        min="0"
        step="0.01"
        type="number"
        @change="applyPrice"
        @keydown.enter="applyPrice"
      />
      <span class="text-body text-muted-foreground">–</span>
      <BaseInput
        v-model="maxPrice"
        :aria-label="t('events.filters.maxPrice')"
        :placeholder="t('events.filters.maxPricePlaceholder')"
        class="w-20"
        inputmode="decimal"
        min="0"
        step="0.01"
        type="number"
        @change="applyPrice"
        @keydown.enter="applyPrice"
      />
      <div class="flex gap-2">
        <ToggleButton
          v-for="cap in PRICE_CAPS"
          :key="cap"
          :pressed="capActive(cap)"
          size="sm"
          @click="toggleCap(cap)"
        >
          {{ t('events.filters.upToPrice', { n: cap }) }}
        </ToggleButton>
      </div>
      <ToggleButton :pressed="queryString('free') === 'true'" size="sm" @click="toggleFlag('free')">
        {{ t('events.filters.freeOnly') }}
      </ToggleButton>
      <ToggleButton
        :pressed="queryString('excludeSoldOut') === 'true'"
        size="sm"
        @click="toggleFlag('excludeSoldOut')"
      >
        {{ t('events.filters.hideSoldOut') }}
      </ToggleButton>
    </div>
    <p v-if="priceBounded" class="text-meta text-muted-foreground">
      {{ t('events.filters.priceHint') }}
    </p>
  </div>
</template>
