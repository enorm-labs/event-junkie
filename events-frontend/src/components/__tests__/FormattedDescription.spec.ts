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
})
