<script setup lang="ts">
// A description with the venue's headings, emphasis (#5857) and lists (#6185). Every piece is a text node: no
// v-html, so nothing the venue wrote can become markup. A heading is the text's size and only
// bold, so it never outranks the page's own headings (design.instructions.md §3).
import { ChevronDown } from '@lucide/vue'
import { computed, nextTick, ref, useId } from 'vue'
import { useI18n } from 'vue-i18n'
import FormattedLine from '@/components/FormattedLine.vue'
import { type Line, parseDescription } from '@/lib/formattedDescription'
import { TEXT_LINK_CLASS } from '@/lib/utils'

// The caller's `lang` marks the text only, never the link in the page's own language.
defineOptions({ inheritAttrs: false })

const props = defineProps<{ text: string; foldable?: boolean }>()

const { t } = useI18n()
const blocks = computed(() => parseDescription(props.text))

// A long venue text pushes the acts and the tickets screens down (#6961). The fold falls between
// blocks, never inside one, once about SHOWN_CHARACTERS are shown, and only when it hides enough
// to be worth a click. The folded blocks stay in the page, `until-found`, for crawlers and find-in-page.
const SHOWN_CHARACTERS = 600
// One-line blocks, such as a verse, show past MAX_SHOWN_BLOCKS until MIN_SHOWN_CHARACTERS. A lineup
// with one act per block stops at MAX_SHORT_BLOCKS.
const MIN_SHOWN_CHARACTERS = 300
const MAX_SHOWN_BLOCKS = 3
const MAX_SHORT_BLOCKS = 10
const MIN_HIDDEN_CHARACTERS = 400
const lengthOf = (lines: Line[]) => lines.flat().reduce((sum, span) => sum + span.text.length, 0)
const blockLengths = computed(() =>
  blocks.value.map((b) => lengthOf([b.heading ?? [], ...b.lines, ...(b.items ?? [])])),
)
/** How many blocks show before the fold, or null when the text stays whole. */
const foldAt = computed(() => {
  if (!props.foldable) return null
  const lengths = blockLengths.value
  let shown = 0
  let at = 0
  const showsNext = () =>
    shown < MIN_SHOWN_CHARACTERS
      ? at < MAX_SHORT_BLOCKS
      : at < MAX_SHOWN_BLOCKS && shown < SHOWN_CHARACTERS
  while (at < lengths.length && showsNext()) shown += lengths[at++]!
  const hidden = lengths.slice(at).reduce((sum, n) => sum + n, 0)
  return hidden >= MIN_HIDDEN_CHARACTERS ? at : null
})
const expanded = ref(false)
const folded = computed(() => !expanded.value && foldAt.value !== null)
/** The blocks before the fold, then those after it when the text folds. */
const groups = computed(() => {
  const at = foldAt.value
  return at === null ? [blocks.value] : [blocks.value.slice(0, at), blocks.value.slice(at)]
})
const restId = useId()
let rest: HTMLElement | null = null
function setRest(el: unknown) {
  rest = el instanceof HTMLElement ? el : null
}

async function expand(focus: boolean) {
  expanded.value = true
  if (!focus) return
  await nextTick()
  rest?.focus()
}
</script>

<template>
  <div>
    <div v-bind="$attrs" class="flex flex-col gap-6 text-prose wrap-anywhere text-foreground/90">
      <!-- One wrapper holds the folded blocks: hidden `until-found` keeps a box, and one gap, in the flex column. -->
      <div
        v-for="(group, g) in groups"
        :id="g ? restId : undefined"
        :key="g"
        :ref="g ? setRest : undefined"
        :hidden="g && folded ? 'until-found' : undefined"
        :tabindex="g ? -1 : undefined"
        :class="g ? 'flex flex-col gap-6 outline-none' : 'contents'"
        @beforematch="expand(false)"
      >
        <div v-for="(block, b) in group" :key="b">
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
    </div>
    <!-- An accent text link, not a boxed button: it continues the venue's text rather than acting on the event. -->
    <button
      v-if="folded"
      data-testid="description-read-more"
      type="button"
      :class="[
        TEXT_LINK_CLASS,
        'inline-flex items-center gap-1 rounded-sm text-prose font-medium focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none',
      ]"
      :aria-controls="restId"
      aria-expanded="false"
      @click="expand(true)"
    >
      {{ t('events.detail.descriptionReadMore') }}
      <ChevronDown aria-hidden="true" class="size-4" />
    </button>
  </div>
</template>
