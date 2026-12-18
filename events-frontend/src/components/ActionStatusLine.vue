<script setup lang="ts">
/**
 * The live region under a page's action row: Share's outcome and the report's thanks (#5605). The
 * `X` beside it clears the line (#6875); the page clears it when it moves to another slug.
 */
import { useI18n } from 'vue-i18n'
import { X } from '@lucide/vue'
import { Button } from '@/components/ui/button'

const status = defineModel<string>({ default: '' })
// After the `X`, the page moves focus to the action that wrote the line, since the button goes.
const emit = defineEmits<{ close: [] }>()

const { t } = useI18n()

function close() {
  status.value = ''
  emit('close')
}
</script>

<template>
  <!-- The region stays in the DOM, so a screen reader hears the first message; empty, it takes no
       space. The button sits outside it, so its name is not read with the message; its negative
       margin centres it on the first line and keeps the line its own height. -->
  <div class="flex items-start gap-2">
    <p class="text-body text-muted-foreground" role="status">{{ status }}</p>
    <Button
      v-if="status"
      :aria-label="t('account.report.close')"
      class="-my-1"
      data-testid="action-status-close"
      size="icon-sm"
      type="button"
      variant="ghost"
      @click="close"
    >
      <X aria-hidden="true" />
    </Button>
  </div>
</template>
