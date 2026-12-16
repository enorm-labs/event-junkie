import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const account = vi.hoisted(() => ({
  prepareCsrf: vi.fn<() => Promise<void>>(),
  fetchCalendarLink: vi.fn<() => Promise<string | null>>(),
  createCalendarLink: vi.fn<() => Promise<string>>(),
  revokeCalendarLink: vi.fn<() => Promise<void>>(),
  calendarLinkPath: vi.fn<(token: string, locale: string) => string>(),
}))
vi.mock('@/api/account', () => account)

const { default: CalendarLinkSettings } = await import('@/components/CalendarLinkSettings.vue')

let wrapper: VueWrapper | undefined

beforeEach(() => {
  vi.resetAllMocks()
  account.prepareCsrf.mockResolvedValue()
  account.fetchCalendarLink.mockResolvedValue(null)
  account.createCalendarLink.mockResolvedValue('secret')
  account.revokeCalendarLink.mockResolvedValue()
  account.calendarLinkPath.mockImplementation(
    (token, locale) => `/api/calendar/rsvps.ics?token=${token}&locale=${locale}`,
  )
})
afterEach(() => {
  wrapper?.unmount()
  wrapper = undefined
})

async function mountSettings() {
  wrapper = mount(CalendarLinkSettings)
  await flushPromises()
  return wrapper
}

function button(view: VueWrapper, label: string) {
  const found = view.findAll('button').find((b) => b.text() === label)
  if (!found) throw new Error(`no button "${label}"`)
  return found
}

describe('CalendarLinkSettings', () => {
  it('offers a link when there is none, and shows the subscribe menu once made', async () => {
    const view = await mountSettings()
    expect(view.find('[data-testid="calendar-subscribe"]').exists()).toBe(false)

    await button(view, 'Create a link').trigger('click')
    await flushPromises()

    expect(account.createCalendarLink).toHaveBeenCalledOnce()
    expect(account.calendarLinkPath).toHaveBeenCalledWith('secret', 'en')
    expect(view.find('[data-testid="calendar-subscribe"]').exists()).toBe(true)
    expect(button(view, 'Make a new link').exists()).toBe(true)
  })

  it('names when an existing link was made, never shows it, and turns it off', async () => {
    account.fetchCalendarLink.mockResolvedValue('2026-12-01T10:00:00Z')
    const view = await mountSettings()

    expect(view.text()).toContain('You made a link on')
    expect(view.find('[data-testid="calendar-subscribe"]').exists()).toBe(false)

    await button(view, 'Turn off').trigger('click')
    await flushPromises()

    expect(account.revokeCalendarLink).toHaveBeenCalledOnce()
    expect(button(view, 'Create a link').exists()).toBe(true)
  })

  it('says so when making a link fails', async () => {
    account.createCalendarLink.mockRejectedValue(new Error('offline'))
    const view = await mountSettings()

    await button(view, 'Create a link').trigger('click')
    await flushPromises()

    expect(view.find('[data-testid="calendar-subscribe"]').exists()).toBe(false)
    expect(view.text()).not.toContain('secret')
    expect(view.findAll('p').length).toBeGreaterThan(1)
  })
})
