---
name: instagram-post
description: "An Instagram post for @eventjunkie.berlin, from the operator's picks to slides and a caption: the weekly posts (`week`, `gems`, `weekend`) or a big date such as New Year's Eve; checks every event again, and publishes only on the operator's word. Use when asked for an Instagram post, or when `/daily-check` names one."
argument-hint: "[week|weekend|gems|<big date>]"
---

# Instagram Post

From the events on the site to slides and a caption, and to the account when the operator says so. [`scripts/post-slides.py`](../../../scripts/post-slides.py) does the
mechanical part, and its `--help` explains the post file. This prompt holds the rules the script cannot check.

## The rhythm

| Day       | Post       | Covers                                       |
| --------- | ---------- | -------------------------------------------- |
| Monday    | `week`     | One pick a day, Monday to Sunday             |
| Wednesday | `gems`     | Nights that are easy to overlook, this week  |
| Thursday  | `weekend`  | Friday to Sunday, up to five a day           |
| Any       | A big date | Christmas, New Year's Eve, 1 May, a festival |

A big date goes out three to five days before it, and takes the place of a weekly post that falls due. Never two posts on one day.

[`docs/instagram/calendar.tsv`](../../../docs/instagram/calendar.tsv) holds the big dates and the weekly posts to skip, one row each. A new date or a skip is a
row there, on the operator's word. A row whose note says the date is not confirmed is checked before its draft.

## Rules

- **Publish only on the operator's word for this post**, given after they saw its slides and caption. A yes to one post is no yes to the next. Never open
  instagram.com, and never use the importer's Instagram token to post.
- **The operator follows accounts by hand.** `scripts/instagram-follow.py next` picks 10 a day. No script presses Follow: the API has no call for it,
  and Meta's terms forbid automating it.
- **The operator's picks come first**, and every one is used or named as left out, with the reason.
- **Vary the rest**: type, genre, district and price. At least one free or cheap night where there is one. One event per venue on a slide.
- **Read the venue's page for every event** before it goes on a slide: the date, the time, and that it still happens. An Instagram, Facebook, `ra.co` or
  `lauschangriff-berlin.de` page is not fetched. Name those events to the operator as unchecked.
- **No flyer, no press photo and no artist picture** on a slide: the rights are the venue's or the photographer's. The one exception is
  [the cover photo](#the-cover-photo).
- **Facts come from the event.** No adjective the venue's page does not support, and no "best". A `note` says what the title does not, such as
  "Over-40s party".
- **A title fits in about 32 characters.** Shorten it, and keep the name people search for.

## The cover photo

The cover can carry one photo under a free licence, with its credit in the caption only, after 📷: CC BY asks for a credit in a manner reasonable for the medium, and the caption is that place. `cover.photo` in the post file holds it, and
`post-slides.py --help` names its fields. `build` refuses any licence but CC0, public domain and CC BY: share-alike would put the whole slide under it.

Where a photo comes from, in this order:

1. **A venue's photo on our site.** `draft` proposes the first venue of the post that has one under such a licence, and names the others. They are
   reviewed in `docs/venue-images/REVIEWED.tsv`.
2. **Wikimedia Commons, then Flickr**, by the searches [`docs/venue-images/README.md`](../../../docs/venue-images/README.md) describes;
   `scripts/openverse-search.py` covers Flickr. Show the operator the file page. The file goes into the post folder, and `image` names it.
3. **An act's own website**, only where the page says its press photos may be used to announce the show, and names the photographer. Show the
   operator that page, and use it only on their word for this photo.

Never a flyer, a venue's own promo picture, or a picture from Instagram, Facebook or `ra.co`. A photo with a person up close needs the operator's word.

`layout` is `band` (the photo above the headline) or `full` (the photo behind it). `build` writes the chosen one as `slide-1.jpg` and the other as
`cover-alt.jpg`, which is never published. The operator picks per post.

## The caption

- English, short, in the voice of [BRANDING.md § 3](../../../docs/BRANDING.md#3-voice--tone). "I" for what the maintainer does.
- The order: what the post is, two or three concrete picks, one question, "Every event: link in bio.", the line on times and prices, `{venues}`, `{artists}`, `{photo}`, three or four hashtags.
- **Do not tell people what to do.** No "Save this", "Tell me", "Tag who" or "Swipe for", in the caption or on a slide. A question is fine, and invites an answer by itself.
- **`{venues}` mentions the venues' accounts**, from the Instagram links on our site. Instagram notifies each one, so show the operator the handles with the
  caption. Instagram takes 20 mentions, and `build` stops above that.
- **A caption with `{list}` mentions the accounts in each event's line**: the acts after the title, the venue after its name. Its `{venues}` and
  `{artists}` stay empty. A caption without `{list}` mentions them in those two lines.
- **`{artists}` mentions the acts' accounts**, from the same links: the first three acts of a concert or a comedy night, and only the first-billed act of
  anything else, so a party with a dozen DJs stays one line. An act without a link mentions nobody in its place. `build` prints each act's handle beside
  its name. A wrong handle notifies a stranger, so the operator confirms each one before the upload. Mention no other person.
- **A published caption cannot be changed through the API.** The operator edits it in the app.
- A number is `{total}` or `{picks}`, never typed, so a rebuild corrects it.

## Steps

1. **Work in the main checkout.** `temp/instagram/` is gitignored, and `/daily-check` reads it there.
2. **Without an argument**, run `python3 scripts/post-slides.py due` and take the post it names. With none due, ask which one.
3. **Draft.** `python3 scripts/post-slides.py draft <kind>`. Without the forward from `scripts/ej.sh up production` it runs without the operator's picks:
   say so. For a big date, write `temp/instagram/<first day>-<name>/post.json` yourself, in the shape of a draft, with the first day and the name of its calendar row. Take the events
   from `scripts/post-picks.py week --from <day> --to <day> --per-day 20`.
4. **Edit** the post file by the rules above: the events, the titles, the notes, the headline and the caption.
5. **Build.** `python3 scripts/post-slides.py build <folder>`. It refuses an event that is off, and names a text that does not fit. Fix the post file, and
   build again.
6. **Look at every slide**, then show the operator the folder, the caption, and what is unchecked. With a cover photo, show `slide-1.jpg` and
   `cover-alt.jpg`, and set `layout` to the one the operator picks. Change what the operator names.
7. **On the day of the upload**, build again: a night can be cancelled or sold out since.
8. **On the operator's word, publish.** `python3 scripts/post-publish.py publish <folder>` is a dry run. The same with `--apply` publishes, marks the post as
   posted and prints its link. It stops when a slide changed since the operator saw it: show it again. After "got no answer", look at the account before
   anything else. A missing or expired token is the operator's step: `python3 scripts/post-publish.py token` in a terminal of their own.
9. **When the operator uploaded it by hand**: `python3 scripts/post-slides.py posted <folder>`. Never before.
