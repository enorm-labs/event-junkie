-- Two signed-in accounts on top of `events.sql` (#4102), so a suite that runs against a deployed BFF can
-- reach `/api/me/*` without a sign-in mail. Load it after `events.sql`: the follows and RSVPs name its rows.
-- The consumers are those of `events.sql`, and `AccountFixtureTest` reads every row back through the API.
--
-- **The session tokens are fixed and public.** A cookie `__Host-ej_session=<token>` signs in as the
-- account, because the table holds only the SHA-256 of the token (`SecretTokens.kt`), and the fixture
-- hashes a known value. That is harmless on a compose or k3d database and a back door anywhere else:
-- **never load this file into staging or production.** The addresses are `example.de`, so no mail
-- reaches anyone. `fixtures/accounts.json` carries the tokens and ids for the clients; keep both in step.
--
-- CSRF needs no row: the BFF compares the `XSRF-TOKEN` cookie with the `X-XSRF-TOKEN` header, so a
-- client sends any value in both.
--
-- Two accounts and not one, so a scan can try one account's ids with the other's cookie (#4105).
-- Bob holds one row of every kind an id or an endpoint addresses, for `scripts/account-isolation.sh`. Ada holds the
-- notifications that need a second page.

-- Bob has "Reminders on the day" off (#4253), so a client reads both values of the switch. Bob may report problems
-- (#4399) and the operator withdrew it from Ada (#5604), for the same reason.
INSERT INTO accounts.account (id, email, locale, reminder_push, can_report)
VALUES ('ada00000-0000-4000-8000-000000000001', 'ada@example.de', 'de', true, false),
       ('b0b00000-0000-4000-8000-000000000002', 'bob@example.de', 'en', false, true);

INSERT INTO accounts.session (token_hash, account_id, expires_at)
SELECT encode(sha256(convert_to(t.token, 'UTF8')), 'hex'), t.account_id::uuid, now() + interval '30 days'
FROM (VALUES ('fixture-session-ada', 'ada00000-0000-4000-8000-000000000001'),
             ('fixture-session-bob', 'b0b00000-0000-4000-8000-000000000002')) AS t(token, account_id);

INSERT INTO accounts.follow (account_id, kind, entity_id, notify)
SELECT 'ada00000-0000-4000-8000-000000000001'::uuid, 'venue', id, 'instant' FROM events.venue WHERE slug = 'kesselhaus-nord'
UNION ALL
SELECT 'ada00000-0000-4000-8000-000000000001'::uuid, 'artist', id, 'off' FROM events.artist WHERE slug = 'mobius-trio'
UNION ALL
SELECT 'ada00000-0000-4000-8000-000000000001'::uuid, 'promoter', id, 'off' FROM events.promoter WHERE slug = 'nachtschicht-kollektiv'
UNION ALL
SELECT 'b0b00000-0000-4000-8000-000000000002'::uuid, 'venue', id, 'off' FROM events.venue WHERE slug = 'hinterhof-bar';

-- Stored as `SavedSearchQuery.normalise` leaves it: keys sorted.
INSERT INTO accounts.follow (id, account_id, kind, query, name)
VALUES ('ada00000-0000-4000-8000-000000000011', 'ada00000-0000-4000-8000-000000000001', 'search', 'q=techno&when=weekend', 'Techno am Wochenende'),
       ('b0b00000-0000-4000-8000-000000000012', 'b0b00000-0000-4000-8000-000000000002', 'search', 'q=jazz', 'Jazz');

-- A watch (#5214): an act followed by its MusicBrainz id before it has an artist row. The id is made up.
INSERT INTO accounts.follow (account_id, kind, mbid, name, notify)
VALUES ('b0b00000-0000-4000-8000-000000000002', 'watch', 'f1c5ad00-0000-4000-8000-000000000041', 'Fixture Watched Act', 'instant');

-- A followed night (#6935), keyed by its next Jazzkeller Kreuzberg date. The key is `SeriesDateSwap.seriesKey` written out:
-- the fixture's titles are numbered, so no night has three dates, and the API would refuse this follow.
INSERT INTO accounts.follow (account_id, kind, venue_id, query, name, notify)
SELECT 'b0b00000-0000-4000-8000-000000000002'::uuid, 'series', e.venue_id,
       lower(regexp_replace(regexp_replace(e.title, '\s*[-–:]?\s+(mit|with|feat\.?)\s.*$', '', 'i'), '[^[:alnum:]]', '', 'g')),
       e.title, 'off'
FROM events.event e JOIN events.venue v ON v.id = e.venue_id
WHERE v.slug = 'jazzkeller-kreuzberg' AND e.event_date >= timezone('Europe/Berlin', now())::date
ORDER BY e.event_date, e.id
LIMIT 1;

INSERT INTO accounts.rsvp (account_id, event_id, status)
SELECT 'ada00000-0000-4000-8000-000000000001'::uuid, id, 'going' FROM events.event WHERE source_id = 'fixture-multi-bill'
UNION ALL
SELECT 'ada00000-0000-4000-8000-000000000001'::uuid, id, 'interested' FROM events.event WHERE source_id = 'fixture-free'
UNION ALL
SELECT 'b0b00000-0000-4000-8000-000000000002'::uuid, id, 'going' FROM events.event WHERE source_id = 'fixture-sold-out';

-- What a resolve of Bob's venue report leaves him (#5308): a note without an event, a minute older than the cancellation.
INSERT INTO accounts.notification (id, account_id, kind, about_kind, about_id, subject_kind, subject_title, outcome, reply, created_at)
SELECT 'b0b00000-0000-4000-8000-000000000032'::uuid, 'b0b00000-0000-4000-8000-000000000002'::uuid, 'report', 'report', id, 'venue', name,
       'unchanged', 'The address is the venue''s own.', now() - interval '1 minute'
FROM events.venue WHERE slug = 'kesselhaus-nord';

-- Two problem reports (#4399, #5603), each addressed by its page's kind and slug: an event's and a venue's.
INSERT INTO accounts.report (account_id, kind, subject_id, subject_title, problems, note)
SELECT 'b0b00000-0000-4000-8000-000000000002'::uuid, 'event', id, title, ARRAY ['ARTISTS', 'OTHER'], 'Fixture report'
FROM events.event WHERE source_id = 'fixture-sold-out'
UNION ALL
SELECT 'b0b00000-0000-4000-8000-000000000002'::uuid, 'venue', id, name, ARRAY ['ADDRESS'], NULL
FROM events.venue WHERE slug = 'kesselhaus-nord';

-- Placeholders, not key material: nothing verifies this passkey or encrypts to this subscription.
-- k3d and a local stack have no VAPID key, so no push is ever sent to the endpoint.
INSERT INTO accounts.passkey (id, account_id, credential_id, credential, sign_count, name)
VALUES ('b0b00000-0000-4000-8000-000000000021', 'b0b00000-0000-4000-8000-000000000002',
        convert_to('fixture-passkey-bob', 'UTF8'), convert_to('fixture', 'UTF8'), 0, 'Fixture key');

INSERT INTO accounts.push_subscription (account_id, endpoint, p256dh, auth)
VALUES ('b0b00000-0000-4000-8000-000000000002', 'https://fcm.googleapis.com/fcm/send/fixture-bob', 'fixture', 'fixture');

-- Bob's private calendar link (#4023), by the same fixed-token rule as the sessions: the feed works for `fixture-calendar-bob`,
-- and his "My calendar" shows it (#6771).
INSERT INTO accounts.calendar_token (account_id, token, token_hash)
VALUES ('b0b00000-0000-4000-8000-000000000002', 'fixture-calendar-bob',
        encode(sha256(convert_to('fixture-calendar-bob', 'UTF8')), 'hex'));

-- What `PlanChangesJob` writes when an RSVP'd event is cancelled (#4144), unread, so the isolation check can try to mark it read.
INSERT INTO accounts.notification (id, account_id, event_id, kind, about_kind, about_id, change)
SELECT 'b0b00000-0000-4000-8000-000000000031'::uuid, 'b0b00000-0000-4000-8000-000000000002'::uuid, id, 'change', 'rsvp', id, 'cancelled'
FROM events.event WHERE source_id = 'fixture-sold-out';

-- More new dates than one page of the bell holds (#4169), so a client walks `before` and `unread=true` on Ada's list.
-- One per event, two to an hour, so a page boundary falls between equal `created_at`. Every third is read.
INSERT INTO accounts.notification (account_id, event_id, kind, about_kind, about_id, created_at, read_at)
SELECT 'ada00000-0000-4000-8000-000000000001'::uuid, e.id, 'new_date', 'venue', e.venue_id,
       date_trunc('hour', now()) - (e.n / 2) * interval '1 hour',
       CASE WHEN e.n % 3 = 0 THEN date_trunc('hour', now()) END
FROM (SELECT id, venue_id, row_number() OVER (ORDER BY source_id) AS n FROM events.event WHERE venue_id IS NOT NULL) AS e;
