<script lang="ts" setup>
/**
 * The checkbox that picks a set of the running order (#7965). Its tick is neutral, because violet marks the set that plays
 * now, and it sits above the label that covers the row. The scroll margins keep a focused one clear of the header and the bar.
 */
import { CHECKBOX_CLASS, cn } from '@/lib/utils'

defineProps<{ id: string; value: string }>()
/** The keys of every picked set. */
const picks = defineModel<ReadonlySet<string>>({ required: true })
</script>

<template>
  <input
    :id="id"
    v-model="picks"
    :class="cn(CHECKBOX_CLASS, 'relative z-1 scroll-mt-20 scroll-mb-40 accent-foreground')"
    :value="value"
    type="checkbox"
  />
</template>
