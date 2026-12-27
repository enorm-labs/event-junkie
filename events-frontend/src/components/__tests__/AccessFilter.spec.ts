import { afterEach, describe, expect, it } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import AccessFilter, { type WheelchairChoice } from '@/components/AccessFilter.vue'

const options = [
  { value: 'lift', label: 'Lift' },
  { value: 'accessible-toilet', label: 'Accessible toilet' },
]

/** The input whose label starts with `label`; a count may follow it. */
function input(label: string): HTMLInputElement {
  const found = [...document.body.querySelectorAll('label')].find((it) =>
    new RegExp(`^${label}(\\s+\\d+)?$`).test(it.textContent?.trim() ?? ''),
  )
  if (!found) throw new Error(`no input labelled ${label}`)
  return found.querySelector('input') as HTMLInputElement
}

function lastChange(wrapper: VueWrapper): unknown {
  const events = wrapper.emitted('change') ?? []
  return events[events.length - 1]
}

function countOf(label: string): string | undefined {
  return input(label).parentElement?.querySelector('span')?.textContent?.trim()
}

describe('AccessFilter', () => {
  let wrapper: VueWrapper

  afterEach(() => {
    wrapper.unmount()
  })

  async function open(props: {
    selected?: string[]
    wheelchair?: WheelchairChoice
    counts?: Record<string, number>
  }) {
    wrapper = mount(AccessFilter, {
      attachTo: document.body,
      props: { options, selected: [], ...props },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
  }

  it('names the choice on its trigger, counting the wheelchair level as one filter', async () => {
    await open({})
    const trigger = wrapper.get('button')
    expect(trigger.text()).toBe('Any access')
    expect(trigger.attributes('aria-label')).toBe('Filter by access: Any access')

    await wrapper.setProps({ wheelchair: 'partial' })
    expect(trigger.text()).toBe('At least partly')

    await wrapper.setProps({ selected: ['lift'] })
    expect(trigger.text()).toBe('2 access filters')
  })

  it('counts "at least partly" as the step-free and the partly accessible venues together', async () => {
    await open({
      counts: { 'wheelchair-accessible': 4, 'partly-wheelchair-accessible': 3, lift: 2 },
    })

    expect(countOf('Step-free')).toBe('4')
    expect(countOf('At least partly')).toBe('7')
    expect(countOf('Lift')).toBe('2')
    expect(input('Accessible toilet').disabled).toBe(true)
  })

  it('emits the level with the ticked tags, and the tags with the level', async () => {
    await open({ selected: ['lift'] })

    input('Step-free').click()
    expect(lastChange(wrapper)).toEqual([{ wheelchair: 'full', tags: ['lift'] }])

    await wrapper.setProps({ wheelchair: 'full' })
    input('Accessible toilet').click()
    expect(lastChange(wrapper)).toEqual([
      { wheelchair: 'full', tags: ['lift', 'accessible-toilet'] },
    ])
  })

  it('clears the level and the tags together', async () => {
    await open({ selected: ['lift'], wheelchair: 'partial' })

    const clear = [...document.body.querySelectorAll('button')].find(
      (button) => button.textContent?.trim() === 'Clear access',
    )
    clear?.click()
    expect(lastChange(wrapper)).toEqual([{ wheelchair: undefined, tags: [] }])
  })
})
