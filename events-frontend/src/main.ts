import '@fontsource-variable/geist/index.css'
// Geist Mono, for the poster eyebrow, the pick badge, the hero-adjacent mono copy and the footer's version
// string. Without it those fell back to whatever monospace the OS had — SF Mono, Consolas,
// DejaVu — so a named brand device looked different on every platform (docs/BRANDING.md §5.3).
import '@fontsource-variable/geist-mono/index.css'
// Rubik, for the wordmark only. Rubik Distressed — the display face on the stamp — is derived from
// it, so the wordmark rhymes with the artwork without being set in a face that reads as dirt at
// 18 px (docs/BRANDING.md §5.3).
import '@fontsource-variable/rubik/index.css'
import './assets/main.css'

import { createApp } from 'vue'

import App from './App.vue'
import router from './router'
import { i18n } from './i18n'
import { holdInstallPrompt } from './lib/installPrompt'

holdInstallPrompt()

const app = createApp(App)

app.use(i18n)
app.use(router)

// Mount once the first route resolves. Before that `useRoute()` is the start location `/`, so the
// header painted in the default language and the locale switcher linked to `/de` from any page
// (#2356). The view's chunk is on the critical path either way; only the header waits for it.
void router.isReady().then(() => app.mount('#app'))
