// post-slides.mjs — renders the slides post-slides.py wrote: each HTML file to a 1080 × 1350 JPEG, Instagram's 4:5.
//
// Reads a JSON list of { html, jpg } from the file in argv[2] and resolves Playwright from the frontend's node_modules
// in argv[3]. Prints a JSON list with what does not fit on each slide, so a title that is too long is named.

import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { pathToFileURL } from 'node:url'

const [, , jobsFile, frontend] = process.argv
const { chromium } = createRequire(`${frontend}/package.json`)('@playwright/test')

// The headline takes the largest size its longest line and its neighbours leave room for.
function fit() {
  const big = document.querySelector('.big')
  if (big) {
    const mid = big.parentElement
    let size = Number(big.dataset.max)
    const tooLarge = () => big.scrollWidth > big.clientWidth || mid.scrollHeight > mid.clientHeight
    while (size > 60) {
      big.style.fontSize = `${size}px`
      if (!tooLarge()) break
      size -= 5
    }
  }
  const footer = document.querySelector('footer').getBoundingClientRect()
  const wide = [...document.querySelectorAll('h3, li p, .box, .sub')].filter((el) => el.getBoundingClientRect().right > 1010 || el.scrollWidth > el.clientWidth)
  const problems = wide.map((el) => `too wide: ${el.textContent}`)
  if (footer.bottom > 1290) problems.push('too many lines: shorten the titles or drop an event')
  return problems
}

const browser = await chromium.launch()
try {
  const results = await Promise.all(
    JSON.parse(readFileSync(jobsFile, 'utf8')).map(async ({ html, jpg }) => {
      const page = await browser.newPage({ viewport: { width: 1080, height: 1350 } })
      await page.goto(pathToFileURL(html).href)
      await page.evaluate(() => document.fonts.ready)
      const problems = await page.evaluate(fit)
      const font = await page.evaluate(() => [...document.fonts].some((face) => face.status === 'loaded'))
      if (!font) problems.push('the Geist font did not load')
      await page.screenshot({ path: jpg, type: 'jpeg', quality: 92 })
      return { jpg, problems }
    }),
  )
  console.log(JSON.stringify(results))
} finally {
  await browser.close()
}
