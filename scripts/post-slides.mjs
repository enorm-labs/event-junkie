// post-slides.mjs — renders the slides post-slides.py wrote: each HTML file to a 1080 × 1350 JPEG, Instagram's 4:5,
// or to 1080 × 1920 for a story.
// Instagram keeps a photo 1080 px wide when its ratio is between 1.91:1 and 3:4, so a slide is neither scaled nor
// cropped:
// https://help.instagram.com/1631821640426723/
// A story image is 9:16, as the Graph API recommends under "Story Image Specifications":
// https://developers.facebook.com/docs/instagram-platform/instagram-graph-api/reference/ig-user/media
//
// Reads a JSON list of { html, jpg, height?, limit? } from the file in argv[2], and resolves Playwright from the
// frontend's node_modules in argv[3]. [limit] is the lowest the footer may end. Prints a JSON list with what does not
// fit on each slide, so a title that is too long is named.

import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { pathToFileURL } from 'node:url'

const [, , jobsFile, frontend] = process.argv
const { chromium } = createRequire(`${frontend}/package.json`)('@playwright/test')

// The headline takes the largest size its longest line and its neighbours leave room for.
function fit(limit) {
  const big = document.querySelector('.big[data-max]')
  if (big) {
    const mid = big.parentElement
    let size = Number(big.dataset.max)
    // A centred block that overflows spills upward too, where scrollHeight cannot see it, so the motif is checked by its edge.
    const strip = document.querySelector('.motif')?.getBoundingClientRect()
    const underMotif = () => strip && big.getBoundingClientRect().top < strip.bottom
    const tooLarge = () => big.scrollWidth > big.clientWidth || mid.scrollHeight > mid.clientHeight || underMotif()
    while (size > 60) {
      big.style.fontSize = `${size}px`
      if (!tooLarge()) break
      size -= 5
    }
  }
  const footer = document.querySelector('footer').getBoundingClientRect()
  const wide = [...document.querySelectorAll('h3, li p, .box, .sub')].filter((el) => el.getBoundingClientRect().right > 1010 || el.scrollWidth > el.clientWidth)
  const problems = wide.map((el) => `too wide: ${el.textContent}`)
  if (footer.bottom > limit) problems.push('too many lines: shorten the titles or drop an event')
  const motif = document.querySelector('.motif')?.getBoundingClientRect()
  const meets = (box) => motif && motif.left < box.right && box.left < motif.right && motif.top < box.bottom && box.top < motif.bottom
  if ([...document.querySelectorAll('.big, .sub, footer')].some((el) => meets(el.getBoundingClientRect()))) problems.push('the motif overlaps the text')
  return problems
}

const browser = await chromium.launch()
try {
  const results = await Promise.all(
    JSON.parse(readFileSync(jobsFile, 'utf8')).map(async ({ html, jpg, height = 1350, limit = 1290 }) => {
      const page = await browser.newPage({ viewport: { width: 1080, height } })
      await page.goto(pathToFileURL(html).href)
      await page.evaluate(() => document.fonts.ready)
      const problems = await page.evaluate(fit, limit)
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
