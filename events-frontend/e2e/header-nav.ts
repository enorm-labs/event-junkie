import { expect, type Locator, type Page } from '@playwright/test'

/** Tailwind's `md`: below it the section links and GitHub sit in HeaderMenu's sheet (#2291). */
const MD_PX = 768

/**
 * A link from HeaderMenu's sheet: a section, or GitHub (phone only). On a phone-width viewport the burger is opened first, so a
 * test reads the same in every Playwright project.
 */
export async function sectionLink(
  page: Page,
  name: string,
  { nav = 'Main', menu = 'Menu' }: { nav?: string; menu?: string } = {},
): Promise<Locator> {
  const header = page.getByRole('navigation', { name: nav })
  if ((page.viewportSize()?.width ?? MD_PX) < MD_PX) {
    await header.getByRole('button', { name: menu, exact: true }).click()
  }
  return header.getByRole('link', { name, exact: true })
}

/**
 * One option in the header's display settings (#2568): Theme (Light, Dark, System) or Events (Posters, Compact). The same
 * button at every width; the popover is opened first unless it already is.
 */
export async function displaySetting(page: Page, group: string, option: string): Promise<Locator> {
  const popover = page.getByRole('dialog', { name: 'Display settings' })
  if (!(await popover.isVisible())) {
    await page
      .getByRole('navigation', { name: 'Main' })
      .getByRole('button', { name: 'Display settings', exact: true })
      .click()
    // The content mounts a tick after the click; the next call must not read it as closed and click again.
    await expect(popover).toBeVisible()
  }
  return popover.getByRole('group', { name: group, exact: true }).getByRole('button', { name: option, exact: true })
}

/**
 * How many lines the header wordmark's text is set on, for `locator.evaluate`. Counts the text's
 * own line boxes, so the stamp frame's padding and tilt (BRANDING.md §4b) do not read as a wrap
 * the way a height check against the line height did. Self-contained: Playwright serialises it.
 */
export function wordmarkLines(el: Element): number {
  const range = document.createRange()
  range.selectNodeContents(el)
  const centres = [...range.getClientRects()]
    .filter((r) => r.width > 0 && r.height > 0)
    .map((r) => (r.top + r.bottom) / 2)
    .sort((a, b) => a - b)
  // Boxes on one line share a centre, give or take the tilt; a new line starts a full line lower.
  const gap = parseFloat(getComputedStyle(el).fontSize) / 2
  return centres.filter((c, i) => i === 0 || c - centres[i - 1]! > gap).length
}
