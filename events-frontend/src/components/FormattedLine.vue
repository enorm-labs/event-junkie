<script setup lang="ts">
// One line of a description, its bold and italic as elements and every piece a text node.
import type { Line } from '@/lib/formattedDescription'

defineProps<{ line: Line }>()
</script>

<template>
  <template v-for="(span, s) in line" :key="s">
    <strong v-if="span.bold && span.italic" class="font-semibold"><em>{{ span.text }}</em></strong>
    <strong v-else-if="span.bold" class="font-semibold">{{ span.text }}</strong>
    <em v-else-if="span.italic">{{ span.text }}</em>
    <template v-else>{{ span.text }}</template>
  </template>
</template>
