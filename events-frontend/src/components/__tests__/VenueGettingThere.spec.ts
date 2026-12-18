import { describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h } from 'vue'
import VenueGettingThere from '@/components/VenueGettingThere.vue'
import { venueSummary } from '@/test/fixtures'

const Page = defineComponent({ render: () => h('p') })

async function mountAt(props: InstanceType<typeof VenueGettingThere>['$props']) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:locale(en|de)/:rest(.*)', component: Page }],
  })
  await router.push('/en/events/x')
  const wrapper = mount(VenueGettingThere, { props, global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

const kater = venueSummary({
  slug: 'kater',
  name: 'Kater Blau',
  latitude: 52.5118,
  longitude: 13.4253,
})
const stop = { name: 'S Ostbahnhof', lines: ['S5'], walkingMetres: 450 }

describe('VenueGettingThere', () => {
  it('puts the map and the directions in one row, above the stations', async () => {
    const wrapper = await mountAt({ place: kater, stops: [stop] })

    const row = wrapper.get('[data-testid="venue-map-links"]')
    expect(row.text()).toMatch(/^On the map · Directions/)
    expect(row.get('a[data-testid="venue-map-link"]').attributes('href')).toBe(
      '/en/map?focus=kater',
    )
    expect(row.element.nextElementSibling?.getAttribute('data-testid')).toBe('nearby-stops')
  })

  it('lists only the stations for a place it cannot locate, and nothing without them', async () => {
    const unlocated = venueSummary({ slug: 'somewhere', latitude: null, longitude: null })

    const withStops = await mountAt({ place: unlocated, stops: [stop] })
    expect(withStops.find('[data-testid="venue-map-links"]').exists()).toBe(false)
    expect(withStops.find('[data-testid="nearby-stops"]').exists()).toBe(true)

    const bare = await mountAt({ place: unlocated })
    expect(bare.html()).toBe('<!--v-if-->')
  })
})
