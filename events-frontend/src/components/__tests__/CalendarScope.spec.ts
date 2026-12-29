import { afterEach, describe, expect, it } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import CalendarScope from '@/components/CalendarScope.vue'
import { setSession } from '@/composables/useSession'

const Page = defineComponent({ render: () => h('p') })
let wrapper: VueWrapper | undefined

afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

async function mountAt(path: string, current: 'all' | 'mine', kind?: 'calendar' | 'map') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:locale(en|de)/:rest(.*)', component: Page }],
  })
  await router.push(path)
  wrapper = mount(CalendarScope, { props: { current, kind }, global: { plugins: [router] } })
  return wrapper
}

describe('CalendarScope', () => {
  it('signed out, shows nothing', async () => {
    setSession(null)
    expect((await mountAt('/en/calendar', 'all')).find('nav').exists()).toBe(false)
  })

  it('signed in, links both calendars and marks the one on screen', async () => {
    setSession({ email: 'ada@example.com' } as never)
    const view = await mountAt('/en/calendar', 'all')

    expect(view.get('nav').attributes('aria-label')).toBe('Whose events')
    expect(
      view
        .findAll('a')
        .map((a) => [a.text(), a.attributes('href'), a.attributes('aria-current') ?? null]),
    ).toEqual([
      ['All events', '/en/calendar', 'page'],
      ['My calendar', '/en/my-calendar?view=calendar', null],
    ])
  })

  it('as the map kind, links the public map and the map of My calendar', async () => {
    setSession({ email: 'ada@example.com' } as never)
    const view = await mountAt('/en/my-calendar', 'mine', 'map')

    expect(
      view
        .findAll('a')
        .map((a) => [a.text(), a.attributes('href'), a.attributes('aria-current') ?? null]),
    ).toEqual([
      ['All events', '/en/map', null],
      ['My map', '/en/my-calendar?view=map', 'page'],
    ])
  })
})
