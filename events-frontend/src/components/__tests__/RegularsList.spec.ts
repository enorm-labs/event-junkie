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
    // The separator follows a name, never opens a wrapped line, and screen readers skip it.
    const dots = view.findAll('span[aria-hidden="true"]')
    expect(dots).toHaveLength(1)
    expect(view.findAll('li')[0]?.find('span[aria-hidden="true"]').exists()).toBe(true)
  })

  it('sets the first three names large, as a flyer bills its headliners', () => {
    const regulars = ['a', 'b', 'c', 'd'].map((slug) => ({ slug, name: slug, monthCount: 2 }))
    const view = mount(RegularsList, {
      props: { title: 'Regulars', regulars, basePath: '/promoters' },
      global: { stubs },
    })

    const large = view.findAll('a').map((a) => a.classes().includes('text-lede'))
    expect(large).toEqual([true, true, true, false])
  })
})
