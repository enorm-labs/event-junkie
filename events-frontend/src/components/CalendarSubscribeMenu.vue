<script setup lang="ts">
/**
 * The events list's calendar subscription as one menu (#2887): Google Calendar, the system's calendar
 * app, Outlook.com, and the address to copy for any other app. Android opens no `webcal:` link, and
 * its Google Calendar app adds no calendar by address, so there the menu says where to add it (#6771).
 */
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { CalendarPlus, ChevronDown, Link as LinkIcon } from '@lucide/vue'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { calendarSubscription } from '@/lib/calendarSubscription'
import { mapsPlatform } from '@/lib/directions'
import { countFeature } from '@/lib/outbound'
import { copyLink } from '@/lib/share'
import { TEXT_LINK_CLASS } from '@/lib/utils'
import OutboundMark from '@/components/OutboundMark.vue'

const props = defineProps<{
  /** The site-relative calendar path, from `calendarPath`. */
  path: string
  /** The calendar's name, for Outlook.com. */
  name: string
  /** What the subscription holds, as the trigger's tooltip. */
  description: string
}>()

const { t } = useI18n()

const links = computed(() => calendarSubscription(window.location.origin, props.path, props.name))

const status = ref('')

const android = mapsPlatform(globalThis.navigator?.userAgent) === 'android'

async function copy(): Promise<void> {
  countFeature('CALENDAR_SUBSCRIBE')
  status.value =
    (await copyLink(links.value.https)) === 'copied'
      ? t('events.calendar.copied')
      : t('events.calendar.copyFailed', { url: links.value.https })
}
</script>

<template>
  <span class="inline-flex flex-wrap items-center">
    <DropdownMenu>
      <DropdownMenuTrigger as-child>
        <button
          :title="description"
          :class="['inline-flex items-center gap-1', TEXT_LINK_CLASS]"
          data-testid="calendar-subscribe"
          type="button"
        >
          <CalendarPlus aria-hidden="true" class="size-4" />
          <span class="sm:hidden">{{ t('events.calendar.triggerShort') }}</span>
          <span class="hidden sm:inline">{{ t('events.calendar.trigger') }}</span>
          <ChevronDown aria-hidden="true" class="size-4" />
        </button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="start">
        <DropdownMenuItem as-child @select="countFeature('CALENDAR_SUBSCRIBE')">
          <a :href="links.google" rel="noopener noreferrer" target="_blank">
            <CalendarPlus aria-hidden="true" />
            {{ t('events.calendar.google') }}
            <OutboundMark />
          </a>
        </DropdownMenuItem>
        <DropdownMenuItem v-if="!android" as-child @select="countFeature('CALENDAR_SUBSCRIBE')">
          <a :href="links.webcal">
            <CalendarPlus aria-hidden="true" />
            {{ t('events.calendar.app') }}
          </a>
        </DropdownMenuItem>
        <DropdownMenuItem as-child @select="countFeature('CALENDAR_SUBSCRIBE')">
          <a :href="links.outlook" rel="noopener noreferrer" target="_blank">
            <CalendarPlus aria-hidden="true" />
            {{ t('events.calendar.outlook') }}
            <OutboundMark />
          </a>
        </DropdownMenuItem>
        <DropdownMenuItem @select="copy">
          <LinkIcon aria-hidden="true" />
          {{ t('events.calendar.copy') }}
        </DropdownMenuItem>
        <p
          v-if="android"
          class="max-w-xs px-2 py-1.5 text-meta text-muted-foreground"
          data-testid="calendar-android-hint"
        >
          {{ t('events.calendar.androidHint') }}
        </p>
      </DropdownMenuContent>
    </DropdownMenu>
    <span :class="status && 'ms-2'" class="text-muted-foreground" role="status">{{ status }}</span>
  </span>
</template>
