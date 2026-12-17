<script lang="ts" setup>
/**
 * The private calendar link of "My calendar" (#4023): a secret address a calendar app subscribes to.
 * It shows on every visit (#6771). A link made before then has no stored token, so it offers a new one.
 * The page opens it in a sheet, which carries the heading.
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import CalendarSubscribeMenu from '@/components/CalendarSubscribeMenu.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import { Button } from '@/components/ui/button'
import {
  calendarLinkPath,
  createCalendarLink,
  fetchCalendarLink,
  prepareCsrf,
  revokeCalendarLink,
} from '@/api/account'
import { describeError } from '@/api/client'
import { copyLink } from '@/lib/share'
import type { Locale } from '@/i18n/locales'
import { berlinDateOf, formatLongDate } from '@/lib/format'
import { cn, FIELD_CLASS } from '@/lib/utils'

const { t, locale } = useI18n()

/** When the current link was made; undefined until loaded, null when there is none. */
const madeAt = ref<string | null | undefined>(undefined)
/** The token; null without a link, or for one made before it was stored. */
const token = ref<string | null>(null)
const busy = ref(false)
const problem = ref('')
const copyStatus = ref('')

const path = computed(() =>
  token.value ? calendarLinkPath(token.value, locale.value as Locale) : '',
)
const address = computed(() => (path.value ? `${window.location.origin}${path.value}` : ''))

async function copy() {
  copyStatus.value =
    (await copyLink(address.value)) === 'copied'
      ? t('events.calendar.copied')
      : t('account.rsvp.feed.copyFailed')
}

async function run(action: () => Promise<void>) {
  busy.value = true
  problem.value = ''
  try {
    await action()
  } catch (e) {
    problem.value = describeError(e, 'errors.subject.myCalendar')
  } finally {
    busy.value = false
  }
}

const create = () =>
  run(async () => {
    token.value = await createCalendarLink()
    madeAt.value = new Date().toISOString()
    copyStatus.value = ''
  })

const revoke = () =>
  run(async () => {
    await revokeCalendarLink()
    token.value = null
    madeAt.value = null
  })

onMounted(() =>
  run(async () => {
    const [, link] = await Promise.all([prepareCsrf(), fetchCalendarLink()])
    madeAt.value = link.createdAt
    token.value = link.token
  }),
)
</script>

<template>
  <div class="space-y-4" data-testid="calendar-link">
    <p class="text-body text-muted-foreground">{{ t('account.rsvp.feed.intro') }}</p>
    <ErrorLine v-if="problem">{{ problem }}</ErrorLine>

    <template v-if="token">
      <div>
        <div class="flex flex-wrap items-center gap-2">
          <input
            :aria-label="t('account.rsvp.feed.address')"
            :class="cn(FIELD_CLASS, 'min-w-0 flex-1 font-mono text-meta')"
            :value="address"
            data-testid="calendar-address"
            readonly
            type="text"
            @focus="($event.target as HTMLInputElement).select()"
          />
          <Button variant="outline" @click="copy">{{ t('account.rsvp.feed.copy') }}</Button>
        </div>
        <p :class="['text-meta text-muted-foreground', copyStatus && 'mt-2']" role="status">
          {{ copyStatus }}
        </p>
      </div>
      <CalendarSubscribeMenu
        :description="t('account.rsvp.feed.description')"
        :name="t('pageTitle.myCalendar')"
        :path="path"
      />
    </template>
    <p v-else-if="madeAt" class="text-body text-muted-foreground">
      {{ t('account.rsvp.feed.made', { date: formatLongDate(berlinDateOf(madeAt), locale) }) }}
    </p>

    <div v-if="madeAt !== undefined" class="flex flex-wrap items-center gap-2">
      <Button v-if="!madeAt" :disabled="busy" variant="outline" @click="create">
        {{ t('account.rsvp.feed.create') }}
      </Button>
      <template v-else>
        <Button :disabled="busy" variant="outline" @click="create">
          {{ t('account.rsvp.feed.renew') }}
        </Button>
        <Button :disabled="busy" variant="outline" @click="revoke">
          {{ t('account.rsvp.feed.revoke') }}
        </Button>
      </template>
    </div>
    <p v-if="madeAt" class="text-meta text-muted-foreground">
      {{ t('account.rsvp.feed.renewNote') }}
    </p>
  </div>
</template>
