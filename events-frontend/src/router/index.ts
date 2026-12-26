import {
  createRouter,
  createWebHistory,
  type RouteLocationNormalized,
  RouterView,
} from 'vue-router'
import { h } from 'vue'
import { applyPageMeta } from '@/composables/usePageMeta'
import { staticPageMeta } from '@/lib/pageMeta'
import {
  isLocale,
  type Locale,
  LOCALES,
  rememberLocale,
  resolveLocale,
  stripLocale,
} from '@/i18n/locales'
import { updateSeoTags } from '@/lib/seoTags'
import { scrollMotion } from '@/lib/motion'
import { waitForElement } from '@/lib/waitForElement'
import { i18n, setI18nLocale } from '@/i18n'
import { localisedView } from '@/views/localisedView'
import { currentIsoWeek, formatIsoWeek, parseIsoWeek } from '@/lib/isoWeek'
import { isChunkLoadError, reloadWhenBack } from '@/lib/reloadWhenBack'
import HomeView from '@/views/HomeView.vue'
import { TOPICS, type TopicSlug } from '@/lib/topics'
import { devRoutes } from '@/views/styleguide/devRoutes'

declare module 'vue-router' {
  interface RouteMeta {
    // Per-view title and description as message keys; detail views set both from loaded data
    // (usePageMeta).
    titleKey?: string
    descriptionKey?: string
    /** One page per query, so none is worth a crawler's time. */
    noindex?: boolean
  }
}

/**
 * Pass-through parent for the `/:locale` segment; the app shell is still App.vue.
 */
const LocaleShell = { render: () => h(RouterView) }

/** What a topic page's route carries beside its path, which `scripts/features-parity.sh` reads as a literal. */
function topicRoute(topic: TopicSlug) {
  const { key } = TOPICS[topic]
  return {
    name: `berlin-${topic}`,
    meta: { titleKey: `pageTitle.${key}`, descriptionKey: `pageDescription.${key}` },
    component: () => import('@/views/TopicView.vue'),
    props: { topic },
  }
}

/** How long a hash waits for its element; a lazy page's chunk loads well inside it. */
const ANCHOR_WAIT_MS = 3000

/** The locale of the route being navigated to. Always present on `/:locale/*` routes. */
function localeOf(route: RouteLocationNormalized): Locale {
  const value = route.params.locale
  return isLocale(value) ? value : resolveLocale()
}

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      // Path-prefixed locales rather than a stored preference (ADR-013 §Decision 2): a locale only in
      // storage makes every shared link a coin flip and is invisible to crawlers. Built from LOCALES so
      // a locale can never be routable without being published.
      path: `/:locale(${LOCALES.join('|')})`,
      component: LocaleShell,
      children: [
        {
          path: '',
          name: 'home',
          meta: { descriptionKey: 'pageDescription.home' },
          component: HomeView,
        },
        {
          path: 'calendar',
          name: 'calendar',
          meta: { titleKey: 'pageTitle.calendar', descriptionKey: 'pageDescription.calendar' },
          // Lazy-loaded so FullCalendar's weight does not affect first paint elsewhere (ADR-011).
          component: () => import('@/views/CalendarView.vue'),
        },
        {
          path: 'map',
          name: 'map',
          meta: { titleKey: 'pageTitle.map', descriptionKey: 'pageDescription.map' },
          component: () => import('@/views/MapView.vue'),
        },
        {
          path: 'events',
          name: 'events',
          meta: { titleKey: 'pageTitle.events', descriptionKey: 'pageDescription.events' },
          component: () => import('@/views/EventsView.vue'),
        },
        // The week page (#2728). `/week` is always this week, so it redirects rather than being a
        // page; a week the calendar does not have goes there too (the guard below). The view sets
        // its own head.
        {
          path: 'week',
          name: 'this-week',
          redirect: (to) => ({
            name: 'week',
            params: { locale: to.params.locale, isoWeek: formatIsoWeek(currentIsoWeek()) },
          }),
        },
        {
          path: 'week/:isoWeek',
          name: 'week',
          component: () => import('@/views/WeekView.vue'),
        },
        {
          path: 'events/:slug',
          name: 'event',
          component: () => import('@/views/EventDetailView.vue'),
        },
        {
          path: 'venues',
          name: 'venues',
          meta: { titleKey: 'pageTitle.venues', descriptionKey: 'pageDescription.venues' },
          component: () => import('@/views/VenuesView.vue'),
        },
        {
          path: 'venues/:slug',
          name: 'venue',
          component: () => import('@/views/VenueDetailView.vue'),
        },
        {
          path: 'artists/:slug',
          name: 'artist',
          component: () => import('@/views/ArtistDetailView.vue'),
        },
        {
          path: 'promoters',
          name: 'promoters',
          meta: { titleKey: 'pageTitle.promoters', descriptionKey: 'pageDescription.promoters' },
          component: () => import('@/views/PromotersView.vue'),
        },
        {
          path: 'christmas-markets',
          name: 'christmas-markets',
          meta: {
            titleKey: 'pageTitle.christmasMarkets',
            descriptionKey: 'pageDescription.christmasMarkets',
          },
          component: () => import('@/views/ChristmasMarketsView.vue'),
        },
        {
          path: 'for-children',
          name: 'for-children',
          meta: {
            titleKey: 'pageTitle.forChildren',
            descriptionKey: 'pageDescription.forChildren',
          },
          component: () => import('@/views/ForChildrenView.vue'),
        },
        // The topic pages (#6994): `lib/topics.ts` has the filters.
        {
          path: 'berlin/concerts',
          ...topicRoute('concerts'),
        },
        {
          path: 'berlin/parties',
          ...topicRoute('parties'),
        },
        {
          path: 'berlin/comedy',
          ...topicRoute('comedy'),
        },
        {
          path: 'berlin/techno',
          ...topicRoute('techno'),
        },
        {
          path: 'berlin/house',
          ...topicRoute('house'),
        },
        {
          path: 'berlin/hip-hop',
          ...topicRoute('hip-hop'),
        },
        {
          path: 'berlin/indie',
          ...topicRoute('indie'),
        },
        {
          path: 'berlin/jazz',
          ...topicRoute('jazz'),
        },
        {
          path: 'berlin/free',
          ...topicRoute('free'),
        },
        {
          path: 'berlin/open-stages',
          ...topicRoute('open-stages'),
        },
        {
          path: 'berlin/this-weekend',
          ...topicRoute('this-weekend'),
        },
        {
          path: 'promoters/:slug',
          name: 'promoter',
          component: () => import('@/views/PromoterDetailView.vue'),
        },
        {
          path: 'search',
          name: 'search',
          meta: { titleKey: 'pageTitle.search', noindex: true },
          component: () => import('@/views/SearchView.vue'),
        },
        // Sign-in by e-mail link and the account (#3887, ADR-053). Nothing links here yet: the header
        // entry comes with following (#3889). Personal pages, so never indexed.
        {
          path: 'sign-in',
          name: 'sign-in',
          meta: { titleKey: 'pageTitle.signIn', noindex: true },
          component: () => import('@/views/account/SignInView.vue'),
        },
        {
          path: 'sign-in/check-mail',
          name: 'sign-in-check-mail',
          meta: { titleKey: 'pageTitle.checkMail', noindex: true },
          component: () => import('@/views/account/SignInCheckMailView.vue'),
        },
        {
          path: 'sign-in/confirm',
          name: 'sign-in-confirm',
          meta: { titleKey: 'pageTitle.confirmSignIn', noindex: true },
          component: () => import('@/views/account/SignInConfirmView.vue'),
        },
        {
          path: 'account',
          name: 'account',
          meta: { titleKey: 'pageTitle.account', noindex: true },
          component: () => import('@/views/account/AccountView.vue'),
        },
        {
          path: 'following',
          name: 'following',
          meta: { titleKey: 'pageTitle.following', noindex: true },
          component: () => import('@/views/account/FollowingView.vue'),
        },
        {
          path: 'my-calendar',
          name: 'my-calendar',
          meta: { titleKey: 'pageTitle.myCalendar', noindex: true },
          component: () => import('@/views/account/MyCalendarView.vue'),
        },
        {
          path: 'notifications',
          name: 'notifications',
          meta: { titleKey: 'pageTitle.notifications', noindex: true },
          component: () => import('@/views/account/NotificationsView.vue'),
        },
        // The five long-form pages have one component per language (views/localisedView.ts), the
        // exception to user-facing text living in the message catalogue.
        {
          path: 'about',
          name: 'about',
          meta: { titleKey: 'pageTitle.about', descriptionKey: 'pageDescription.about' },
          component: localisedView({
            en: () => import('@/views/AboutView.en.md'),
            de: () => import('@/views/AboutView.de.md'),
          }),
        },
        // Legal pages under /legal/*, so later additions have a home. Lazy-loaded: read rarely.
        {
          path: 'legal/imprint',
          name: 'imprint',
          meta: { titleKey: 'pageTitle.imprint', descriptionKey: 'pageDescription.imprint' },
          component: localisedView({
            en: () => import('@/views/legal/ImprintView.en.vue'),
            de: () => import('@/views/legal/ImprintView.de.vue'),
          }),
        },
        {
          path: 'legal/privacy',
          name: 'privacy',
          meta: { titleKey: 'pageTitle.privacy', descriptionKey: 'pageDescription.privacy' },
          component: localisedView({
            en: () => import('@/views/legal/PrivacyView.en.vue'),
            de: () => import('@/views/legal/PrivacyView.de.vue'),
          }),
        },
        {
          path: 'legal/notices',
          name: 'notices',
          meta: { titleKey: 'pageTitle.notices', descriptionKey: 'pageDescription.notices' },
          component: localisedView({
            en: () => import('@/views/legal/NoticesView.en.vue'),
            de: () => import('@/views/legal/NoticesView.de.vue'),
          }),
        },
        // Venue-facing: publishes the opt-out route docs/SCRAPING_POSITION.md §5 defines. Under /legal/*
        // because that is where the site's promises live.
        {
          path: 'legal/for-venues',
          name: 'forVenues',
          meta: { titleKey: 'pageTitle.forVenues', descriptionKey: 'pageDescription.forVenues' },
          component: localisedView({
            en: () => import('@/views/legal/ForVenuesView.en.md'),
            de: () => import('@/views/legal/ForVenuesView.de.md'),
          }),
        },
        ...devRoutes,
      ],
    },
    {
      // Anything without a locale prefix, `/` included, gets one and is redirected. The `already` guard
      // matters: without it `/en/nonsense` would become `/en/en/nonsense` and loop. The locale home
      // stands in for a 404 view for now.
      path: '/:pathMatch(.*)*',
      redirect: (to) => {
        const [first] = to.path.split('/').filter(Boolean)
        const already = isLocale(first)
        const locale = already ? first : resolveLocale()
        // `to.path` is `/` for the bare root, which would make `/en/`, a second URL for `/en`.
        const rest = to.path === '/' ? '' : to.path
        return {
          path: already ? `/${locale}` : `/${locale}${rest}`,
          query: to.query,
          hash: to.hash,
        }
      },
    },
  ],
  // Legal pages are reached from the footer of a scrolled page; without this the imprint opens
  // mid-document. A history traversal returns to where the visitor left: a scrollBehavior switches
  // the browser's restoration off, and the views repaint from useAsync's cache in the same tick, so
  // the document has its height (#1111). The router scrolls with coordinates, which ignore
  // `scroll-padding-top`, so an anchor applies main.css's clearance for the sticky header (#2321).
  // About and the legal pages render after the navigation resolves (`localisedView`), so the
  // anchor is waited for; scrolling to one that is not there yet does nothing (#2689).
  async scrollBehavior(to, _from, savedPosition) {
    if (savedPosition) return savedPosition
    // "Show more events" grows the list under the visitor's eyes (ShowMoreEvents.vue).
    if (history.state?.keepScroll) return false
    if (!to.hash) return { top: 0 }
    const clearance = parseFloat(getComputedStyle(document.documentElement).scrollPaddingTop) || 0
    const target = await waitForElement(to.hash, ANCHOR_WAIT_MS)
    return target ? { el: target, top: clearance, behavior: scrollMotion() } : { top: 0 }
  },
})

// Apply the URL's locale before the view renders, so the first paint is in the right language.
router.beforeEach((to) => {
  const locale = localeOf(to)
  setI18nLocale(locale)
  rememberLocale(locale)
})

// A week the year does not have is this week. Here rather than in `beforeEnter`, which does not
// run between two weeks: the same route with other params.
router.beforeEach((to) => {
  if (to.name === 'week' && !parseIsoWeek(to.params.isoWeek)) {
    return { name: 'this-week', params: { locale: to.params.locale } }
  }
})

// Static views get their title and description from route meta; detail views supply their own
// from the loaded entity after this, so they overwrite rather than race.
router.afterEach((to) => {
  applyPageMeta({
    ...staticPageMeta(
      to.meta.titleKey ? i18n.global.t(to.meta.titleKey) : null,
      to.meta.descriptionKey ? i18n.global.t(to.meta.descriptionKey) : null,
    ),
    noindex: to.meta.noindex,
  })
  // Canonical, hreflang and og:locale follow the resolved route, so a redirect annotates the
  // destination. `to.path` excludes the query on purpose (updateSeoTags).
  updateSeoTags(localeOf(to), stripLocale(to.path))
})

// A view's chunk that fails to load aborts the navigation. Load the page in full once the server
// answers again, which also picks up new chunk names after a deploy (#3569).
router.onError((error, to) => {
  if (isChunkLoadError(error)) void reloadWhenBack(to.fullPath)
})

export default router
