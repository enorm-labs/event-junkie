import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useLocalePath } from '@/composables/useLocalePath'
import { canPromptInstall, isInstalledApp, promptInstall } from '@/lib/installPrompt'

/**
 * The "Install as app" link, in the footer and in the phone menu (#2727). Absent inside the installed app.
 * A click opens the browser's install dialog where it offered one, else the About steps. A modified click
 * keeps the browser's own handling, such as a new tab.
 */
export function useInstallLink(onPrompt?: () => void) {
  const localePath = useLocalePath()
  // Undefined in component tests, which mount without a router; the link then navigates as a plain anchor.
  const router = useRouter() as ReturnType<typeof useRouter> | undefined

  const installedApp = isInstalledApp()
  const installHref = computed(() => `${localePath('/about')}#install`)

  function onInstallClick(event: MouseEvent) {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey)
      return
    if (canPromptInstall()) {
      event.preventDefault()
      onPrompt?.()
      void promptInstall()
    } else if (router) {
      event.preventDefault()
      void router.push(installHref.value)
    }
  }

  return { installedApp, installHref, onInstallClick }
}
