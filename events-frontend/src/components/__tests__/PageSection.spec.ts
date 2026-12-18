import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import PageSection from '@/components/PageSection.vue'

describe('PageSection', () => {
  it('labels the section with an h2 and keeps its body 16 px below', () => {
    const wrapper = mount(PageSection, {
      props: { title: 'Coming up' },
      slots: { default: '<ul data-testid="body"></ul>' },
    })

    expect(wrapper.element.tagName).toBe('SECTION')
    expect(wrapper.classes()).toContain('space-y-4')
    expect(wrapper.get('h2').text()).toBe('Coming up')
    expect(wrapper.find('[data-testid="body"]').exists()).toBe(true)
  })

  it('takes the heading level the page gives it', () => {
    const wrapper = mount(PageSection, { props: { title: 'Been there', as: 'h3' } })

    expect(wrapper.find('h2').exists()).toBe(false)
    expect(wrapper.get('h3').text()).toBe('Been there')
  })

  it('puts the actions on the label line, and the title slot replaces the text', () => {
    const wrapper = mount(PageSection, {
      slots: { title: 'Events <span>3</span>', actions: '<a href="#all">Show all</a>' },
    })

    const line = wrapper.get('h2').element.parentElement
    expect(line?.tagName).toBe('DIV')
    expect(line?.querySelector('a')?.textContent).toBe('Show all')
    expect(wrapper.get('h2').text()).toBe('Events 3')
  })
})
