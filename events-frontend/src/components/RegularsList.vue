<script lang="ts" setup>
/**
 * The acts a promoter or a venue keeps booking, or the promoters or venues an act keeps playing
 * (#7373, #7388), most frequent first. Names only: a count per row read as a date ("in 7
 * months"). Renders nothing for an empty list: an extra, like "More like this".
 */
import PageSection from '@/components/PageSection.vue'
import { useLocalePath } from '@/composables/useLocalePath'
import type { Regular } from '@/api/types'

defineProps<{
  title: string
  regulars: Regular[]
  basePath: '/artists' | '/promoters' | '/venues'
}>()

const localePath = useLocalePath()

/** How many names lead the billing in the larger type. */
const HEADLINERS = 3
</script>

<template>
  <PageSection v-if="regulars.length" :title="title" data-testid="regulars">
    <!-- A flyer's billing: names in one wrapped line, the first ones set large, as a headliner is. -->
    <ul class="flex flex-wrap items-baseline gap-x-2 gap-y-1">
      <li
        v-for="(regular, index) in regulars"
        :key="regular.slug"
        class="inline-flex items-baseline gap-x-2"
      >
        <RouterLink
          :class="[
            'text-primary underline-offset-4 hover:underline',
            index < HEADLINERS ? 'text-lede font-semibold' : 'text-prose',
          ]"
          :to="localePath(`${basePath}/${regular.slug}`)"
          >{{ regular.name }}</RouterLink
        >
        <!-- After the name, not before the next, so a wrapped line never opens on a dot. -->
        <span
          v-if="index < regulars.length - 1"
          aria-hidden="true"
          class="text-prose text-muted-foreground"
          >·</span
        >
      </li>
    </ul>
  </PageSection>
</template>
