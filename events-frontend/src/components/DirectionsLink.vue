<script lang="ts" setup>
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ArrowUpRight } from '@lucide/vue'
import type { Place } from '@/lib/mapPins'
import { clientMapsPlatform, directionsUrl, type MapsPlatform } from '@/lib/directions'
import { venuePosition } from '@/lib/mapPins'
import { TEXT_LINK_CLASS } from '@/lib/utils'

const props = defineProps<{ venue: Place | null | undefined }>()

const { t } = useI18n()

// The web link renders first and stays for a visitor without JavaScript; the platform's own link
// replaces it once mounted (#2767).
const platform = ref<MapsPlatform>('web')
onMounted(() => {
  platform.value = clientMapsPlatform()
})

const href = computed(() => {
  const position = venuePosition(props.venue ?? undefined)
  return position ? directionsUrl(position, props.venue?.name, platform.value) : null
})
// A `geo:` link hands over to an app; in a new tab it would leave an empty tab behind.
const newTab = computed(() => href.value?.startsWith('https:') ?? false)
</script>

<template>
  <!-- It leaves the site for a maps app or site: the arrow says so to the eye, the hidden text to a screen reader. -->
  <a
    v-if="href"
    :href="href"
    :rel="newTab ? 'noopener noreferrer' : undefined"
    :target="newTab ? '_blank' : undefined"
    :class="[TEXT_LINK_CLASS, 'inline-flex items-center gap-0.5']"
    data-testid="venue-directions-link"
    >{{ t('detail.venue.directions')
    }}<ArrowUpRight aria-hidden="true" class="size-3.5 shrink-0" /><span class="sr-only">{{
      ` ${t('detail.venue.directionsLeaves')}`
    }}</span></a
  >
</template>
