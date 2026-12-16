<script lang="ts" setup>
/**
 * The private calendar link of "My calendar" (#4023): a secret address a calendar app subscribes to.
 * The token is shown only in the answer that made it, so a later visit offers a new link instead.
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import CalendarSubscribeMenu from '@/components/CalendarSubscribeMenu.vue'
import ErrorLine from '@/components/ErrorLine.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import { Button } from '@/components/ui/button'
import {
  calendarLinkPath,
  createCalendarLink,
  fetchCalendarLink,
  prepareCsrf,
  revokeCalendarLink,
} from '@/api/account'
import { describeError } from '@/api/client'
import type { Locale } from '@/i18n/locales'
import { berlinDateOf, formatLongDate } from '@/lib/format'

const { t, locale } = useI18n()

/** When the current link was made; undefined until loaded, null when there is none. */
const madeAt = ref<string | null | undefined>(undefined)
/** The token, only in the session that made it. */
const token = ref<string | null>(null)
const busy = ref(false)
const problem = ref('')

const path = computed(() =>
  token.value ? calendarLinkPath(token.value, locale.value as Locale) : '',
)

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
  })

const revoke = () =>
  run(async () => {
    await revokeCalendarLink()
    token.value = null
    madeAt.value = null
  })

onMounted(() =>
  run(async () => {
    const [, made] = await Promise.all([prepareCsrf(), fetchCalendarLink()])
    madeAt.value = made
  }),
)
</script>

<template>
  <section class="space-y-4" data-testid="calendar-link">
    <SectionLabel as="h2">{{ t('account.rsvp.feed.heading') }}</SectionLabel>
    <p class="text-body text-muted-foreground">{{ t('account.rsvp.feed.intro') }}</p>
    <ErrorLine v-if="problem">{{ problem }}</ErrorLine>

    <CalendarSubscribeMenu
      v-if="token"
      :description="t('account.rsvp.feed.description')"
      :name="t('pageTitle.myCalendar')"
      :path="path"
    />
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
  </section>
</template>
