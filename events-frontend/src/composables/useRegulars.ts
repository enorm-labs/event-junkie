import { api, unwrap } from '@/api/client'
import type { Regular } from '@/api/types'
import { useAsync } from './useAsync'

/**
 * Loads the acts a promoter keeps booking (`promoter`) or the promoters an act keeps playing for
 * (`artist`), for their detail pages (#7373). Call `run()` to (re)fetch.
 */
export function useRegulars(by: 'promoter' | 'artist', slug: () => string) {
  return useAsync<Regular[]>(
    () => unwrap(api.GET('/api/events/regulars', { params: { query: { [by]: slug() } } })),
    undefined,
    () => `/api/events/regulars?${by}=${slug()}`,
  )
}
