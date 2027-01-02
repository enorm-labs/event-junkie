<script setup lang="ts">
/**
 * Share for the events list with its filters. An installed app shows no address bar, so this is
 * the only way to the link there. The outcome shows beside the button, as in the links around it.
 */
import { ref, watch } from 'vue'
import ShareMenu from '@/components/ShareMenu.vue'

const props = defineProps<{ title: string; url: string; asLink?: boolean }>()

const status = ref('')
// "Link copied." is about the filters it was copied with.
watch(
  () => props.url,
  () => {
    status.value = ''
  },
)
</script>

<template>
  <span class="inline-flex flex-wrap items-center">
    <ShareMenu v-model:status="status" :as-link="asLink" :title="title" :url="url" />
    <span
      :class="status && 'ms-2'"
      class="text-body wrap-anywhere text-muted-foreground"
      role="status"
      >{{ status }}</span
    >
  </span>
</template>
