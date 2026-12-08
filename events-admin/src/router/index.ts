import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/sources' },
    {
      path: '/sources',
      name: 'sources',
      component: () => import('@/views/SourcesView.vue'),
      meta: { title: 'Event sources' },
    },
    {
      path: '/events',
      name: 'events',
      component: () => import('@/views/EventsView.vue'),
      meta: { title: 'Events' },
    },
    {
      path: '/picks',
      name: 'picks',
      component: () => import('@/views/PicksView.vue'),
      meta: { title: 'Picks' },
    },
    {
      path: '/worklist',
      name: 'worklist',
      component: () => import('@/views/WorklistView.vue'),
      meta: { title: 'Data-quality worklist' },
    },
    {
      path: '/reports',
      name: 'reports',
      component: () => import('@/views/ReportsView.vue'),
      meta: { title: 'Problem reports' },
    },
    {
      path: '/counters',
      name: 'counters',
      component: () => import('@/views/CountersView.vue'),
      meta: { title: 'Counters' },
    },
    {
      path: '/suggestions',
      name: 'suggestions',
      component: () => import('@/views/SuggestionsView.vue'),
      meta: { title: 'Suggested fixes' },
    },
    {
      path: '/drafts',
      name: 'drafts',
      component: () => import('@/views/DraftsView.vue'),
      meta: { title: 'Instagram drafts' },
    },
    {
      path: '/artists',
      name: 'artists',
      component: () => import('@/views/ArtistsView.vue'),
      meta: { title: 'Artists to review' },
    },
    {
      path: '/venues/review',
      name: 'venue-review',
      component: () => import('@/views/VenueReviewView.vue'),
      meta: { title: 'Venues to review' },
    },
    {
      path: '/venues',
      name: 'venues',
      component: () => import('@/views/VenuesView.vue'),
      meta: { title: 'Venues' },
    },
    {
      path: '/manual-venues',
      name: 'manual-venues',
      component: () => import('@/views/ManualVenuesView.vue'),
      meta: { title: 'Manual venues' },
    },
    {
      path: '/festivals',
      name: 'festivals',
      component: () => import('@/views/FestivalsView.vue'),
      meta: { title: 'Festivals' },
    },
    {
      path: '/events/new',
      name: 'new-event',
      component: () => import('@/views/NewEventView.vue'),
      meta: { title: 'New event' },
    },
  ],
})

export default router
