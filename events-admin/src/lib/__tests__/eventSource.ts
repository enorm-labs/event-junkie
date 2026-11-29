import type { EventSource } from '@/api/eventSources'

/** A source as the admin API answers it, idle and enabled, every nullable field null. */
export function eventSource(overrides: Partial<EventSource> = {}): EventSource {
  return {
    id: 1,
    venueId: 1,
    slug: 'lido',
    name: 'Lido',
    url: 'https://example.org',
    sourceType: 'LIDO',
    enabled: true,
    importIntervalMinutes: 1440,
    status: 'SUCCESS',
    lastImportAt: null,
    lastSuccessAt: null,
    robotsAllowed: null,
    robotsCheckedAt: null,
    robotsTxtUrl: null,
    descriptionLicence: null,
    imageLicence: null,
    translationLicence: null,
    licenceReviewedAt: null,
    licenceSourceUrl: null,
    licenceNote: null,
    lastEventCount: null,
    lastError: null,
    lastFailureReason: null,
    flaggedAt: null,
    flagReason: null,
    retryCount: 0,
    maxRetries: 3,
    ...overrides,
  }
}
