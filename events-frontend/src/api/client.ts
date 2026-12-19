import createClient from 'openapi-fetch'

import { type ErrorSubjectKey, i18n } from '@/i18n'
import type { paths } from './schema'

/** The BFF's largest page; a larger `size` is silently capped to it. */
export const MAX_PAGE_SIZE = 100

/** Abort a request that has not responded within this window, so the UI never hangs forever. */
const REQUEST_TIMEOUT_MS = 8000

/**
 * Wraps the global fetch with a per-request timeout, merged with any caller-supplied signal so a
 * future per-request abort still works. A fresh `AbortSignal.timeout` is created on every call —
 * a single shared one would fire once and then abort all subsequent requests. `timeoutMs` is
 * injectable so tests can trigger the timeout without waiting the full production window.
 * WebKit rejects a fetch that `AbortSignal.any` aborted with an `AbortError`, whatever the
 * reason, so a timeout is named here: an abort reads as the caller's own and is not retried.
 */
export async function fetchWithTimeout(
  request: Request,
  timeoutMs = REQUEST_TIMEOUT_MS,
): Promise<Response> {
  const timeout = AbortSignal.timeout(timeoutMs)
  const signal = AbortSignal.any([request.signal, timeout])
  try {
    return await fetch(new Request(request, { signal }))
  } catch (e) {
    if (timeout.aborted && !request.signal.aborted) {
      throw new DOMException('The request timed out.', 'TimeoutError')
    }
    throw e
  }
}

// Single typed client for the public BFF. In dev, Vite proxies `/api` to the Spring Boot
// backend on :8080 (see vite.config.ts); the generated `paths` come from its OpenAPI spec.
export const api = createClient<paths>({ baseUrl: '', fetch: fetchWithTimeout })

/** The account paths sit behind Spring Security, which refuses a write without the CSRF header. */
const ACCOUNT_PATH = /^\/api\/(auth|me)(\/|$)/

/**
 * Copies the `XSRF-TOKEN` cookie into the `X-XSRF-TOKEN` header of a write to an account path
 * (#3887). The cookie exists only once a sign-in or account page has asked `/api/auth/csrf` for it.
 */
export function withCsrfHeader(request: Request): Request {
  if (request.method === 'GET' || !ACCOUNT_PATH.test(new URL(request.url).pathname)) return request
  const token = document.cookie
    .split('; ')
    .find((cookie) => cookie.startsWith('XSRF-TOKEN='))
    ?.slice('XSRF-TOKEN='.length)
  if (token) request.headers.set('X-XSRF-TOKEN', decodeURIComponent(token))
  return request
}

api.use({ onRequest: ({ request }) => withCsrfHeader(request) })

/** Error carrying the HTTP status so callers can distinguish e.g. 404 from other failures. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

interface FetchResult<T> {
  data?: T
  error?: unknown
  response: Response
}

/** Unwraps an openapi-fetch result, returning the body or throwing {@link ApiError} on failure. */
export async function unwrap<T>(request: Promise<FetchResult<T>>): Promise<T> {
  const { data, error, response } = await request
  if (!response.ok || error !== undefined) {
    throw new ApiError(response.status, `Request failed with status ${response.status}`)
  }
  return data as T
}

/**
 * Maps a thrown request failure to a user-facing message about loading `subjectKey`. Transient
 * problems (server errors, rate limiting, timeouts, connectivity) are worth a reload and say so;
 * other failures get a plain message. Callers handle 404 separately via their own `notFound` state.
 *
 * Translates via the global i18n instance rather than `useI18n()` because this runs inside an
 * async `catch`, long after any setup() context has gone.
 */
export function describeError(
  e: unknown,
  subjectKey: ErrorSubjectKey = 'errors.subject.generic',
): string {
  const t = i18n.global.t
  const subject = t(subjectKey)
  if (e instanceof ApiError) {
    if (e.status === 429 || e.status >= 500) return t('errors.serverTrouble', { subject })
    return t('errors.reload', { subject })
  }
  if (e instanceof DOMException && e.name === 'TimeoutError') {
    return t('errors.timeout', { subject })
  }
  return t('errors.connection', { subject })
}
