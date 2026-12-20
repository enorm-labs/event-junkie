import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

import { afterEach, describe, expect, it, vi } from 'vitest'

import { INDEXABLE_PATHS } from '@/lib/seo'
import { TOPIC_SLUGS, topicPath, TOPICS } from '@/lib/topics'
import router from '@/router'

describe('the topic pages', () => {
  it('are the /berlin/ pages of the sitemap, in the same order', () => {
    expect(INDEXABLE_PATHS.filter((path) => path.startsWith('/berlin/'))).toEqual(
      TOPIC_SLUGS.map(topicPath),
    )
  })

  it('each reach their own route, with the topic as its prop', () => {
    const resolved = TOPIC_SLUGS.map(
      (slug) => router.resolve(`/de${topicPath(slug)}`).matched.slice(-1)[0],
    )
    expect(resolved.map((record) => record?.props.default)).toEqual(
      TOPIC_SLUGS.map((topic) => ({ topic })),
    )
  })

  it('have a footer label each, in both languages', () => {
    const labels = ['en', 'de'].map(
      (locale) =>
        JSON.parse(
          readFileSync(resolve(process.cwd(), `src/i18n/messages/${locale}/topic.json`), 'utf8'),
        ) as Record<string, string>,
    )
    const missing = labels.flatMap((messages) =>
      TOPIC_SLUGS.filter((slug) => !messages[TOPICS[slug].key]),
    )
    expect(missing).toEqual([])
  })

  it('send an unknown topic to the locale home, as any path that does not exist', () => {
    expect(router.resolve('/en/berlin/polka').matched.slice(-1)[0]?.path).toBe('/:pathMatch(.*)*')
  })
})

describe('the weekend topic', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it.each([
    ['a Wednesday', '2026-12-16T12:00:00Z', { from: '2026-12-18', to: '2026-12-20' }],
    ['a Sunday', '2026-12-20T12:00:00Z', { from: '2026-12-20', to: '2026-12-20' }],
  ])('is read when the page opens, on %s', (_day, now, range) => {
    vi.useFakeTimers({ now: new Date(now) })
    expect(TOPICS['this-weekend'].filters()).toEqual(range)
  })
})
