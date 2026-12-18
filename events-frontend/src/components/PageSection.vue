<script lang="ts" setup>
/**
 * One section of a page: its label, then its body 16 px below (design.instructions.md §4). A page
 * stacks its sections in `SECTION_STACK_CLASS`, 32 px apart, so neither gap is chosen per page.
 *
 * The `title` slot replaces the label's text, as the search page's count does; the `actions` slot
 * puts a link on the label's line.
 */
import SectionLabel from '@/components/SectionLabel.vue'

withDefaults(defineProps<{ title?: string; as?: 'h2' | 'h3' }>(), {
  title: undefined,
  as: 'h2',
})
</script>

<template>
  <section class="space-y-4">
    <div v-if="$slots.actions" class="flex items-baseline justify-between gap-3">
      <SectionLabel :as="as">
        <slot name="title">{{ title }}</slot>
      </SectionLabel>
      <slot name="actions" />
    </div>
    <SectionLabel v-else :as="as">
      <slot name="title">{{ title }}</slot>
    </SectionLabel>
    <slot />
  </section>
</template>
