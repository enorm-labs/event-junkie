import { afterEach, describe, expect, it } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import HeaderMenu from '@/components/HeaderMenu.vue'

enableAutoUnmount(afterEach)

describe('HeaderMenu', () => {
  it('marks only the About link current on /about, not the beta link to its #beta (#7469)', async () => {
    const Page = defineComponent({ render: () => h('p') })
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/:locale(en|de)/:rest(.*)*', component: Page }],
    })
    await router.push('/en/about')
    const wrapper = mount(HeaderMenu, {
      attachTo: document.body,
      global: { plugins: [router] },
      props: { links: [{ to: '/en/about', label: 'About' }] },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()

    expect(document.querySelector('a[href="/en/about#beta"]')).not.toBeNull()
    const current = [...document.querySelectorAll('[aria-current="page"]')]
    expect(current.map((link) => link.getAttribute('href'))).toEqual(['/en/about'])
  })
})
