import { describe, expect, it, vi } from 'vitest'

import { fetchFestivals } from '../festivals'

function pages(total: number, cap = 100) {
  const all = Array.from({ length: total }, (_, i) => ({ id: i + 1, name: `Festival ${i + 1}` }))
  return vi.fn<typeof fetch>(async (input) => {
    const page = Number(new URL(String(input), 'http://localhost').searchParams.get('page'))
    const content = all.slice(page * cap, (page + 1) * cap)
    return new Response(JSON.stringify({ content, totalElements: total }))
  })
}

describe('fetchFestivals', () => {
  it('reads past the 100-item page cap, the latest first day first', async () => {
    const fetchFn = pages(101)

    await expect(fetchFestivals(fetchFn)).resolves.toHaveLength(101)
    expect(fetchFn).toHaveBeenCalledTimes(2)
    expect(String(fetchFn.mock.calls[0]?.[0])).toBe(
      '/api/admin/festivals?page=0&size=100&sort=firstDay,desc',
    )
  })

  it('refuses a listing that ends short of totalElements', async () => {
    const fetchFn = vi.fn<typeof fetch>(
      async () => new Response(JSON.stringify({ content: [], totalElements: 3 })),
    )

    await expect(fetchFestivals(fetchFn)).rejects.toThrow('Read 0 of 3 festivals')
  })
})
