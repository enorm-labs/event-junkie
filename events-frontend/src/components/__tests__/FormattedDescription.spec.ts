import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import FormattedDescription from '@/components/FormattedDescription.vue'

describe('FormattedDescription', () => {
  it('renders headings, bold and italic as elements', () => {
    const wrapper = mount(FormattedDescription, {
      props: { text: '## Aquabahn\n\nThe **electro** series, _since 2016_.\nSecond line.' },
    })
    expect(wrapper.get('h2').text()).toBe('Aquabahn')
    expect(wrapper.get('strong').text()).toBe('electro')
    expect(wrapper.get('em').text()).toBe('since 2016')
    expect(wrapper.findAll('br')).toHaveLength(1)
  })

  it('never turns the text into HTML', () => {
    const wrapper = mount(FormattedDescription, {
      props: { text: '<script>alert(1)</script> **<img src=x onerror=alert(1)>**' },
    })
    expect(wrapper.find('script').exists()).toBe(false)
    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.text()).toContain('<script>alert(1)</script>')
  })

  it('renders plain text with no heading and no emphasis', () => {
    const wrapper = mount(FormattedDescription, { props: { text: 'One\n\nTwo' } })
    expect(wrapper.find('h2').exists()).toBe(false)
    expect(wrapper.findAll('p').map((p) => p.text())).toEqual(['One', 'Two'])
  })

  it('renders a list as a ul, its items without the bullet', () => {
    const wrapper = mount(FormattedDescription, {
      props: { text: 'Es spielen:\n- Anna\n- **Ben**\n- Cleo' },
    })
    expect(wrapper.get('p').text()).toBe('Es spielen:')
    expect(wrapper.findAll('ul > li').map((li) => li.text())).toEqual(['Anna', 'Ben', 'Cleo'])
    expect(wrapper.get('li strong').text()).toBe('Ben')
  })

  describe('fold', () => {
    const paragraph = 'x'.repeat(300)
    const long = Array.from({ length: 6 }, (_, i) => `${i} ${paragraph}`).join('\n\n')
    const readMore = '[data-testid="description-read-more"]'
    const rest = (wrapper: ReturnType<typeof mount>) =>
      wrapper.get('[hidden]').element as HTMLElement

    it('folds once about 600 characters show, keeping the rest in the page', () => {
      const wrapper = mount(FormattedDescription, { props: { text: long, foldable: true } })
      expect(wrapper.findAll('p')).toHaveLength(6)
      expect(rest(wrapper).querySelectorAll('p')).toHaveLength(4)
      expect(wrapper.find(readMore).exists()).toBe(true)
    })

    it('shows at least one block, however long', () => {
      const text = ['y'.repeat(2000), paragraph, paragraph].join('\n\n')
      const wrapper = mount(FormattedDescription, { props: { text, foldable: true } })
      expect(rest(wrapper).querySelectorAll('p')).toHaveLength(2)
    })

    it('shows at most three blocks once 300 characters show', () => {
      const text = ['a', 'b', paragraph, paragraph, paragraph].join('\n\n')
      const wrapper = mount(FormattedDescription, { props: { text, foldable: true } })
      expect(rest(wrapper).querySelectorAll('p')).toHaveLength(2)
    })

    it('shows more than three short blocks until 300 characters show', () => {
      const text = ['a', 'b', 'c', 'd', paragraph, paragraph, paragraph].join('\n\n')
      const wrapper = mount(FormattedDescription, { props: { text, foldable: true } })
      expect(rest(wrapper).querySelectorAll('p')).toHaveLength(2)
    })

    it('shows at most ten blocks, however short', () => {
      const text = Array.from({ length: 60 }, (_, i) => `Act no. ${i}`).join('\n\n')
      const wrapper = mount(FormattedDescription, { props: { text, foldable: true } })
      expect(rest(wrapper).querySelectorAll('p')).toHaveLength(50)
    })

    it('opens on a click, moves focus to the opened text and drops the button', async () => {
      const wrapper = mount(FormattedDescription, {
        props: { text: long, foldable: true },
        attachTo: document.body,
      })
      const folded = rest(wrapper)
      await wrapper.get(readMore).trigger('click')
      await wrapper.vm.$nextTick()
      expect(wrapper.find('[hidden]').exists()).toBe(false)
      expect(document.activeElement).toBe(folded)
      expect(wrapper.find(readMore).exists()).toBe(false)
      wrapper.unmount()
    })

    it('opens when find-in-page reaches the folded text', async () => {
      const wrapper = mount(FormattedDescription, { props: { text: long, foldable: true } })
      rest(wrapper).dispatchEvent(new Event('beforematch'))
      await wrapper.vm.$nextTick()
      expect(wrapper.find(readMore).exists()).toBe(false)
    })

    it('keeps a text whole when the fold would hide little, or when it is not asked to fold', () => {
      const shortTail = [paragraph, paragraph, 'z'.repeat(399)].join('\n\n')
      for (const props of [{ text: shortTail, foldable: true }, { text: long }]) {
        const wrapper = mount(FormattedDescription, { props })
        expect(wrapper.find('[hidden]').exists()).toBe(false)
        expect(wrapper.find(readMore).exists()).toBe(false)
      }
    })

    it('marks the text with its language, never the button', () => {
      const wrapper = mount(FormattedDescription, {
        props: { text: long, foldable: true },
        attrs: { lang: 'de' },
      })
      expect(wrapper.get('[lang="de"]').find(readMore).exists()).toBe(false)
    })
  })
})
