import AxeBuilder from '@axe-core/playwright'
import { expect, type Page } from './test'

/** The conformance target. `best-practice` is deliberately excluded: useful, but not the bar. */
const TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']

/** axe's own result type, derived rather than imported: `axe-core` is only a transitive dependency. */
type ScanResults = Awaited<ReturnType<AxeBuilder['analyze']>>

/**
 * An axe scan with no rules chosen yet. The Vite dev server injects the `vite-plugin-vue-devtools`
 * panel, whose button carries an ARIA attribute axe rejects. Not our markup and not in a build.
 */
export function newScan(page: Page): AxeBuilder {
  return new AxeBuilder({ page }).exclude('#__vue-devtools-container__')
}

/** The WCAG 2.1 AA scan every gate runs (docs/LEGAL.md §12). */
export function buildScan(page: Page): AxeBuilder {
  return newScan(page).withTags(TAGS)
}

/**
 * Buttons carry `transition-all`, so one just pressed is mid-fade between its two colours for a
 * moment, and axe measures that intermediate value.
 */
export async function transitionsSettled(page: Page) {
  await page.waitForFunction(() => document.getAnimations().length === 0)
}

/** Names the rules and elements in the failure message; a bare count is unactionable. */
export function expectNoViolations(results: ScanResults) {
  expect(
    results.violations.map((v) => ({
      rule: v.id,
      impact: v.impact,
      help: v.help,
      nodes: v.nodes.map((n) => n.target.join(' ')),
    })),
  ).toEqual([])
}
