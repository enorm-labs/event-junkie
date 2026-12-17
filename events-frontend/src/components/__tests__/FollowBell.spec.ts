import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const account = vi.hoisted(() => ({
  prepareCsrf: vi.fn<() => Promise<void>>(),
  setNotify: vi.fn<(kind: string, slug: string, notify: string) => Promise<void>>(),
}))
vi.mock('@/api/account', () => account)

const pushState = vi.hoisted(() => ({ value: 'off' }))
const turnOn = vi.hoisted(() => vi.fn<() => Promise<void>>())
vi.mock('@/composables/usePush', () => ({ usePush: () => ({ state: pushState, turnOn }) }))

const { default: FollowBell } = await import('@/components/FollowBell.vue')

let wrapper: VueWrapper | undefined

beforeEach(() => {
  vi.resetAllMocks()
  account.prepareCsrf.mockResolvedValue()
  account.setNotify.mockResolvedValue()
  turnOn.mockResolvedValue()
  pushState.value = 'on'
})
afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

function mountBell(initially: 'off' | 'instant' = 'off') {
  wrapper = mount(FollowBell, {
    props: { kind: 'artist', slug: 'moderat', name: 'Moderat', initially },
  })
  return wrapper
}

describe('FollowBell', () => {
  it('turns the bell on and off, and says which', async () => {
    const view = mountBell()
    const button = view.find('button')
    expect(button.attributes('aria-pressed')).toBe('false')
    expect(button.attributes('aria-label')).toContain('Moderat')

    await button.trigger('click')
    await flushPromises()
    expect(account.setNotify).toHaveBeenLastCalledWith('artist', 'moderat', 'instant')
    expect(button.attributes('aria-pressed')).toBe('true')

    await button.trigger('click')
    await flushPromises()
    expect(account.setNotify).toHaveBeenLastCalledWith('artist', 'moderat', 'off')
    expect(button.attributes('aria-pressed')).toBe('false')
    expect(view.emitted('change')).toEqual([['instant'], ['off']])
  })

  it('goes back with a message when the BFF refuses', async () => {
    account.setNotify.mockRejectedValue(new Error('offline'))
    const view = mountBell('instant')

    await view.find('button').trigger('click')
    await flushPromises()

    expect(view.find('button').attributes('aria-pressed')).toBe('true')
    expect(view.find('[role="alert"]').exists()).toBe(true)
  })

  it('asks for the permission when rung in a browser without push (#6784)', async () => {
    pushState.value = 'off'
    const view = mountBell()

    await view.find('button').trigger('click')
    // From the click, before any await, or the browser shows no prompt.
    expect(turnOn).toHaveBeenCalledTimes(1)
    expect(account.prepareCsrf).toHaveBeenCalledTimes(1)
    await flushPromises()
    expect(view.emitted('change')).toEqual([['instant']])
  })

  it('keeps the bell on when the visitor refuses the permission', async () => {
    pushState.value = 'off'
    turnOn.mockRejectedValue(new Error('NotAllowedError'))
    const view = mountBell()

    await view.find('button').trigger('click')
    await flushPromises()

    expect(account.setNotify).toHaveBeenLastCalledWith('artist', 'moderat', 'instant')
    expect(view.find('button').attributes('aria-pressed')).toBe('true')
    expect(view.find('[role="alert"]').exists()).toBe(false)
  })

  it.each(['on', 'denied', 'homeScreen', 'unsupported'])(
    'does not ask when push is %s in this browser',
    async (state) => {
      pushState.value = state
      const view = mountBell()

      await view.find('button').trigger('click')
      await flushPromises()

      expect(turnOn).not.toHaveBeenCalled()
    },
  )

  it('does not ask when the bell goes off', async () => {
    pushState.value = 'off'
    const view = mountBell('instant')

    await view.find('button').trigger('click')
    await flushPromises()

    expect(turnOn).not.toHaveBeenCalled()
  })
})
