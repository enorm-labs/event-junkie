// post-reel.mjs — records an Instagram reel draft from the public site (#7239): a 9:16 MP4, H.264, 30 fps.
//
//   node scripts/post-reel.mjs techno   the site answers "what techno is on this weekend?", signed out
//   node scripts/post-reel.mjs ad       the 72-hours ad: a type card, Near you, Follow, My Calendar, a push, an end card
//
// Options: --out <dir> (default build/reel), --site <url> (default https://event-junkie.de), --club <slug> (the ad's
// club, else the first of CLUBS with a photo and a later night), --bpm <n> (the tempo of the music the reel gets, so
// the club's glow beats with it; else about 64 a minute).
//
// The page renders at 360 × 640 CSS pixels and 3× density, so each frame is 1080 × 1920. Playwright's recordVideo
// writes CSS pixels only, so frames come from a screenshot loop instead, at about 30 per second, and ffmpeg resamples
// them to a constant 30 fps. The ad's signed-in shots never reach the account API: page.route answers /api/auth and
// /api/me from a made-up account, so no account exists and nothing is written. Every other request reads the live
// site. The file has no sound. Beside it, <name>.cues.json says when each tap, the push and the stamp happen, and
// where the club's glow beats: scripts/post-reel-sound.py places the sounds and the music from it (#7239).

import { spawn } from 'node:child_process'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const FPS = 30
const VIEWPORT = { width: 360, height: 640 }
const SCALE = 3
// Görlitzer Park: Kreuzberg, with clubs inside 2 km.
const HERE = { latitude: 52.4966, longitude: 13.4373 }
// The clubs the ad may show, in order of preference (the operator's list, 2026-12-23).
const CLUBS = ['tresor', 'berghain-panorama-bar', 'renate', 'sisyphos', 'about-blank', 'kater', 'ohm', 'golden-gate']
const ACCOUNT = { email: 'reel@example.de', locale: 'en', createdAt: '2026-10-24T10:00:00Z' }

const USAGE = `usage: node scripts/post-reel.mjs <techno|ad> [--out <dir>] [--site <url>] [--club <slug>] [--bpm <n>]

Records a reel draft from the public site and writes <out>/<scenario>-<date>.mp4, 1080 × 1920, H.264, 30 fps, with no
sound, and <out>/<scenario>-<date>.cues.json for scripts/post-reel-sound.py.
Needs ffmpeg on PATH and events-frontend/node_modules (npm ci there).`

function parse(argv) {
  if (argv.includes('--help') || argv.includes('-h')) {
    console.log(USAGE)
    process.exit(0)
  }
  const option = (name, fallback) => {
    const at = argv.indexOf(name)
    return at === -1 ? fallback : argv.splice(at, 2)[1]
  }
  const out = resolve(option('--out', join(REPO, 'build/reel')))
  const site = option('--site', 'https://event-junkie.de').replace(/\/$/, '')
  const club = option('--club', undefined)
  const bpm = Number(option('--bpm', '0'))
  const [scenario] = argv
  if (!['techno', 'ad'].includes(scenario) || !(bpm === 0 || (bpm >= 60 && bpm <= 200))) {
    console.error(USAGE)
    process.exit(2)
  }
  return { scenario, out, site, club, bpm }
}

/** The glow's beat in seconds: one a beat, or one every second beat from 180 a minute, so it flashes less than 3 times a second. */
const glowBeat = (bpm) => (bpm ? (60 / bpm) * (Math.floor(bpm / 180) + 1) : 0.94)

const pause = (ms) => new Promise((done) => setTimeout(done, ms))

// The cues of the shot being filmed: { type, t } with t from performance.now(), and what else the sound needs.
let cues = []
const cue = (type, extra = {}) => cues.push({ type, t: performance.now(), ...extra })

/** Screenshots of [page] while [action] runs, as { t, jpeg }; the last frame is held to the end. */
async function film(page, action) {
  const frames = []
  cues = []
  let running = true
  let first
  const firstIn = new Promise((done) => (first = done))
  const loop = (async () => {
    while (running) {
      // Stamped when asked for: the browser paints it then, and encoding the JPEG takes most of the call.
      const t = performance.now()
      const jpeg = await page.screenshot({ type: 'jpeg', quality: 90 })
      frames.push({ t, jpeg })
      first()
    }
  })()
  // The first screenshot takes up to a second. The shot starts once it is in, so no tick shows a frame from its future.
  await firstIn
  const start = performance.now()
  try {
    await action()
    await untilRead()
    await pause(400)
  } finally {
    running = false
    await loop
  }
  return { frames, start, end: performance.now(), cues }
}

/** One shot as an MP4 segment at a constant frame rate: each tick shows the latest frame taken by then. */
async function encode({ frames, start, end }, file) {
  const ffmpeg = spawn(
    'ffmpeg',
    ['-v', 'error', '-y', '-f', 'image2pipe', '-c:v', 'mjpeg', '-framerate', `${FPS}`, '-i', '-'].concat(
      ['-c:v', 'libx264', '-preset', 'medium', '-crf', '18', '-vf', 'scale=out_range=tv,format=yuv420p', '-color_range', 'tv', '-r', `${FPS}`, file],
    ),
    { stdio: ['pipe', 'inherit', 'inherit'] },
  )
  const done = new Promise((ok, fail) =>
    ffmpeg.on('exit', (code) => (code === 0 ? ok() : fail(new Error(`ffmpeg exited ${code} on ${file}`)))),
  )
  const ticks = Math.round(((end - start) / 1000) * FPS)
  let at = 0
  for (let tick = 0; tick < ticks; tick++) {
    const time = start + (tick * 1000) / FPS
    while (at + 1 < frames.length && frames[at + 1].t <= time) at++
    if (!ffmpeg.stdin.write(frames[at].jpeg)) await new Promise((ok) => ffmpeg.stdin.once('drain', ok))
  }
  ffmpeg.stdin.end()
  await done
  return ticks / FPS
}

async function join_(segments, file) {
  const list = join(dirname(file), 'segments.txt')
  writeFileSync(list, segments.map((s) => `file '${s}'`).join('\n'))
  const ffmpeg = spawn(
    'ffmpeg',
    ['-v', 'error', '-y', '-f', 'concat', '-safe', '0', '-i', list, '-c', 'copy', '-movflags', '+faststart', file],
    { stdio: 'inherit' },
  )
  await new Promise((ok, fail) => ffmpeg.on('exit', (code) => (code === 0 ? ok() : fail(new Error(`concat exited ${code}`)))))
}

/** A tap at a human pace: the finger hovers, the dot shows, the page answers. */
async function tap(locator, after = 700) {
  // A smooth scroll, as a thumb would; scrollIntoViewIfNeeded jumps.
  await locator.evaluate((el) => el.scrollIntoView({ behavior: 'smooth', block: 'nearest' }))
  await pause(550)
  cue('tap')
  await locator.tap()
  await pause(after)
}

async function scroll(page, pixels, steps = 12) {
  for (let i = 0; i < steps; i++) {
    await page.mouse.wheel(0, pixels / steps)
    await pause(45)
  }
}

// A subtitle stays up for at least 0.9 s plus 65 ms a character, a slow reader's pace; a shot does not end before.
const readTime = (text) => 900 + text.length * 65
let shown = { at: 0, text: '' }
async function untilRead() {
  await pause(Math.max(0, shown.at + readTime(shown.text) - performance.now()))
}

async function say(page, text, options) {
  if (!text) await untilRead()
  await page.evaluate(([t, o]) => window.__reel.say(t, o), [text, options ?? {}])
  shown = { at: performance.now(), text }
}

async function api(site, path) {
  const response = await fetch(`${site}${path}`, { headers: { 'user-agent': 'event-junkie-reel' } })
  if (!response.ok) throw new Error(`${path}: ${response.status}`)
  return response.json()
}

const berlinDay = (offset = 0) =>
  new Date(Date.now() + offset * 86_400_000).toLocaleDateString('sv-SE', { timeZone: 'Europe/Berlin' })

/** The ad's real data: a club to follow with a later night to announce, and three nights in the next 72 hours. */
async function pickAdData(site, only) {
  const soon = (await api(site, `/api/events?family=electronic&from=${berlinDay()}&to=${berlinDay(3)}&size=200`)).content
  const inClubs = soon.filter((e) => CLUBS.includes(e.venue.slug) && !e.soldOut)
  // The club has a night after the 72 hours, for the push; one with a photo on its page first.
  const candidates = []
  for (const slug of only ? [only] : CLUBS) {
    const venue = await api(site, `/api/venues/${slug}`)
    const later = (await api(site, `/api/events?venue=${slug}&from=${berlinDay(4)}&size=6`)).content
    if (later.length) candidates.push({ venue, later })
  }
  const pick = candidates.find((c) => c.venue.imageUrl) ?? candidates[0]
  if (!pick) throw new Error(`no club of ${only ?? CLUBS.join(', ')} lists a night after the next 72 hours`)
  const nights = []
  for (const event of [...inClubs.filter((e) => e.venue.slug === pick.venue.slug), ...inClubs, ...soon]) {
    if (nights.length < 3 && !nights.some((n) => n.venue.slug === event.venue.slug)) nights.push(event)
  }
  if (nights.length < 3) throw new Error(`only ${nights.length} electronic nights in the next 72 hours`)
  return { nights, club: pick.venue, later: pick.later }
}

/** Answers the account API for the made-up account; [state] holds what the shots change. */
async function signIn(context, site, state) {
  await context.addCookies([{ name: 'XSRF-TOKEN', value: 'reel', url: site }])
  const page1 = (content) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 })
  await context.route(/\/api\/(auth|me)(\/|$|\?)/, (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const json = (body) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
    if (request.method() !== 'GET') {
      if (path === `/api/me/follows/venue/${state.club.slug}`) state.following = request.method() === 'PUT'
      return route.fulfill({ status: 204 })
    }
    if (path === '/api/auth/session') return json({ account: ACCOUNT })
    if (path === '/api/auth/csrf') return route.fulfill({ status: 204 })
    if (path === '/api/me') return json(ACCOUNT)
    if (path === '/api/me/notifications/unread-count') return json({ count: 0 })
    if (path === `/api/me/follows/venue/${state.club.slug}`) return json({ following: state.following, notify: 'instant' })
    if (path.startsWith('/api/me/follows/')) return json({ following: false })
    if (path === '/api/me/rsvps') return json(Object.fromEntries(state.nights.map((n) => [n.slug, 'going'])))
    if (path === '/api/me/rsvps/upcoming' || path === '/api/me/rsvps/calendar') return json(page1(state.nights))
    if (path === '/api/me/rsvps/past') return json(page1([]))
    if (path === '/api/me/follows') {
      return json(state.following ? [{ kind: 'venue', slug: state.club.slug, name: state.club.name, notify: 'instant' }] : [])
    }
    if (path === '/api/me/following') return json(page1(state.following ? state.later : []))
    if (path === '/api/me/following/today') return json([])
    if (path === '/api/me/push') return json({ publicKey: null })
    if (['/api/me/watches', '/api/me/series', '/api/me/searches'].includes(path)) return json([])
    console.error(`  account mock: no answer for GET ${path}, sending []`)
    return json([])
  })
}

async function newPage(browser, options = {}) {
  const context = await browser.newContext({
    viewport: VIEWPORT,
    deviceScaleFactor: SCALE,
    isMobile: true,
    hasTouch: true,
    locale: 'en-GB',
    timezoneId: 'Europe/Berlin',
    colorScheme: 'light',
    // The site's CSP would refuse the overlay's style; this browser records only.
    bypassCSP: true,
    ...options,
  })
  await context.addInitScript({ path: join(REPO, 'scripts/post-reel-overlay.js') })
  // The compact list shows no posters: a poster or a photo of a person is not ours to put in an ad.
  await context.addInitScript(() => localStorage.setItem('view', 'compact'))
  return { context, page: await context.newPage() }
}

async function settle(page) {
  await page.waitForLoadState('networkidle').catch(() => {})
  await page.evaluate(() => document.fonts.ready)
  await pause(300)
}

const cardUrl = (part, beat) => `${pathToFileURL(join(REPO, 'scripts/post-reel-card.html')).href}?beat=${beat}#${part}`

// When a card's sound happens, in seconds after its animation starts: post-reel-card.html has the same delays.
const CARD_CUES = { intro: [['slam', 2.42]], end: [['stamp', 0.494]] }

/** A card of post-reel-card.html, its animation started with the filming. */
async function card(browser, part, ms, subtitle, beat = glowBeat(0)) {
  const { context, page } = await newPage(browser)
  await page.goto(cardUrl(part, beat))
  await settle(page)
  const shot = await film(page, async () => {
    await page.evaluate(() => document.body.classList.add('go'))
    const go = performance.now()
    for (const [type, after] of CARD_CUES[part] ?? []) cues.push({ type, t: go + after * 1000 })
    if (part === 'dark') cues.push({ type: 'glow', t: go, beat })
    if (subtitle) {
      await pause(500)
      await say(page, subtitle, { white: true, top: '62%' })
    }
    await pause(ms)
  })
  await context.close()
  return shot
}

async function techno(browser, site) {
  const { context, page } = await newPage(browser)
  await page.goto(`${site}/en/events`)
  await settle(page)
  const shot = await film(page, async () => {
    await say(page, 'Techno this weekend?', { top: '70%' })
    await pause(1400)
    await tap(page.getByRole('button', { name: 'This weekend', exact: true }), 900)
    await say(page, '')
    await tap(page.getByRole('button', { name: 'Filters', exact: true }), 700)
    await tap(page.getByRole('button', { name: /^Filter by genre/ }), 600)
    await tap(page.getByRole('checkbox', { name: 'Electronic' }), 500)
    await tap(page.getByRole('button', { name: 'Done' }), 600)
    await tap(page.getByRole('button', { name: /^Filter by style/ }), 600)
    await tap(page.getByRole('checkbox', { name: 'Techno', exact: true }), 500)
    await tap(page.getByRole('button', { name: 'Done' }), 600)
    await tap(page.getByRole('dialog', { name: 'Filters' }).getByRole('button', { name: /^Show \d+ events?$/ }), 1400)
    await scroll(page, 900, 30)
    await pause(900)
    await scroll(page, 1100, 30)
    await pause(1500)
  })
  await context.close()
  return [shot]
}

async function ad(browser, site, club, bpm) {
  const data = await pickAdData(site, club)
  console.error(`  club: ${data.club.name} · nights: ${data.nights.map((n) => n.slug).join(', ')}`)
  const state = { ...data, following: false }
  const shots = []

  // The words come in over 2 s, then 72 HOURS lands; the rest gives a slow reader time.
  shots.push(await card(browser, 'intro', 4800))

  const map = await newPage(browser, { geolocation: HERE, permissions: ['geolocation'] })
  await map.page.goto(`${site}/en/map`)
  await settle(map.page)
  shots.push(
    await film(map.page, async () => {
      await say(map.page, 'Hour 1: find something near you.')
      await pause(900)
      await tap(map.page.getByRole('button', { name: 'Use my location' }), 1600)
      await say(map.page, '')
      await scroll(map.page, 500, 20)
      await pause(1300)
    }),
  )
  // Hour 2: the club's night and how to get there; the U-Bahn is a nod to the meme, which is set in one.
  const night = state.nights.find((n) => n.venue.slug === state.club.slug) ?? state.later[0]
  const stops = (await api(site, `/api/events/${night.slug}`)).nearbyStops ?? []
  const line = stops.flatMap((stop) => stop.lines ?? []).find((l) => /^U\d/.test(l))
  await map.page.goto(`${site}/en/events/${night.slug}`)
  await settle(map.page)
  shots.push(
    await film(map.page, async () => {
      await say(map.page, line ? `Hour 2: take the ${line}. Everyone does.` : 'Hour 2: get there.', { top: '16%' })
      await pause(700)
      const stopsList = map.page.getByTestId('nearby-stops')
      await stopsList.evaluate((el) => el.scrollIntoView({ behavior: 'smooth', block: 'center' }))
      await pause(900)
      cue('tap')
      await stopsList.locator('li').first().tap()
      await pause(1200)
    }),
  )
  await map.context.close()
  shots.push(await card(browser, 'dark', 1200, 'Hours 3 to 13: no photos on the dancefloor. You know the rules.', glowBeat(bpm)))

  const account = await newPage(browser)
  await signIn(account.context, site, state)
  await account.page.goto(`${site}/en/venues/${state.club.slug}`)
  await settle(account.page)
  shots.push(
    await film(account.page, async () => {
      await say(account.page, 'Hour 14: follow the club. You won’t remember its name later.', { top: '74%' })
      await pause(1200)
      await tap(account.page.getByRole('button', { name: 'Follow', exact: true }), 1800)
    }),
  )
  await account.page.goto(`${site}/en/my-calendar`)
  await settle(account.page)
  shots.push(
    await film(account.page, async () => {
      await say(account.page, 'Hour 30: plan hours 31 to 72.')
      await pause(2800)
    }),
  )
  await account.page.goto(`${site}/en/following`)
  await settle(account.page)
  const next = state.later[0]
  const when = new Date(`${next.eventDate}T12:00:00`).toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', month: 'short' })
  shots.push(
    await film(account.page, async () => {
      await say(account.page, 'Hour 71: your phone says it’s not over.')
      await pause(900)
      cue('push')
      await account.page.evaluate(([t, b]) => window.__reel.push(t, b), [state.club.name, `New: ${next.title} · ${when}`])
      await pause(2600)
    }),
  )
  await account.context.close()

  shots.push(await card(browser, 'end', 5600))
  return shots
}

/** Each cue's time in the joined file, in seconds: the shots play one after the other, each from its start. */
function timeline(shots, lengths) {
  const out = []
  let offset = 0
  for (const [i, shot] of shots.entries()) {
    for (const { type, t, ...extra } of shot.cues ?? []) {
      const at = offset + (t - shot.start) / 1000
      if (at >= offset && at < offset + lengths[i]) out.push({ type, at: Math.round(at * 1000) / 1000, ...extra })
    }
    offset += lengths[i]
  }
  const ms = (seconds) => Math.round(seconds * 1000) / 1000
  return { duration: ms(offset), shots: lengths.map(ms), cues: out }
}

const { scenario, out, site, club, bpm } = parse(process.argv.slice(2))
const { chromium } = createRequire(join(REPO, 'events-frontend/package.json'))('@playwright/test')
// The full Chromium, not the headless shell: the map needs WebGL.
const browser = await chromium.launch({ channel: 'chromium' })
const work = join(out, `${scenario}-segments`)
rmSync(work, { recursive: true, force: true })
mkdirSync(work, { recursive: true })
try {
  const shots = await (scenario === 'techno' ? techno : ad)(browser, site, club, bpm)
  const segments = []
  const lengths = []
  for (const [i, shot] of shots.entries()) {
    const file = join(work, `${i}.mp4`)
    lengths.push(await encode(shot, file))
    segments.push(file)
  }
  const file = join(out, `${scenario}-${berlinDay()}.mp4`)
  await join_(segments, file)
  writeFileSync(file.replace(/\.mp4$/, '.cues.json'), `${JSON.stringify({ bpm: bpm || null, ...timeline(shots, lengths) }, null, 2)}\n`)
  console.log(file)
} finally {
  await browser.close()
}
