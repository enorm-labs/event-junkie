import { afterEach, describe, expect, it } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import RegularsList from '@/components/RegularsList.vue'

/** Stub RouterLink to a plain anchor so the target path is assertable without a router. */
const stubs = { RouterLink: { template: '<a :href="to"><slot /></a>', props: ['to'] } }

enableAutoUnmount(afterEach)

describe('RegularsList', () => {
  it('renders nothing for an empty list, not even its heading', () => {
    const view = mount(RegularsList, {
      props: { title: 'Regulars', regulars: [], basePath: '/artists' },
      global: { stubs },
    })
    expect(view.find('[data-testid="regulars"]').exists()).toBe(false)
  })

  it('links each name to its page, in the order given, with no count', () => {
    const view = mount(RegularsList, {
      props: {
        title: 'Regulars',
        regulars: [
          { slug: 'maeckes', name: 'Maeckes', monthCount: 11 },
          { slug: 'kauta', name: 'Kauta', monthCount: 2 },
        ],
        basePath: '/artists',
      },
      global: { stubs },
    })

    expect(view.find('h2').text()).toBe('Regulars')
    const links = view.findAll('a')
    expect(links.map((a) => a.text())).toEqual(['Maeckes', 'Kauta'])
    expect(links[0]?.attributes('href')).toMatch(/\/artists\/maeckes$/)
    expect(view.findAll('li').map((li) => li.text())).toEqual(['Maeckes', 'Kauta'])
  })
})
