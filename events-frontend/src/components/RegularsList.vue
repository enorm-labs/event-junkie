<script lang="ts" setup>
/**
 * The acts a promoter keeps booking, or the promoters an act keeps playing for (#7373), most
 * frequent first. Names only: a count per row read as a date ("in 7 months"). Renders nothing for
 * an empty list: an extra, like "More like this".
 */
import PageSection from '@/components/PageSection.vue'
import { useLocalePath } from '@/composables/useLocalePath'
import type { Regular } from '@/api/types'
import { TEXT_LINK_CLASS } from '@/lib/utils'

defineProps<{ title: string; regulars: Regular[]; basePath: '/artists' | '/promoters' }>()

const localePath = useLocalePath()
</script>

<template>
  <PageSection v-if="regulars.length" :title="title" data-testid="regulars">
    <ul class="space-y-1 text-body">
      <li v-for="regular in regulars" :key="regular.slug">
        <RouterLink :class="TEXT_LINK_CLASS" :to="localePath(`${basePath}/${regular.slug}`)">{{
          regular.name
        }}</RouterLink>
      </li>
    </ul>
  </PageSection>
</template>
