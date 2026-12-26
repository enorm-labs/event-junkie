import { computed, watch } from 'vue'
import { api, unwrap } from '@/api/client'
import type { Regular } from '@/api/types'
import { useAsync } from './useAsync'

/**
 * The acts a promoter or a venue keeps booking, or the promoters or venues (`listed`) an act keeps
 * playing (#7373, #7388), for their detail pages. Loads once the page knows its canonical slug, so a
 * renamed or merged slug asks for the current one. A failure or an empty answer is an empty list,
 * which leaves no trace on the page.
 */
export function useRegulars(
  subject: 'promoter' | 'venue' | 'artist',
  slug: () => string | undefined,
  listed?: 'promoter' | 'venue',
) {
  const query = () => ({ [subject]: slug() ?? '', ...(listed ? { with: listed } : {}) })
  const { data, run } = useAsync<Regular[]>(
    () => unwrap(api.GET('/api/events/regulars', { params: { query: query() } })),
    undefined,
    () => `/api/events/regulars?${new URLSearchParams(query())}`,
  )
  watch(
    slug,
    (current) => {
      if (current) void run()
    },
    { immediate: true },
  )
  return computed(() => (Array.isArray(data.value) ? data.value : []))
}
