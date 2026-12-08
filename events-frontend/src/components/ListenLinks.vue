<script lang="ts" setup>
// Plain outbound links, never an embed: a player would send the visitor's IP to the
// service before any click (AGENTS.md § Privacy, #2723).
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { ArtistSummary } from '@/api/types'
import { countFeature } from '@/lib/outbound'

// `label` names the act before its links, where one row lists the links of several acts (#5745).
const props = defineProps<{
  artist: ArtistSummary | undefined
  role?: string | null
  label?: string
}>()
const { t } = useI18n()

const MAX_LINKS = 2

// A DJ's sets are on SoundCloud. YouTube precedes Spotify because it plays without an account (#5486).
const links = computed(() => {
  const soundcloud = { service: 'SoundCloud', url: props.artist?.soundcloudUrl }
  const others = [
    { service: 'Bandcamp', url: props.artist?.bandcampUrl },
    { service: 'YouTube', url: props.artist?.youtubeUrl },
    { service: 'Spotify', url: props.artist?.spotifyUrl },
  ]
  const ordered = props.role === 'DJ' ? [soundcloud, ...others] : [...others, soundcloud]
  return ordered
    .filter((link): link is { service: string; url: string } => Boolean(link.url))
    .slice(0, MAX_LINKS)
})
</script>

<template>
  <span v-if="links.length" class="mt-1 flex flex-wrap gap-x-3 gap-y-1 text-meta font-normal">
    <span v-if="label" class="text-muted-foreground">{{ label }}</span>
    <a
      v-for="link in links"
      :key="link.service"
      :aria-label="t('events.detail.listenOn', { act: artist?.name, service: link.service })"
      :href="link.url"
      class="text-muted-foreground underline underline-offset-2 hover:text-primary"
      rel="noopener noreferrer"
      target="_blank"
      @click="countFeature('LISTEN_LINK')"
      @auxclick="countFeature('LISTEN_LINK')"
    >
      {{ link.service }}
    </a>
  </span>
</template>
