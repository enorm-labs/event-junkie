import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'

import type { Festival, fetchFestivals } from '@/api/festivals'
import FestivalPicker from '@/components/FestivalPicker.vue'

const api = vi.hoisted(() => ({ fetchFestivals: vi.fn<typeof fetchFestivals>() }))

vi.mock('@/api/festivals', async (original) => ({
  ...(await original<typeof import('@/api/festivals')>()),
  ...api,
}))

function festival(id: number, firstDay: string): Festival {
  return {
    id,
    name: `Festival ${id}`,
    slug: `festival-${id}`,
    url: 'https://festival.example/',
    firstDay,
    lastDay: firstDay,
    noticeDe: 'De.',
    noticeEn: 'En.',
    matchTerms: [],
    createdAt: null,
    updatedAt: null,
    eventCount: 0,
  }
}

async function picker(storedId: number | null, festivals: Festival[] | Error) {
  if (festivals instanceof Error) api.fetchFestivals.mockRejectedValue(festivals)
  else api.fetchFestivals.mockResolvedValue(festivals)
  const wrapper = mount(FestivalPicker, {
    props: { eventDate: '2026-09-12', storedId, modelValue: storedId, failed: true },
  })
  await flushPromises()
  return wrapper
}

afterEach(() => vi.resetAllMocks())

describe('FestivalPicker', () => {
  it('offers the festivals on the date, and the stored one', async () => {
    const wrapper = await picker(2, [festival(1, '2026-09-12'), festival(2, '2026-09-20')])
    const options = wrapper.findAll('option').map((option) => option.text())
    expect(options).toEqual(['None', 'Festival 1', 'Festival 2'])
    expect(wrapper.emitted('update:failed')).toEqual([[false]])
  })

  it('reports a failed read and hides the select', async () => {
    const wrapper = await picker(null, new Error('Festivals are down'))
    expect(wrapper.find('select').exists()).toBe(false)
    expect(wrapper.find('[role="alert"]').text()).toContain('Festivals are down')
    expect(wrapper.emitted('update:failed')).toEqual([[false], [true]])
  })
})
