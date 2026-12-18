<script lang="ts" setup>
/**
 * The device and pick-on-map buttons of the "near me" controls, shared by the events map and the Christmas markets.
 * It renders no wrapper element, because each page places them beside a venue select of its own.
 * Below `sm` they are icons, so the select fits on their row and the map starts higher.
 */
import { LocateFixed, MapPin as MapPinIcon } from '@lucide/vue'
import { useI18n } from 'vue-i18n'
import ToggleButton from '@/components/ToggleButton.vue'
import { Button } from '@/components/ui/button'
import type { LocateState } from '@/composables/useLocation'

defineProps<{
  state: LocateState
  mapUnavailable: boolean
}>()

const picking = defineModel<boolean>('picking', { required: true })

const emit = defineEmits<{
  device: []
}>()

const { t } = useI18n()
</script>

<template>
  <Button
    :disabled="state === 'locating'"
    :title="t('map.near.useLocation')"
    size="sm"
    type="button"
    variant="outline"
    @click="emit('device')"
  >
    <LocateFixed aria-hidden="true" />
    <span class="max-sm:sr-only">{{ t('map.near.useLocation') }}</span>
  </Button>
  <ToggleButton
    v-if="!mapUnavailable"
    :pressed="picking"
    :title="t('map.near.pickOnMap')"
    size="sm"
    @click="picking = !picking"
  >
    <MapPinIcon aria-hidden="true" />
    <span class="max-sm:sr-only">{{ t('map.near.pickOnMap') }}</span>
  </ToggleButton>
</template>
