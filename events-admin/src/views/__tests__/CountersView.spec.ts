import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import CountersView from '@/views/CountersView.vue'
import { json } from '@/lib/__tests__/jsonResponse'

const fetchMock = vi.fn<typeof fetch>()
let shops: unknown[] = []
let daily: unknown[] = []

beforeEach(() => {
  shops = [
    { month: '2026-12-01', shopHost: 'eventim.de', clicks: 12 },
    { month: '2026-11-01', shopHost: 'ra.co', clicks: 5 },
  ]
  daily = [
    { day: '2026-12-08', kind: 'SHARE', count: 4 },
    { day: '2026-12-08', kind: 'SEARCH_NO_RESULT', count: 2 },
    { day: '2026-12-07', kind: 'SEARCH_NO_RESULT', count: 1 },
  ]
  fetchMock.mockImplementation(async (input) => {
    const url = new URL(String(input), 'http://localhost')
    if (url.pathname === '/api/admin/counters/shops') return json(shops)
    if (url.pathname === '/api/admin/counters/daily') return json(daily)
    return json({ detail: `unexpected ${url.pathname}` }, 404)
  })
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  vi.unstubAllGlobals()
  fetchMock.mockReset()
})

async function mountView() {
  const wrapper = mount(CountersView)
  await flushPromises()
  return wrapper
}

const cells = (row: { findAll: (s: string) => { text: () => string }[] }) =>
  row.findAll('td').map((cell) => cell.text())

/** The operator's page of the aggregate counts (#6197). */
describe('CountersView', () => {
  it('lists the clicks per shop and month as the importer orders them', async () => {
    const rows = (await mountView()).findAll('[data-testid="shop-row"]')

    expect(rows.map(cells)).toEqual([
      ['2026-12', 'eventim.de', '12'],
      ['2026-11', 'ra.co', '5'],
    ])
  })

  it('puts the daily kinds in columns, in a fixed order, with 0 for a day without one', async () => {
    const wrapper = await mountView()

    expect(wrapper.findAll('th').map((th) => th.text())).toContain('Searches with no result')
    expect(wrapper.findAll('[data-testid="day-row"]').map(cells)).toEqual([
      ['2026-12-08', '2', '4'],
      ['2026-12-07', '1', '0'],
    ])
    expect(fetchMock).toHaveBeenCalledWith('/api/admin/counters/daily?days=30', expect.anything())
  })

  it('says so on a cluster with nothing counted yet', async () => {
    shops = []
    daily = []
    const wrapper = await mountView()

    expect(wrapper.find('[data-testid="no-shops"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="no-days"]').exists()).toBe(true)
  })

  it('shows a failed load instead of an empty table', async () => {
    fetchMock.mockImplementation(async () => json({ detail: 'down' }, 500))
    const wrapper = await mountView()

    expect(wrapper.findAll('[role="alert"]')).toHaveLength(2)
    expect(wrapper.find('[data-testid="no-shops"]').exists()).toBe(false)
  })
})
