import type { RouteRecordRaw } from 'vue-router'

/**
 * Routes that exist only under `npm run dev`. `import.meta.env.DEV` is a build-time constant, so a
 * production build drops the array and the chunk it imports: the style guide is never deployed.
 */
export const devRoutes: RouteRecordRaw[] = import.meta.env.DEV
  ? [
      {
        path: 'styleguide',
        name: 'styleguide',
        meta: { noindex: true },
        component: () => import('./StyleguideView.vue'),
      },
    ]
  : []
