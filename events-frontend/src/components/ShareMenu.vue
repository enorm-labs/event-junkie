<script setup lang="ts">
/**
 * One Share menu: the native share sheet where the browser has one, and Copy link (#2564). The
 * event page adds its calendar entries through the slot; the other pages use it bare (#5291).
 * The outcome goes to `status`, so the page places the live region where its layout has room.
 */
import { useTemplateRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { Link as LinkIcon, Send, Share2 } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { countFeature } from '@/lib/outbound'
import { canShareNatively, copyLink, shareLink, type ShareOutcome } from '@/lib/share'
import { TEXT_LINK_CLASS } from '@/lib/utils'

const props = defineProps<{
  title?: string | null
  url: string
  /** Below `sm` the button shows its icon alone, so a phone fits the event page's links on one row. */
  compact?: boolean
  /** Draws the trigger as a text link, for a row of links such as the events list's. */
  asLink?: boolean
}>()
const status = defineModel<string>('status', { default: '' })

const { t } = useI18n()
const nativeShare = canShareNatively()
const trigger = useTemplateRef<{ $el: HTMLElement }>('trigger')
// The page hands focus back here when the visitor closes the outcome line (#6875).
defineExpose({ focus: () => trigger.value?.$el.focus() })

function announce(outcome: ShareOutcome): void {
  status.value =
    outcome === 'copied'
      ? t('common.share.copied')
      : outcome === 'failed'
        ? t('common.share.copyFailed', { url: props.url })
        : ''
}

async function share(): Promise<void> {
  countFeature('SHARE')
  announce(await shareLink({ title: props.title ?? undefined, url: props.url }))
}

async function copy(): Promise<void> {
  countFeature('SHARE')
  announce(await copyLink(props.url))
}
</script>

<template>
  <DropdownMenu>
    <DropdownMenuTrigger as-child>
      <button
        v-if="asLink"
        :class="['inline-flex items-center gap-1', TEXT_LINK_CLASS]"
        type="button"
      >
        <Share2 aria-hidden="true" class="size-4" />
        {{ t('common.share.share') }}
      </button>
      <Button v-else ref="trigger" variant="outline">
        <Share2 aria-hidden="true" />
        <span :class="{ 'max-sm:sr-only': compact }">{{ t('common.share.share') }}</span>
      </Button>
    </DropdownMenuTrigger>
    <DropdownMenuContent align="start">
      <DropdownMenuItem v-if="nativeShare" @select="share">
        <Send aria-hidden="true" />
        {{ t('common.share.nativeShare') }}
      </DropdownMenuItem>
      <DropdownMenuItem @select="copy">
        <LinkIcon aria-hidden="true" />
        {{ t('common.share.copyLink') }}
      </DropdownMenuItem>
      <slot />
    </DropdownMenuContent>
  </DropdownMenu>
</template>
