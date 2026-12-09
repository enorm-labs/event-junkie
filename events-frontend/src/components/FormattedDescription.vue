<script setup lang="ts">
// A description with the venue's headings, emphasis (#5857) and lists (#6185). Every piece is a text node: no
// v-html, so nothing the venue wrote can become markup. A heading is the text's size and only
// bold, so it never outranks the page's own headings (design.instructions.md §3).
import { computed } from 'vue'
import FormattedLine from '@/components/FormattedLine.vue'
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
          <FormattedLine :line="line" />
        </template>
      </p>
      <ul
        v-if="block.items"
        class="list-disc space-y-1 ps-5"
        :class="{ 'mt-2': block.lines.length }"
      >
        <li v-for="(item, i) in block.items" :key="i"><FormattedLine :line="item" /></li>
      </ul>
    </div>
  </div>
</template>
