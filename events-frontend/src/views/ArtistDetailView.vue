<script lang="ts" setup>
import { computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BaseDetailView from '@/components/BaseDetailView.vue'
import DetailLinks, { type DetailLink } from '@/components/DetailLinks.vue'
import { serviceIcons } from '@/lib/serviceIcons'
import CreditLine from '@/components/CreditLine.vue'
import RegularsList from '@/components/RegularsList.vue'
import { useArtist } from '@/composables/useArtist'
import { useDetailPage } from '@/composables/useDetailPage'
import { useRegulars } from '@/composables/useRegulars'
import { owesDiscogsCredit, textCredit } from '@/lib/imageCredit'
import { artistPageMeta } from '@/lib/pageMeta'
import { UNDERLINED_LINK_CLASS } from '@/lib/utils'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const { entity: artist, description, detail } = useDetailPage('artist', useArtist, artistPageMeta)

// A merged or renamed artist's old slug answers with the artist under its own slug (#4447). A
// replace, so Back skips the old URL, and the canonical and a share name one page.
const route = useRoute()
const router = useRouter()
watch(artist, (found) => {
  if (route.name === 'artist' && found?.slug && found.slug !== route.params.slug) {
    void router.replace({
      name: 'artist',
      params: { ...route.params, slug: found.slug },
      query: route.query,
      hash: route.hash,
    })
  }
})

// Derived from shared nights (#7373), once the page knows its canonical slug. A failure or an
// empty answer leaves no trace.
const { data: regularsData, run: loadRegulars } = useRegulars(
  'artist',
  () => artist.value?.slug ?? '',
)
const regulars = computed(() => (Array.isArray(regularsData.value) ? regularsData.value : []))
watch(
  () => artist.value?.slug,
  (slug) => {
    if (slug) void loadRegulars()
  },
  { immediate: true },
)

// Listening first, since that is what most visitors came for; then the act's own channels and the
// reference sites. The brand labels stay as they are; only "Website" is
// a word. The MusicBrainz link is the correction path ADR-031 chose: a wrong match is fixed there.
const listenLinks = computed(() =>
  present([
    { label: 'Bandcamp', icon: serviceIcons.bandcamp, url: artist.value?.bandcampUrl },
    { label: 'SoundCloud', icon: serviceIcons.soundcloud, url: artist.value?.soundcloudUrl },
    { label: 'Spotify', icon: serviceIcons.spotify, url: artist.value?.spotifyUrl },
    { label: 'YouTube', icon: serviceIcons.youtube, url: artist.value?.youtubeUrl },
  ]),
)

const moreLinks = computed(() =>
  present([
    {
      label: t('common.actions.website'),
      icon: serviceIcons.website,
      url: artist.value?.websiteUrl,
    },
    { label: 'Instagram', icon: serviceIcons.instagram, url: artist.value?.instagramUrl },
    { label: 'Facebook', icon: serviceIcons.facebook, url: artist.value?.facebookUrl },
    { label: 'Discogs', icon: serviceIcons.discogs, url: artist.value?.discogsUrl },
    {
      label: 'Resident Advisor',
      icon: serviceIcons.residentAdvisor,
      url: artist.value?.residentAdvisorUrl,
    },
    { label: 'MusicBrainz', icon: serviceIcons.musicbrainz, url: artist.value?.musicbrainzUrl },
  ]),
)

/**
 * Up to four links share one line: split, three links on a phone read as two broken lines (#6874).
 * Above that, listening has a line of its own, so "Website" never wraps beside "YouTube".
 */
const ONE_LINE_MAX = 4
const linkLines = computed(() => {
  const all = [...listenLinks.value, ...moreLinks.value]
  if (all.length <= ONE_LINE_MAX) return all.length ? [all] : []
  return [listenLinks.value, moreLinks.value].filter((line) => line.length)
})

function present(links: Array<Omit<DetailLink, 'url'> & { url?: string | null }>): DetailLink[] {
  return links.filter((link): link is DetailLink => Boolean(link.url))
}

// Discogs' terms prescribe the wording, so the line stays English on the German page too.
const discogsCredit = computed(() => owesDiscogsCredit(artist.value))

const descriptionCredit = computed(() =>
  description.value ? textCredit(artist.value, description.value.side) : null,
)
</script>

<template>
  <BaseDetailView v-bind="detail">
    <template #description-credit>
      <CreditLine
        v-if="descriptionCredit"
        :credit="descriptionCredit"
        kind="text"
        :machine="description?.machine"
      />
    </template>

    <!-- 24 px under the description, not 32: the links belong to it. The venue page's shape. -->
    <div v-if="linkLines.length || discogsCredit" class="-mt-2 space-y-2">
      <DetailLinks v-for="(line, index) in linkLines" :key="index" :links="line" />
      <p v-if="discogsCredit" class="text-meta text-muted-foreground">
        <a
          :class="UNDERLINED_LINK_CLASS"
          href="https://www.discogs.com"
          lang="en"
          rel="noopener"
          target="_blank"
          >Data provided by Discogs.</a
        >
      </p>
    </div>

    <template #related>
      <RegularsList
        :title="t('detail.regulars.ofArtist')"
        :regulars="regulars"
        base-path="/promoters"
      />
    </template>
  </BaseDetailView>
</template>
