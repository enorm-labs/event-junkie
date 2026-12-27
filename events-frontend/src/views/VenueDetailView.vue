<script lang="ts" setup>
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import BaseBadge from '@/components/BaseBadge.vue'
import BaseDetailView from '@/components/BaseDetailView.vue'
import DetailLinks, { type DetailLink } from '@/components/DetailLinks.vue'
import { serviceIcons } from '@/lib/serviceIcons'
import { useFormat } from '@/composables/useFormat'
import { useLocalePath } from '@/composables/useLocalePath'
import { useDetailPage } from '@/composables/useDetailPage'
import { venuePageMeta } from '@/lib/pageMeta'
import { useVenue } from '@/composables/useVenue'
import { useRegulars } from '@/composables/useRegulars'
import { useI18n } from 'vue-i18n'
import { useStructuredData } from '@/composables/useStructuredData'
import { venuePageJsonLd } from '@/lib/structuredData'
import { inCharacterOrder, VENUE_ACCESS } from '@/lib/venueCharacters'
import { venueLocationLine } from '@/lib/format'
import { venuePosition } from '@/lib/mapPins'
import { programmeLink } from '@/lib/programmeLink'
import { venueClosure } from '@/lib/venueClosure'
import PageSection from '@/components/PageSection.vue'
import RegularsList from '@/components/RegularsList.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import VenueGettingThere from '@/components/VenueGettingThere.vue'
import OutboundMark from '@/components/OutboundMark.vue'
import { withReferral } from '@/lib/referral'
import type { Locale } from '@/i18n/locales'
import { TEXT_LINK_CLASS, UNDERLINED_LINK_CLASS } from '@/lib/utils'

const { t, locale } = useI18n()

const { entity: venue, detail } = useDetailPage('venue', useVenue, venuePageMeta)
const regulars = useRegulars('venue', () => venue.value?.slug)

const addressLine = computed(() => venueLocationLine(venue.value))

const located = computed(() => venuePosition(venue.value ?? undefined) !== null)

// A MusicVenue carries the address and coordinates the page already displays. No rich result rides
// on it the way it does for events, but it is accurate and it is what ties an event's `location`
// to a real place. See lib/structuredData.ts.
useStructuredData(() => (venue.value ? venuePageJsonLd(venue.value, locale.value as Locale) : []))

// The website carries the referral tag for the venue's analytics; the Instagram and Facebook links
// stay plain, as on the artist page: they are Meta's analytics, not the venue's (#2839). The brand
// labels stay as they are in both locales; only "Website" is a word.
const links = computed(() =>
  [
    {
      label: t('common.actions.website'),
      icon: serviceIcons.website,
      url: venue.value?.websiteUrl ? withReferral(venue.value.websiteUrl) : null,
    },
    { label: 'Instagram', icon: serviceIcons.instagram, url: venue.value?.instagramUrl },
    { label: 'Facebook', icon: serviceIcons.facebook, url: venue.value?.facebookUrl },
  ].filter((link): link is DetailLink & typeof link => Boolean(link.url)),
)

/** The link to the programme of a venue we do not import, labelled by where it points (#2766). */
const programmeSite = computed(() => {
  const href = venue.value?.programmeUrl
  if (!href) return null
  const target = programmeLink(href)
  const label =
    target.kind === 'resident-advisor'
      ? t('detail.venue.programmeResidentAdvisor')
      : target.kind === 'platform'
        ? t('detail.venue.programmePlatform', { platform: target.platform })
        : t('detail.venue.programmeOwn')
  return { href, label }
})

const {
  formatDate,
  formatEventType,
  formatFamily,
  formatMonthYear,
  formatVenueCharacter,
  formatVenueFacts,
  formatVenueType,
} = useFormat()

/** "Closed for good in October 2026", or "Open until …" while the last day is still ahead (ADR-046). */
const closureLine = computed(() => {
  const closure = venueClosure(venue.value?.closedOn)
  if (!closure) return null
  return {
    closed: closure.state === 'closed',
    text:
      closure.state === 'closed'
        ? t('detail.venue.closed', { month: formatMonthYear(closure.lastDay) })
        : t('detail.venue.closing', { date: formatDate(closure.lastDay) }),
  }
})

/** A venue with no photo asks for one, unless it has closed and a photo would help nobody (#4630). */
const asksForPhoto = computed(() =>
  Boolean(venue.value && !venue.value.imageUrl && !closureLine.value?.closed),
)

// Only the capacity: the types are the table's first row, and the capacity its last.
const capacity = computed(() => formatVenueFacts({ capacity: venue.value?.capacity }))

const FACT_TERM_CLASS = 'w-24 shrink-0 text-muted-foreground'

/** Each type lists every venue of that type, the same shape as the rows under it. */
const types = computed(() =>
  (venue.value?.venueTypes ?? []).map((type) => ({
    label: formatVenueType(type),
    to: { path: localePath('/venues'), query: { type } },
  })),
)

/**
 * What the venue says about itself (#2379). Each tag is a pill that lists every venue with the same
 * tag, which makes it a control rather than a fact (design.instructions.md §1).
 */
const characters = computed(() =>
  inCharacterOrder(venue.value?.characterTags ?? [], (c) => c.tag ?? '')
    .filter((c) => !VENUE_ACCESS.includes(c.tag ?? ''))
    .map((c) => ({
      label: formatVenueCharacter(c.tag ?? ''),
      to: { path: localePath('/venues'), query: { character: c.tag ?? '' } },
    })),
)

/**
 * The access tags as a row of their own (#7094). A wheelchair level opens the list filtered by that level; "not
 * accessible" is no filter, so it is a plain badge. The row shows even when empty, saying we know nothing yet, so a
 * missing tag never reads as "not accessible".
 */
const access = computed(() =>
  inCharacterOrder(
    (venue.value?.characterTags ?? []).filter((c) => VENUE_ACCESS.includes(c.tag ?? '')),
    (c) => c.tag ?? '',
  ).map((c) => ({ label: formatVenueCharacter(c.tag ?? ''), to: accessLink(c.tag ?? '') })),
)

function accessLink(tag: string) {
  const path = localePath('/venues')
  if (tag === 'not-wheelchair-accessible') return undefined
  if (tag === 'wheelchair-accessible') return { path, query: { wheelchair: 'full' } }
  if (tag === 'partly-wheelchair-accessible') return { path, query: { wheelchair: 'partial' } }
  return { path, query: { character: tag } }
}

/** What the venue plays and hosts, then what it says about itself: one block of filter pills. */
const facets = computed(() => [
  ...(types.value.length ? [{ term: t('detail.venue.type'), items: types.value }] : []),
  ...programme.value,
  ...(characters.value.length
    ? [{ term: t('detail.venue.character'), items: characters.value }]
    : []),
])

/** The venue's pages the tags rest on, once each: several tags usually share one page. */
const characterSources = computed(() => {
  const urls = [...new Set((venue.value?.characterTags ?? []).map((c) => c.sourceUrl ?? ''))]
  return urls.filter(Boolean).map((href) => ({ href, label: sourceLabel(href) }))
})

/** `berghain.berlin/de/awareness` for `https://www.berghain.berlin/de/awareness/`. */
function sourceLabel(href: string): string {
  try {
    const url = new URL(href)
    const path = decodeURIComponent(url.pathname).replace(/\/$/, '')
    return url.hostname.replace(/^www\./, '') + path
  } catch {
    return href
  }
}
const localePath = useLocalePath()

/** What the venue mostly plays and hosts, each a link to its events of that kind. */
const programme = computed(() => {
  const v = venue.value
  if (!v?.slug) return []
  const link = (key: string, value: string) => ({
    path: localePath('/events'),
    query: { venue: v.slug, [key]: value },
  })
  return [
    {
      term: t('detail.venue.plays'),
      derived: true,
      items: (v.programmeFamilies ?? []).map((f) => ({
        label: formatFamily(f),
        to: link('family', f),
      })),
    },
    {
      term: t('detail.venue.hosts'),
      derived: true,
      items: (v.programmeEventTypes ?? []).map((e) => ({
        label: formatEventType(e),
        to: link('eventType', e),
      })),
    },
  ].filter((row) => row.items.length)
})
</script>

<template>
  <BaseDetailView v-bind="detail">
    <template v-if="closureLine?.closed" #upcoming>
      <PageSection data-testid="venue-closed" :title="t('common.upcomingEvents')">
        <p class="text-body text-muted-foreground">{{ t('detail.venue.closedNoEvents') }}</p>
      </PageSection>
    </template>
    <template v-else-if="venue?.imported === false" #upcoming>
      <PageSection data-testid="venue-not-imported" :title="t('common.upcomingEvents')">
        <p class="text-body text-muted-foreground">{{ t('detail.venue.notImported') }}</p>
        <p v-if="programmeSite" class="text-body">
          <a
            :href="programmeSite.href"
            :class="[TEXT_LINK_CLASS, 'inline-flex items-center gap-1']"
            data-testid="venue-programme-link"
            rel="noopener noreferrer"
            target="_blank"
          >
            {{ programmeSite.label }}
            <OutboundMark />
          </a>
        </p>
      </PageSection>
    </template>

    <template #meta>
      <p v-if="closureLine" class="text-body font-medium" data-testid="venue-closure">
        {{ closureLine.text }}
      </p>
      <p v-if="asksForPhoto" class="text-meta text-muted-foreground" data-testid="venue-photo-call">
        {{ t('detail.venue.noPhoto') }}
        <RouterLink :to="{ path: localePath('/about'), hash: '#help' }" :class="TEXT_LINK_CLASS">
          {{ t('detail.venue.noPhotoLink') }}
        </RouterLink>
      </p>
    </template>

    <!-- 24 px under the description, not 32: the links belong to it. -->
    <DetailLinks :links="links" class="-mt-2" />

    <!-- Every pill here opens a filtered list, which makes it a control (design.instructions.md §1). -->
    <section v-if="venue" class="space-y-4 text-body" data-testid="venue-facets">
      <SectionLabel>{{ t('detail.venue.atAGlance') }}</SectionLabel>
      <div class="space-y-3">
        <dl class="space-y-2">
          <div v-for="row in facets" :key="row.term" class="flex items-baseline gap-4">
            <!-- One label width for every row, so the values start on one line; "Mostly plays" is the widest. -->
            <dt :class="FACT_TERM_CLASS">
              {{ row.term }}<span v-if="'derived' in row" aria-hidden="true">*</span>
            </dt>
            <dd class="flex flex-wrap gap-2">
              <RouterLink
                v-for="item in row.items"
                :key="item.label"
                :to="item.to"
                class="rounded-full transition-colors hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
              >
                <BaseBadge variant="outline">{{ item.label }}</BaseBadge>
              </RouterLink>
            </dd>
          </div>
          <div class="flex items-baseline gap-4" data-testid="venue-access">
            <dt :class="FACT_TERM_CLASS">{{ t('detail.venue.access') }}</dt>
            <dd v-if="access.length" class="flex flex-wrap gap-2">
              <template v-for="item in access" :key="item.label">
                <RouterLink
                  v-if="item.to"
                  :to="item.to"
                  class="rounded-full transition-colors hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
                >
                  <BaseBadge variant="outline">{{ item.label }}</BaseBadge>
                </RouterLink>
                <BaseBadge v-else variant="outline">{{ item.label }}</BaseBadge>
              </template>
            </dd>
            <dd v-else class="text-muted-foreground">{{ t('detail.venue.accessNone') }}</dd>
          </div>
          <div v-if="capacity" class="flex items-baseline gap-4">
            <dt :class="FACT_TERM_CLASS">{{ t('detail.venue.capacity') }}</dt>
            <dd>{{ capacity }}</dd>
          </div>
        </dl>
        <p v-if="programme.length" class="text-meta text-muted-foreground">
          <span aria-hidden="true">* </span>{{ t('detail.venue.programmeNote') }}
        </p>
        <div v-if="characterSources.length" class="text-meta text-muted-foreground">
          <p class="break-words">
            {{ t('detail.venue.characterNote') }}:
            <template v-for="(source, i) in characterSources" :key="source.href">
              <template v-if="i">{{ ' · ' }}</template>
              <a
                :href="source.href"
                :class="[UNDERLINED_LINK_CLASS, 'hover:text-foreground']"
                rel="noopener noreferrer"
                target="_blank"
              >
                {{ source.label }}</a
              >
            </template>
          </p>
        </div>
      </div>
    </section>

    <PageSection
      v-if="addressLine || located || venue?.nearbyStops?.length"
      data-testid="venue-getting-there"
      :title="t('detail.venue.gettingThere')"
    >
      <div class="space-y-1">
        <p v-if="addressLine" class="text-body text-muted-foreground" data-testid="venue-address">
          {{ addressLine }}
        </p>
        <VenueGettingThere :place="venue" :stops="venue?.nearbyStops" />
      </div>
    </PageSection>

    <template #related>
      <RegularsList :title="t('detail.regulars.acts')" :regulars="regulars" base-path="/artists" />
    </template>
  </BaseDetailView>
</template>
