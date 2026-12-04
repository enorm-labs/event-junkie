<script setup lang="ts">
// A description with the venue's headings and emphasis (#5857). Every piece is a text node: no
// v-html, so nothing the venue wrote can become markup. A heading is the text's size and only
// bold, so it never outranks the page's own headings (design.instructions.md §3).
import { computed } from 'vue'
import { parseDescription } from '@/lib/formattedDescription'

const props = defineProps<{ text: string }>()

const blocks = computed(() => parseDescription(props.text))
</script>

<template>
  <div class="space-y-6 text-prose wrap-anywhere text-foreground/90">
    <div v-for="(block, b) in blocks" :key="b">
      <h2 v-if="block.heading" class="text-prose font-semibold text-foreground">
        <template v-for="(span, s) in block.heading" :key="s">
          <em v-if="span.italic">{{ span.text }}</em>
          <template v-else>{{ span.text }}</template>
        </template>
      </h2>
      <p v-if="block.lines.length">
        <template v-for="(line, l) in block.lines" :key="l">
          <br v-if="l > 0" />
          <template v-for="(span, s) in line" :key="s">
            <strong v-if="span.bold && span.italic" class="font-semibold"
              ><em>{{ span.text }}</em></strong
            >
            <strong v-else-if="span.bold" class="font-semibold">{{ span.text }}</strong>
            <em v-else-if="span.italic">{{ span.text }}</em>
            <template v-else>{{ span.text }}</template>
          </template>
        </template>
      </p>
    </div>
  </div>
</template>
