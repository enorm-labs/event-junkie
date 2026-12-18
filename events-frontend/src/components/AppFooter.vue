<script lang="ts" setup>
/**
 * Site footer: provenance, project links and the copyright line. Every link here resolves
 * (docs/LEGAL.md §2). The disclaimer sits here rather than only on a legal page because it is the
 * single most useful sentence for a user of an aggregator, and nobody clicks through (§7.6).
 */
import { Balloon, CalendarRange, Download, Rss } from '@lucide/vue'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { RouterLink, useRouter } from 'vue-router'
import BrandLogo from '@/components/BrandLogo.vue'
import LocaleSwitcher from '@/components/LocaleSwitcher.vue'
import { useAppMeta } from '@/composables/useAppMeta'
import { feedbackMailto } from '@/lib/feedback'
import { canPromptInstall, isInstalledApp, promptInstall } from '@/lib/installPrompt'
import { FEED_TYPE, feedPath } from '@/lib/seo'
import type { Locale } from '@/i18n/locales'
import {
  commitUrl,
  CONTRIBUTING_URL,
  LICENSE_URL,
  NEW_ISSUE_URL,
  RELEASES_URL,
  releaseTagUrl,
  REPOSITORY_URL,
} from '@/lib/links'
import { useLocalePath } from '@/composables/useLocalePath'

// Hardcoded rather than `new Date().getFullYear()`: a clock-derived year makes an archived page
// claim a copyright it never carried (§3).
const COPYRIGHT_YEAR = 2026

const { t, locale } = useI18n()

const linkClass = 'text-muted-foreground hover:text-foreground'

const { meta } = useAppMeta()

/**
 * A release tag exists only for a released version, so only those are linked; `dev`, a local
 * `-SNAPSHOT` and `0.1.1-snapshot.20260817180146.g787d7d0` (what every deployed build reports)
 * render as plain text. The version is still displayed: which build staging is running is why
 * this line exists. `releaseTagUrl` tests for a `major.minor.patch` triple; testing for
 * `-SNAPSHOT` is the trap, since that spelling never reaches a browser (#502).
 */
const releaseUrl = computed(() => releaseTagUrl(meta.value?.version))

const localePath = useLocalePath()

/** Every new event, unfiltered; the filter bar links the filtered feed (#368). */
const feedHref = computed(() => feedPath(locale.value as Locale))

// Undefined in component tests, which mount without a router; the link then navigates as a plain anchor.
const router = useRouter() as ReturnType<typeof useRouter> | undefined

const installedApp = isInstalledApp()
const installHref = computed(() => `${localePath('/about')}#install`)

/**
 * Opens the browser's install dialog where it offered one, else the About steps (#2727).
 * A modified click keeps the browser's own handling, such as a new tab.
 */
function onInstallClick(event: MouseEvent) {
  if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
  if (canPromptInstall()) {
    event.preventDefault()
    void promptInstall()
  } else if (router) {
    event.preventDefault()
    void router.push(installHref.value)
  }
}
</script>

<template>
  <footer class="mt-16 border-t border-border">
    <div class="mx-auto max-w-5xl px-4 py-10 sm:px-8">
      <!-- From md the link columns are as wide as their links and the brand takes the rest, so Legal ends on the
           page edge where the language switcher below it does, instead of floating in a third of the width. -->
      <div class="grid gap-8 sm:grid-cols-2 md:flex md:gap-16">
        <div class="space-y-3 md:flex-1">
          <BrandLogo always-show-wordmark />
          <p class="text-body text-muted-foreground">{{ t('footer.tagline') }}</p>
          <!-- "Alle Angaben ohne Gewähr", in the register the brand actually speaks (§7.6). -->
          <p class="max-w-prose text-body text-muted-foreground">{{ t('footer.disclaimer') }}</p>
          <!-- Beside the visitor-facing text, not under Project: a subscription, a shareable week and
               the children's page (#5079), not project links. -->
          <div class="flex flex-wrap gap-x-4 gap-y-2">
            <a
              :class="[linkClass, 'inline-flex items-center gap-1.5 text-body']"
              :href="feedHref"
              :title="t('events.feedAll')"
              :type="FEED_TYPE"
            >
              <Rss aria-hidden="true" class="size-4" />
              {{ t('footer.feed') }}
            </a>
            <RouterLink
              :class="[linkClass, 'inline-flex items-center gap-1.5 text-body']"
              :to="localePath('/week')"
            >
              <CalendarRange aria-hidden="true" class="size-4" />
              {{ t('footer.thisWeek') }}
            </RouterLink>
            <RouterLink
              :class="[linkClass, 'inline-flex items-center gap-1.5 text-body']"
              :to="localePath('/for-children')"
              data-testid="footer-for-children"
            >
              <Balloon aria-hidden="true" class="size-4" />
              {{ t('footer.forChildren') }}
            </RouterLink>
            <a
              v-if="!installedApp"
              :class="[linkClass, 'inline-flex items-center gap-1.5 text-body']"
              :href="installHref"
              data-testid="install-app"
              @click="onInstallClick"
            >
              <Download aria-hidden="true" class="size-4" />
              {{ t('footer.installApp') }}
            </a>
          </div>
        </div>

        <nav aria-labelledby="footer-project-heading" class="space-y-3 text-body">
          <h2 id="footer-project-heading" class="font-medium text-foreground">
            {{ t('footer.project') }}
          </h2>
          <ul class="space-y-2">
            <li>
              <a :class="linkClass" :href="REPOSITORY_URL" rel="noopener" target="_blank">
                {{ t('footer.sourceOnGitHub') }}
              </a>
            </li>
            <li>
              <a :class="linkClass" :href="feedbackMailto(t('footer.feedbackSubject'))">
                {{ t('footer.feedbackByEmail') }}
              </a>
            </li>
            <li>
              <a :class="linkClass" :href="NEW_ISSUE_URL" rel="noopener" target="_blank">
                {{ t('footer.reportOnGitHub') }}
              </a>
            </li>
            <li>
              <a :class="linkClass" :href="CONTRIBUTING_URL" rel="noopener" target="_blank">
                {{ t('footer.contributing') }}
              </a>
            </li>
            <li>
              <a :class="linkClass" :href="RELEASES_URL" rel="noopener" target="_blank">
                {{ t('footer.changelog') }}
              </a>
            </li>
            <!-- To the About section that says what the money is for; only that section links out (§8.4). -->
            <li>
              <RouterLink
                :class="linkClass"
                :to="`${localePath('/about')}#support`"
                data-testid="footer-support"
                >{{ t('footer.support') }}</RouterLink
              >
            </li>
          </ul>
        </nav>

        <nav aria-labelledby="footer-legal-heading" class="space-y-3 text-body">
          <h2 id="footer-legal-heading" class="font-medium text-foreground">
            {{ t('footer.legal') }}
          </h2>
          <ul class="space-y-2">
            <li>
              <RouterLink :class="linkClass" :to="localePath('/legal/imprint')">{{
                t('footer.imprint')
              }}</RouterLink>
            </li>
            <li>
              <RouterLink :class="linkClass" :to="localePath('/legal/privacy')">{{
                t('footer.privacy')
              }}</RouterLink>
            </li>
            <li>
              <RouterLink :class="linkClass" :to="localePath('/legal/notices')">{{
                t('footer.notices')
              }}</RouterLink>
            </li>
            <li>
              <RouterLink :class="linkClass" :to="localePath('/legal/for-venues')">{{
                t('footer.forVenues')
              }}</RouterLink>
            </li>
          </ul>
        </nav>
      </div>

      <div
        class="mt-8 border-t border-border pt-6 text-body text-muted-foreground sm:flex sm:items-center sm:gap-x-3"
      >
        <!-- Two clauses: the copyright covers this site's design and text, the licence the code.
             Event data is neither ours to licence nor covered (§3). -->
        <p>
          {{ t('footer.copyright', { year: COPYRIGHT_YEAR }) }} ·
          <a :class="linkClass" :href="LICENSE_URL" rel="noopener" target="_blank">
            {{ t('footer.licence') }}
          </a>
        </p>

        <!-- Last from sm, on the right edge under Legal; the version sits beside the copyright. Below sm the
             order stays copyright, languages, version, so a version that arrives late moves nothing. -->
        <LocaleSwitcher class="mt-4 sm:order-last sm:mt-0 sm:ml-auto" />

        <!-- Renders nothing until /meta resolves: a version must never cost a layout shift or an
             error state (§4.4). -->
        <p v-if="meta?.version" class="mt-4 font-mono text-meta sm:mt-0" data-testid="app-version">
          <component
            :is="releaseUrl ? 'a' : 'span'"
            :class="releaseUrl ? linkClass : ''"
            v-bind="releaseUrl ? { href: releaseUrl, rel: 'noopener', target: '_blank' } : {}"
          >
            v{{ meta.version }}
          </component>
          <template v-if="meta.commit && meta.commitShort">
            ·
            <a
              :class="linkClass"
              :href="commitUrl(meta.commit)"
              :title="`Built from commit ${meta.commit}${meta.buildTime ? ` on ${meta.buildTime}` : ''}`"
              rel="noopener"
              target="_blank"
            >
              {{ meta.commitShort }}
            </a>
          </template>
        </p>
      </div>
    </div>
  </footer>
</template>
