<script lang="ts" setup>
/**
 * Signed in, a pair of links between the public calendar and My calendar's calendar view. Links,
 * not toggles, so each side keeps its own address and the back button between them.
 */
import { useI18n } from 'vue-i18n'
import { RouterLink } from 'vue-router'
import { Button } from '@/components/ui/button'
import { useLocalePath } from '@/composables/useLocalePath'
import { useSession } from '@/composables/useSession'

defineProps<{ current: 'all' | 'mine' }>()

const { t } = useI18n()
const localePath = useLocalePath()
const { account } = useSession()

const LINKS = [
  { scope: 'all', to: '/calendar', label: 'calendar.scope.all' },
  { scope: 'mine', to: '/my-calendar?view=calendar', label: 'pageTitle.myCalendar' },
] as const
</script>

<template>
  <nav v-if="account" :aria-label="t('calendar.scope.label')" class="flex gap-2">
    <Button
      v-for="link in LINKS"
      :key="link.scope"
      :variant="link.scope === current ? 'default' : 'outline'"
      as-child
      size="sm"
    >
      <RouterLink
        :aria-current="link.scope === current ? 'page' : undefined"
        :to="localePath(link.to)"
      >
        {{ t(link.label) }}
      </RouterLink>
    </Button>
  </nav>
</template>
