import { expect, test } from '../test'

/**
 * The response headers Traefik's middlewares add (#846, #286). They exist only in a deployment: the
 * preview server `CI=1` starts copies the CSP from `scripts/csp.ts` and nothing else, so a middleware
 * that stopped rendering would pass every other suite here.
 *
 * k3d runs `reportOnly: false` and `noindex: true`, the same values the DAST scan needs (#1421).
 */

test('the enforcing CSP is served, and not the report-only one', async ({ page }) => {
  const response = await page.goto('/')
  const headers = response!.headers()

  // Report-only collects violations and blocks nothing. Shipping it by accident is the failure this
  // asserts against, and the two headers are one word apart.
  expect(headers['content-security-policy-report-only']).toBeUndefined()
  const policy = headers['content-security-policy']
  expect(policy).toBeDefined()

  // The directives that decide whether the bundle runs at all.
  expect(policy).toContain("default-src 'self'")
  expect(policy).toContain("object-src 'none'")
  expect(policy).toContain("frame-ancestors 'none'")
  // The inline theme script is allowed by hash, never by `unsafe-inline` (#846).
  expect(policy).toMatch(/script-src 'self' 'sha256-[A-Za-z0-9+/=]+'/)
  expect(policy).not.toContain('unsafe-inline')
  // No raw string at a DOM sink, and no policy but the three the site makes (#4955).
  expect(policy).toContain("require-trusted-types-for 'script'")
  expect(policy).toContain('trusted-types vue json-ld push-sw default')
})

test('the other security headers are on the response', async ({ page }) => {
  const headers = (await page.goto('/'))!.headers()

  expect(headers['x-frame-options']).toBe('DENY')
  expect(headers['x-content-type-options']).toBe('nosniff')
  expect(headers['referrer-policy']).toBe('strict-origin-when-cross-origin')
  expect(headers['permissions-policy']).toContain('camera=()')
  // The map's "near me" asks for the position, and only this origin may (#358).
  expect(headers['permissions-policy']).toContain('geolocation=(self)')
})

test('this environment tells crawlers to stay away, by header and by robots.txt', async ({
  page,
  request,
}) => {
  // k3d stands in for every non-production environment here: `ingress.noindex` renders the header,
  // the disallow-all robots.txt and an empty sitemap, and all three have to agree (#286).
  const headers = (await page.goto('/'))!.headers()
  expect(headers['x-robots-tag']).toContain('noindex')

  const robots = await request.get('/robots.txt')
  expect(robots.status()).toBe(200)
  const body = await robots.text()
  expect(body).toContain('Disallow: /')
  // The image's copy disallows the AI training crawlers too, so only its production `Sitemap:`
  // tells it apart (#2642).
  expect(body).not.toContain('Sitemap:')
})

test('the CSRF cookie is readable by the bundle and nothing else', async ({ request }) => {
  // The SPA copies `XSRF-TOKEN` into the `X-XSRF-TOKEN` header, so it cannot be HttpOnly; Strict and
  // Secure keep it to this origin.
  const response = await request.get('/api/auth/csrf')
  expect(response.status()).toBe(204)
  const cookie = response
    .headersArray()
    .find((h) => h.name.toLowerCase() === 'set-cookie' && h.value.startsWith('XSRF-TOKEN='))
  expect(cookie, 'GET /api/auth/csrf sets XSRF-TOKEN').toBeDefined()
  const attributes = cookie!.value.toLowerCase()
  expect(attributes).toContain('path=/')
  expect(attributes).toContain('secure')
  expect(attributes).toContain('samesite=strict')
  expect(attributes).not.toContain('httponly')
})

test('the account routes signed out answer, and no cache may keep the answer', async ({
  request,
}) => {
  // `CacheControlFilter` (ADR-053): a shared cache in front of Traefik must never store an account answer.
  const me = await request.get('/api/me')
  expect(me.status()).toBe(401)
  expect(me.headers()['cache-control']).toBe('private, no-store')

  const session = await request.get('/api/auth/session')
  expect(session.status()).toBe(200)
  expect(session.headers()['cache-control']).toBe('private, no-store')
  expect((await session.json()).account).toBeNull()
})
