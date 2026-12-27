import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import AboutDe from '@/views/AboutView.de.md'
import AboutEn from '@/views/AboutView.en.md'

const page = (locale: 'en' | 'de') =>
  readFileSync(resolve(__dirname, `../AboutView.${locale}.md`), 'utf8')

const tocTargets = (source: string) =>
  [...source.matchAll(/:to="\{ hash: '#([\w-]+)' \}"/g)].map((match) => match[1])

const sectionIds = (source: string) =>
  [...source.matchAll(/<section id="([\w-]+)"/g)].map((match) => match[1])

describe('About page table of contents', () => {
  it.each(['en', 'de'] as const)('links every section of the %s page, in page order', (locale) => {
    const source = page(locale)

    expect(tocTargets(source)).toEqual(sectionIds(source))
    expect(sectionIds(source)).toHaveLength(8)
  })

  it('uses the same anchors in both languages, so a link works whichever locale opens it', () => {
    expect(sectionIds(page('de'))).toEqual(sectionIds(page('en')))
  })

  it.each([
    ['en', AboutEn],
    ['de', AboutDe],
  ] as const)(
    'marks no %s link as the current page, though each shares the path (#7469)',
    async (locale, view) => {
      const router = createRouter({
        history: createMemoryHistory(),
        routes: [{ path: '/:locale(en|de)/about', component: view }],
      })
      await router.push(`/${locale}/about`)
      const wrapper = mount(view as never, { global: { plugins: [router] } })
      await flushPromises()

      expect(wrapper.findAll('[data-testid="about-toc"] a')).toHaveLength(8)
      expect(wrapper.findAll('[aria-current]').map((link) => link.attributes('href'))).toEqual([])
    },
  )
})
