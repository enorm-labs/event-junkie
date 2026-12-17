import { afterEach, describe, expect, it, vi } from 'vitest'

import { mount } from '@vue/test-utils'
import CalendarSubscribeMenu from '@/components/CalendarSubscribeMenu.vue'

const ANDROID =
  'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36'
const MAC =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_2) AppleWebKit/605.1.15 Version/18.2 Safari/605.1.15'

// The menu's portal and open state are reka-ui's; here the items render in place.
const stubs = {
  DropdownMenu: { template: '<div><slot /></div>' },
  DropdownMenuTrigger: { template: '<div><slot /></div>' },
  DropdownMenuContent: { template: '<div role="menu"><slot /></div>' },
  DropdownMenuItem: { template: '<div role="menuitem"><slot /></div>' },
}

function mountMenu(userAgent: string) {
  vi.stubGlobal('navigator', { userAgent })
  return mount(CalendarSubscribeMenu, {
    props: { path: '/calendar.ics?locale=en', name: 'Event Junkie', description: 'All events' },
    global: { stubs },
  })
}

describe('CalendarSubscribeMenu', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('offers the calendar app and no Android hint elsewhere', () => {
    const menu = mountMenu(MAC)

    expect(menu.find('a[href^="webcal:"]').exists()).toBe(true)
    expect(menu.find('[data-testid="calendar-android-hint"]').exists()).toBe(false)
  })

  it('leaves out the webcal link on Android, which opens none, and says where to add the address', () => {
    const menu = mountMenu(ANDROID)

    expect(menu.find('a[href^="webcal:"]').exists()).toBe(false)
    expect(menu.text()).toContain('Copy calendar address')
    expect(menu.get('[data-testid="calendar-android-hint"]').text()).toContain('From URL')
  })
})
