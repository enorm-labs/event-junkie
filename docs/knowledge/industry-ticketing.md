# Tickets and the state of a show

How tickets are sold for Berlin events, and what "sold out", "cancelled" and "moved" mean in our data. `/instagram-post`, `/fix-events` and
`/event-gaps` read this note. How the importers store the fields is in [DATA_MODEL.md](../DATA_MODEL.md). This note does not repeat it.

## Presale and box office

- **Vorverkauf (presale):** a ticket bought before the day, online or at a ticket office. The price usually includes a presale fee for the
  seller. Online shops often add a service or shipping fee.
- **Abendkasse (box office):** a ticket bought at the door on the night. There is no presale fee, but the price is often higher than the
  presale price.
- Berlin venues show at most these two prices. Our data stores them as `pricePresale` and `priceBoxOffice`, and `priceNote` names any tiers.

Sources: [Stiftung Warentest, buying tickets](https://www.test.de/Fussball-Konzert-Vorsicht-beim-Ticketkauf-5193330-0/) · [utopia, ticket fees](https://utopia.de/ratgeber/eventim-alternativen-so-kaufst-du-tickets-ohne-hohe-gebuehren_532783/) · [DATA_MODEL.md, pricing](../DATA_MODEL.md)
Checked: 2026-12-26

## Where Berlin sells tickets

On 2026-12-26, we took a sample of 400 concerts, comedy shows, shows and parties from January to August 2027. 300 of them had a ticket link
(`ticketUrl` on the event page):

- Eventim was the biggest single shop. Some theatres run their own Eventim shop, such as the Komödie and the Schlosspark Theater.
- Many links went to a venue's own shop: Downstairs Comedy Club, BKA Theater, Die Wühlmäuse, the Planetarium and the DISTEL.
- The other shops were rausgegangen, Reservix, AXS, Eventbrite, billeto, vvk.link and tixforgigs.
- Only 10 of the 45 parties in the sample had a ticket link. Most concerts, comedy shows and shows had one.

So a caption says "tickets via the link", not the name of a shop. The shop can change.

```text
GET https://event-junkie.de/api/events/<slug>      # ticketUrl
```

Checked: 2026-12-26

## Koka36

- Koka36 was a ticket office in Kreuzberg, on Oranienstraße. The Berliner Zeitung calls it the ticket office of the club SO36.
- Koka36 filed for insolvency in February 2026. The Berliner Zeitung names the Amtsgericht Charlottenburg.
- The shop closed in February 2026. Tickets already bought through Koka36 stayed valid, RA reported.
- In March 2026, it was not known whether Koka36 would open again. We found no later report.
- On 2026-12-29, one upcoming Privatclub event still linked to a Koka36 ticket page. The link comes from the venue's own page.

So a post does not send readers to Koka36 for tickets.

Sources: [Berliner Zeitung, 2026-02-18](https://www.berliner-zeitung.de/panorama/koka36-ist-insolvent-muss-auch-der-legendaere-club-so36-schliessen-li.10019666) · [RA, 2026-03-02](https://ra.co/news/84677) · `GET /api/events/<slug>` (`ticketUrl`)
Checked: 2026-12-29

## A venue's Eventim dates

- berlin.de has a ticket page for each venue. It lists the venue's Eventim dates under "Tickets and dates at this venue".
- A venue's own site and its DICE page can miss an Eventim date. So check the berlin.de page when you add an event by hand at a venue that has no
  source.
- The search `/en/tickets/search/?q=<venue name>` finds the venue page. It gives at most 15 results, so search for one venue at a time.
- berlin.de resells the tickets. Use the page to find events, not as the venue's programme link.

Sources: [berlin.de, ticket search](https://www.berlin.de/en/tickets/search/)
Checked: 2026-12-27

## Sold out

- `soldOut` is true when the venue's page says the show is sold out. Each import reads the page again, so it can turn false again.
- On 2026-12-26, about 5% of the January 2027 events were sold out, 1.6% of the February events and 0.5% of the May events. The share rises as
  the date comes closer.
- A post checks `soldOut` again on the day it goes out, because a show can sell out between the draft and the post.

```text
GET https://event-junkie.de/api/events?from=2027-01-01&to=2027-01-31&size=100&page=0     # count soldOut
```

Checked: 2026-12-26

## Cancelled, moved and postponed

- **`CANCELLED`:** the show does not take place.
- **`RELOCATED`:** the show moved to another venue. `relocatedTo` names it, and `relocatedOn` holds a new date if the note gives one.
- **`POSTPONED`:** the show moved to another date at the same venue. `relocatedOn` holds the new date.
- On 2026-12-26, of the 7,304 events from January to August 2027, 30 were cancelled, 26 relocated and 9 postponed.

The rules that read these notes are in [DATA_MODEL.md](../DATA_MODEL.md),
[ADR-051](../adr/ADR-051_A_MOVED_SHOW_KEEPS_ITS_NEW_DATE.md) and [ADR-056](../adr/ADR-056_A_POSTPONED_SHOW_KEEPS_ITS_NEW_DATE.md).

A post never names a cancelled show. It names a moved show only with its new date or venue.

The Verbraucherzentrale NRW won a case about cancelled and moved shows. The court said that Eventim cannot refuse to refund the presale fee in
every case. A post gives no legal advice. It links the consumer centre if a reader asks.

Sources: [DATA_MODEL.md, event status](../DATA_MODEL.md) · [Verbraucherzentrale, moved events and Eventim](https://www.verbraucherzentrale.de/wissen/vertraege-reklamation/kundenrechte/verlegte-veranstaltungen-urteil-und-musterklage-gegen-eventim-46263)
Checked: 2026-12-26
