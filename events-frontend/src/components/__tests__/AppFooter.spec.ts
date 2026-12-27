import { afterEach, describe, expect, it, vi } from 'vitest'

import { enableAutoUnmount, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import { setI18nLocale } from '@/i18n'
import AppFooter from '@/components/AppFooter.vue'
import { holdInstallPrompt } from '@/lib/installPrompt'
import { CONTROLLER } from '@/lib/legal'
import { INSTAGRAM_URL, REPOSITORY_URL } from '@/lib/links'
import { TOPIC_SLUGS, topicPath } from '@/lib/topics'

/** Stub RouterLink to a plain anchor so in-app routes are assertable without a full router. */
const stubs = {
  RouterLink: { template: '<a :href="to"><slot /></a>', props: ['to'] },
}

// The week tests switch the locale, which re-renders every footer still mounted.
enableAutoUnmount(afterEach)

const mount_ = () => mount(AppFooter, { global: { stubs } })

/** Links that open another site: neither the in-app `/legal/*` routes nor the mail link. */
const external = (wrapper: VueWrapper) =>
  wrapper.findAll('a').filter((a) => /^https?:/.test(a.attributes('href') ?? ''))

describe('AppFooter', () => {
  it('renders the disclaimer, which is the point of the footer body', () => {
    const wrapper = mount_()
    expect(wrapper.text()).toContain('provided without warranty')
    expect(wrapper.text()).toContain('check with the venue')
  })

  it('separates the copyright from the code licence', () => {
    // The two clauses must stay distinct: a bare "© Event Junkie · BUSL-1.1" would imply the
    // event data is ours to license, which it is not (docs/LEGAL.md §3).
    const wrapper = mount_()
    expect(wrapper.text()).toContain('© 2026 Event Junkie')
    expect(wrapper.text()).toContain('Code under BUSL-1.1')
  })

  it('links the licence line to the LICENSE file rather than the repository root', () => {
    const wrapper = mount_()
    const licence = wrapper.get('a[href$="/blob/main/LICENSE"]')
    expect(licence.text()).toContain('BUSL-1.1')
  })

  it('points every external link at the project repository or our Instagram account', () => {
    const wrapper = mount_()
    const hrefs = external(wrapper).map((a) => a.attributes('href') ?? '')
    expect(hrefs.length).toBeGreaterThan(0)
    const elsewhere = hrefs.filter((href) => !href.startsWith(REPOSITORY_URL))
    expect(elsewhere).toEqual([INSTAGRAM_URL])
  })

  it('opens external links safely', () => {
    const wrapper = mount_()
    for (const link of external(wrapper)) {
      expect(link.attributes('target')).toBe('_blank')
      expect(link.attributes('rel')).toContain('noopener')
    }
  })

  it('links the legal pages as in-app routes, not as external links', () => {
    const wrapper = mount_()
    const legal = wrapper.findAll('a').filter((a) => a.attributes('href')?.includes('/legal/'))
    // Locale-prefixed: every in-app link carries the active locale (ADR-013 §Decision 2).
    expect(legal.map((a) => a.attributes('href'))).toEqual([
      '/en/legal/imprint',
      '/en/legal/privacy',
      '/en/legal/notices',
      '/en/legal/for-venues',
    ])
    // A RouterLink, so no full page reload and no new tab.
    for (const link of legal) expect(link.attributes('target')).toBeUndefined()
  })

  it("links the children's page in the app (#5079)", () => {
    const link = mount_().get('[data-testid="footer-for-children"]')
    expect(link.attributes('href')).toBe('/en/for-children')
    expect(link.text()).toBe('For children')
  })

  it('links every topic page, so none is an orphan (#6994)', () => {
    const topics = mount_()
      .findAll('a')
      .filter((a) => a.attributes('href')?.startsWith('/en/berlin/'))
    expect(topics.map((a) => a.attributes('href'))).toEqual(
      TOPIC_SLUGS.map((slug) => `/en${topicPath(slug)}`),
    )
    expect(topics.map((a) => a.text())).toContain('Hip-Hop')
  })

  it('links support to the About section that explains it, not to Ko-fi directly (#480)', () => {
    const link = mount_().get('[data-testid="footer-support"]')
    expect(link.attributes('href')).toBe('/en/about#support')
    expect(link.text()).toBe('Support Event Junkie')
    expect(link.attributes('target')).toBeUndefined()
  })

  it('links our Instagram account by name, with its mark hidden from a screen reader', () => {
    const link = mount_().get('[data-testid="footer-instagram"]')
    expect(link.text()).toBe('Instagram')
    expect(link.get('svg').attributes('aria-hidden')).toBe('true')
  })

  it('offers feedback by mail, which needs no GitHub account', () => {
    const wrapper = mount_()
    const mail = wrapper.get(`a[href^="mailto:${CONTROLLER.email}"]`)
    expect(mail.text()).toBe('Feedback by email')
    expect(mail.attributes('target')).toBeUndefined()
  })

  it('links the contribution guide', () => {
    const wrapper = mount_()
    const contributing = wrapper.get('a[href$="/blob/main/CONTRIBUTING.md"]')
    expect(contributing.text()).toBe('Contributing')
  })

  it('gives every landmark in the footer an accessible name', () => {
    // The footer contributes three navigation landmarks alongside the header's. With more than
    // one, each needs a distinguishable name or the landmark list is a row of "navigation".
    const wrapper = mount_()
    const names = wrapper.findAll('nav').map((nav) => {
      const headingId = nav.attributes('aria-labelledby')
      // The link groups are labelled by their visible heading; the locale switcher has no heading
      // of its own and carries an aria-label instead.
      const name = headingId ? wrapper.get(`#${headingId}`).text() : nav.attributes('aria-label')
      expect(name, 'a footer landmark has no accessible name').toBeTruthy()
      return name
    })
    expect(names).toEqual(['Project', 'Legal', "What's on in Berlin", 'Language'])
  })
})

describe('AppFooter week link', () => {
  // A real router, so the link takes its locale from the URL as it does on the site.
  async function mountAt(locale: 'en' | 'de') {
    const Page = defineComponent({ render: () => h('p') })
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/:locale(en|de)/:rest(.*)*', component: Page }],
    })
    await router.push(`/${locale}`)
    setI18nLocale(locale)
    return mount(AppFooter, { global: { plugins: [router] } })
  }

  afterEach(() => setI18nLocale('en'))

  it.each([
    ['en', 'This week'],
    ['de', 'Diese Woche'],
  ] as const)(
    'puts this week first in the %s topics row, and the children last',
    async (locale, label) => {
      const wrapper = await mountAt(locale)
      const week = wrapper.get(`a[href="/${locale}/week"]`)
      expect(week.text()).toBe(label)
      const row = wrapper
        .get('nav[aria-labelledby="footer-topics-heading"]')
        .findAll('a')
        .map((a) => a.attributes('href'))
      expect(row.slice(0, 2)).toEqual([`/${locale}/week`, `/${locale}/berlin/this-weekend`])
      expect(row.slice(-1)).toEqual([`/${locale}/for-children`])
    },
  )
})

describe('AppFooter install link', () => {
  async function mountAt(locale: 'en' | 'de') {
    const Page = defineComponent({ render: () => h('p') })
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/:locale(en|de)/:rest(.*)*', component: Page }],
    })
    await router.push(`/${locale}`)
    setI18nLocale(locale)
    return { router, wrapper: mount(AppFooter, { global: { plugins: [router] } }) }
  }

  afterEach(() => {
    setI18nLocale('en')
    vi.unstubAllGlobals()
  })

  it.each([
    ['en', 'Install as app'],
    ['de', 'Als App installieren'],
  ] as const)('points at the About steps in %s', async (locale, label) => {
    const { wrapper } = await mountAt(locale)
    const link = wrapper.get('[data-testid="install-app"]')
    expect(link.text()).toBe(label)
    expect(link.attributes('href')).toBe(`/${locale}/about#install`)
  })

  it('navigates to the steps where the browser offers no install dialog', async () => {
    const { router, wrapper } = await mountAt('en')
    await wrapper.get('[data-testid="install-app"]').trigger('click', { button: 0 })
    await flushPromises()
    expect(router.currentRoute.value.fullPath).toBe('/en/about#install')
  })

  it("opens the browser's own dialog where it offered one, and stays on the page", async () => {
    holdInstallPrompt(window)
    const offer = new Event('beforeinstallprompt', { cancelable: true }) as Event & {
      prompt: () => Promise<void>
    }
    offer.prompt = vi.fn<() => Promise<void>>(() => Promise.resolve())
    window.dispatchEvent(offer)
    const { router, wrapper } = await mountAt('en')
    await wrapper.get('[data-testid="install-app"]').trigger('click', { button: 0 })
    await flushPromises()
    expect(offer.prompt).toHaveBeenCalledOnce()
    expect(router.currentRoute.value.fullPath).toBe('/en')
  })

  it('is absent inside the installed app', async () => {
    vi.stubGlobal('matchMedia', () => ({ matches: true }))
    const { wrapper } = await mountAt('en')
    expect(wrapper.find('[data-testid="install-app"]').exists()).toBe(false)
  })
})

describe('AppFooter on the About page', () => {
  // The language switch's `aria-current="true"` marks the active locale, not a page, and stays.
  it('marks no link the current page, though the support link shares its path (#7469)', async () => {
    const Page = defineComponent({ render: () => h('p') })
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/:locale(en|de)/:rest(.*)*', component: Page }],
    })
    await router.push('/en/about')
    const wrapper = mount(AppFooter, { global: { plugins: [router] } })
    await flushPromises()

    expect(wrapper.get('[data-testid="footer-support"]').attributes('href')).toBe(
      '/en/about#support',
    )
    expect(wrapper.findAll('[aria-current="page"]').map((link) => link.attributes('href'))).toEqual(
      [],
    )
  })
})
