---
name: instagram-post
description: "An Instagram post for @eventjunkie.berlin, from the operator's picks to slides and a caption: the weekly posts (`week`, `fresh`, `gems`, `weekend`), the monthly `numbers` and `month` highlights, a `spotlight` on the free events, the open stages, one type or one genre, the `tonight` story, or a big date such as New Year's Eve; checks every event again, and publishes only on the operator's word. Use when asked for an Instagram post, or when `/daily-check` names one."
argument-hint: "[week|fresh|weekend|gems|numbers|month|spotlight-<subject>|tonight|<big date>]"
---

# Instagram Post

From the events on the site to slides and a caption, and to the account when the operator says so. [`scripts/post-slides.py`](../../../scripts/post-slides.py) does the
mechanical part, and its `--help` explains the post file. This prompt holds the rules the script cannot check.

## The schedule

[`docs/instagram/calendar.tsv`](../../../docs/instagram/calendar.tsv) is the whole schedule, one row each: a `weekly` row names a weekday and its post
kind, a `story` row a weekday with a `tonight` story, a `post` row a big date, and a `skip` row a weekly post to leave out. `post-slides.py due` reads only that file. A new row is the operator's
word. A row whose note says the date is not confirmed is checked before its draft.

Never two posts on one day. A story is not a post: it comes beside the day's post. A big date takes the place of a weekly post that falls due on its day. It stays due until it is posted, over, or a week old.

## The post kinds

| Kind        | When                                             | What it covers                                                                   | Picks                    |
| ----------- | ------------------------------------------------ | -------------------------------------------------------------------------------- | ------------------------ |
| `week`      | Monday                                           | Monday to Sunday                                                                 | One a day                |
| `fresh`     | Tuesday                                          | Events added to the site in the last 7 days, on any later date                   | 9, three to a slide      |
| `gems`      | Wednesday                                        | Nights this week you might not know about                                        | 8, four to a slide       |
| `weekend`   | Thursday                                         | Friday to Sunday                                                                 | Up to five a day         |
| A holiday   | Three to five days before                        | Christmas, New Year's Eve, 1 May: the days of its calendar row                   | By hand, from the window |
| A festival  | Five to ten days before, on Friday where it can  | The festival's days, and the nights around it                                    | By hand, from the window |
| Year ahead  | About 4 January                                  | The big shows of the year already on sale                                        | One or two a month       |
| `numbers`   | The first Sunday of a month                      | The week after it, counted: no events, only numbers                              | None: the script counts  |
| `spotlight` | The second and the fourth Sunday of a month      | Free events, open stages, one type or genre, the four weeks from the next Monday | Two a week               |
| `tonight`   | Friday and Saturday, out between 16:00 and 17:00 | A story: tonight's events from 17:00 on                                          | Four                     |
| `month`     | About the 27th, on a day free of other posts     | The next month, a slide a week                                                   | Three a week             |

- **`week`, `gems` and `weekend`** start from the operator's picks and the suggestions of `post-picks.py`.
- **`gems`** counts a venue as small by the number of events it lists, and leaves out a venue whose size class is `large` (1000 people or more).
  A venue with no size class can still come up, so a big club with a short listing can too. Check that each pick is a small or easily overlooked event.
- **`fresh`** says the events are new on the site, never "just announced", and every event gets a `line` (see the rules). Its draft needs the forward.
- **A big date** (holiday, festival, year ahead) has no draft command: write its post file by hand, then run `post-slides.py rotate <folder>`.
  A holiday takes [a motif](#the-motif) or a photo of the occasion.
- **A festival post** names only a festival the site lists, on the dates the site has. It is no ad: the festival is one pick among the nights around it.
- **The year ahead** takes big shows that are on sale. A sold-out show cannot go on a slide.
- **`numbers`** has its draft command, and needs no forward. Every number is a brace the script fills, and `build` counts it again. Type no number,
  and keep the line that says the real numbers are higher: the site counts only what the venues publish.
- **`spotlight`** has its draft command: its calendar row is `spotlight-<subject>`, and the draft is `draft spotlight <subject> --from <from>`. The
  subject is `free` (the free events of every type), `open-stages` (open mics, jams and open decks of every type), an event type in lower case (`comedy`, `reading`), a genre family as the site's filter names it (`rock` is Rock & Indie, `hip-hop` is
  Hip-Hop & R&B, `punk` is Punk & Hardcore) or a genre's slug (`jazz`, `techno`). The rows take turns: comedy, jazz, free, rock, talks and readings, techno,
  hip-hop, punk. Open stages has one turn, in May 2027, in place of comedy. `build` refuses an event outside the subject, and its count names only the subject.
- **`month`** has its draft command, `draft month`, which takes the next month. It replaces that day's weekly post. Its weeks run Monday to
  Sunday, and a stub of three days or fewer at either end of the month goes with the week beside it.
  Its {total} counts the whole month.
- **`tonight`** is a story of one image, 1080 × 1920, with a short caption: `draft tonight` on its day. Take concerts and parties first, with a gem
  among them. It is not on the profile grid, so it takes no turn of the grounds. **The operator uploads it in the app**, because Meta takes no link
  sticker and Instagram adds none to a live story: hand over `slide-1.jpg`, and the link sticker right of the stamp, the address `build` prints, with the
  text **ALL OF TONIGHT** in place of the address. `post-publish.py` refuses a story. Remind the operator to add music with the Music
  sticker: a photo shows for 5 seconds, and the length of the music clip sets how long it shows instead.
- **A story's caption is one short line that answers its headline**, such as "Sleep is for Sunday. 🕺🪩💃" under "Out again?". Propose one with one or two
  alternatives, each with a few lively emojis that fit going out. The operator picks, and the pick goes into `caption` in the post file before the build.
  It holds no handle, no hashtag and no list. [The caption](#the-caption) is for posts.
- **A fact goes last only when one stands out.** `draft` prints the week's facts (the busiest district, the span of ticket prices, the open stages, day against night, and a party of three days or more when a week has one). Show them to the
  operator, and add one as `{"stat": "district"}` only on their word. No fact is a fine week: the post goes without one.

## The grounds

**The covers take turns**: ink, paper, violet, so two posts in a row never show the same ground on the profile grid. **Inside a post each ground has one
role**: the cover takes its turn, the end slide the next ground, and the list slides the third. The end slide carries the stamp large.

- `draft` sets the grounds by itself, from the last post marked as posted.
- `rotate <folder>` sets them on a post written by hand, such as a big date. Run it again on the day of the upload when another post went out since.
- `build` names a cover that repeats the last post's, and a post that breaks the roles.
- `post-publish.py unmarked` names a post on Instagram that is not marked as posted. Mark it with `post-slides.py posted`, or the turn is one behind.

## Rules

- **Every post is at Berlin. A carousel goes out without music.** `post-publish.py` tags a post with the place Berlin. A story takes no location.
  @eventjunkie.berlin is a business account, so the app offers only the Meta Sound Collection, and the operator decided against it and against a
  creator account. Do not remind the operator to add music to a carousel. A story can get the Music sticker in the app. Music on a feed post is
  possible only as a reel with its own licensed audio ([A reel](#a-reel)).
- **Publish only on the operator's word for this post**, given after they saw its slides and caption. A yes to one post is no yes to the next. Never open
  instagram.com, and never use the importer's Instagram token to post.
- **The operator follows accounts by hand.** `scripts/instagram-follow.py next` picks 10 a day. No script presses Follow: the API has no call for it,
  and Meta's terms forbid automating it.
- **The operator's picks come first**, and every one is used or named as left out, with the reason.
- **Vary the rest**: type, genre, district and price. At least one free or cheap night where there is one. One event per venue on a slide.
- **Read the venue's page for every event** before it goes on a slide: the date, the time, and that it still happens. An Instagram, Facebook or
  `lauschangriff-berlin.de` page is not fetched. Name those events to the operator as unchecked. Never script Resident Advisor. A read in the
  operator's Chrome follows [EVENT_DATA_SOURCES.md § Reading RA in the operator's Chrome](../../../docs/EVENT_DATA_SOURCES.md#reading-ra-in-the-operators-chrome).
  An event whose only page is on `ra.co` is checked under that rule. Without `claude-in-chrome`, it is unchecked too.
- **No flyer, no press photo and no artist picture** on a slide: the rights are the venue's or the photographer's. The one exception is
  [the cover photo](#the-cover-photo).
- **Venue quality is the operator's call.** A pick the operator rejects is replaced, not argued for.
- **Facts come from the event.** No adjective the venue's page does not support, and no "best". A `note` says what the title does not, such as
  "Over-40s party".
- **A note replaces a misleading type.** A tea dance is not a "Party": write "Tea dance" as its note.
- **An event held in German says so in its note**, or in its `line`.
- **A `fresh` post says the events are new on the site, never "just announced".** The importer knows when it stored an event, not
  when the venue announced it: a source that recovers, or a parser fix, stores old events as new.
- **Every event of a `fresh` post gets a `line`**: one sentence of about 50 characters, in English, from the venue's page. Say what happens and
  who is on, or one fact such as free entry, a tribute band or a tour. No adjective the page does not support. The line goes on the slide and under
  the event in the caption. Any other post can take a `line` too: it goes under the event in the caption only, because a third line crowds a slide
  of four.
- **A title fits in about 32 characters.** Shorten it, and keep the name people search for.
- **Write the English a native speaker uses.** No translated phrase: "smaller nights" is not English, "nights you might not know about" is.
- **Keep the tone modest.** No claim the post cannot back, such as "hidden" or "deserves more people".
- **A pun or a joke only on a fact from the venue's page**, never at the expense of the venue or its guests.
- **No emoji on a slide.** The slide font may not draw it.
- **Every slide carries the same number of events, give or take one**, and no slide holds a single event. `draft` spreads them so. A special
  occasion, such as a holiday or a festival post, may differ.
- **No event twice in one week, and none in two posts in a row.** `post-picks.py` leaves out the events of every post posted in the last 7 days
  and of the last post, and prints how many. An operator pick that repeats still goes through with a warning: the exception is the operator's.
- **A venue shown in the last 7 days gets a warning, not a drop.** `post-picks.py` names the posts and stories that showed it. Tell the operator
  before the venue goes on another slide.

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

A holiday or festival post may take **a photo of the occasion** instead, from Commons or Flickr by the same searches: fireworks over Berlin, Easter eggs, a
Christmas market. The licence, the credit and the rule on people up close are the same.

Never a flyer, a venue's own promo picture, or a picture from Instagram, Facebook or `ra.co`. A photo with a person up close needs the operator's word.

`layout` is `band` (the photo above the headline, with a hard edge, in grey tinted violet, and in plain grey on the violet ground) or `full` (the photo behind it). `build` writes the chosen one as `slide-1.jpg` and the other as
`cover-alt.jpg`, which is never published. The operator picks per post.

## The motif

A holiday cover without a photo can carry a drawn motif: `"motif"` in `cover`. `post-slides.py` draws it in the look's colours, in a strip above the
headline, so it never covers the text. A cover photo leaves it out, because the motif is lost on a picture. Each motif has its own shape, so none
depends on its colour.

| Calendar row            | Motif       |
| ----------------------- | ----------- |
| `new-years-eve`         | `fireworks` |
| `easter`                | `eggs`      |
| `valentines-day`        | `hearts`    |
| `christmas`             | `stars`     |
| `halloween`             | `pumpkins`  |
| `fete-de-la-musique`    | `notes`     |
| `karneval-der-kulturen` | `confetti`  |
| `pride`                 | `waves`     |
| `may-day`, `womens-day` | `flowers`   |

A `spotlight` draft sets its subject's motif itself (`SPOTLIGHT_MOTIFS` in `post-slides.py`). A festival, the year ahead and every weekly post take
none: a festival's logo is its trademark, so its cover takes a photo or nothing. A motif goes on the cover only, never an emoji in its place.

## The backdrop

A backdrop fills the whole cover behind the text, in thin lines, so it stays with a cover photo. A `gems` draft sets `"backdrop": "radar"`, which
goes with its title "Under the radar". Keep it on every `gems` post. No other post kind takes one.

## The caption

- English, short, in the voice of [BRANDING.md § 3](../../../docs/BRANDING.md#3-voice--tone). "I" for what the maintainer does.
- The order: what the post is, two or three concrete picks, one question, "Every event: link in bio.", the line on times and prices, `{venues}`, `{artists}`, `{photo}`, three or four hashtags.
- **Hashtags come from the post kind's template** in `post-slides.py`. Drop one that the post's wording contradicts, and add none by hand.
- **Do not tell people what to do.** No "Save this", "Tell me", "Tag who" or "Swipe for", in the caption or on a slide. A question is fine, and invites an answer by itself.
- **`{venues}` mentions the venues' accounts**, from the Instagram links on our site. Instagram notifies each one, so show the operator the handles with the
  caption. Instagram takes 20 mentions, and `build` stops above that.
- **A caption with `{list}` lists the events under a heading per day**, such as `Fri 1 Jan`, and mentions the accounts in each event's line:
  `Title with @a and @b at Venue (@venue)`. Its `{venues}` and
  `{artists}` stay empty. A caption without `{list}` mentions them in those two lines.
- **`{artists}` mentions the acts' accounts**, from the same links: the first three acts of a concert or a comedy night, and only the first-billed act of
  anything else, so a party with a dozen DJs stays one line. An act without a link mentions nobody in its place. `build` prints each act's handle beside
  its name. A wrong handle notifies a stranger, so the operator confirms each one before the upload. Mention no other person.
- **The promoters that host an event are mentioned only when the operator picks them**, with `"hosts": true` on the event's entry in `post.json`.
  `build` names each promoter account it leaves out, so show those to the operator with the draft and ask which events tag their host. A picked host goes
  after the acts in the event's line, or on the `{artists}` line without `{list}`. A promoter whose account is the venue's or an act's is mentioned
  once. `build` prints each host's handle beside its name, and the operator confirms each one. Host mentions count toward the 20, and `build` names
  them first as the ones to drop.
- **A published caption cannot be changed through the API.** The operator edits it in the app.
- A number is `{total}` or `{picks}`, never typed, so a rebuild corrects it.

## A reel

A reel is not on the schedule: the operator asks for one. It is posted by hand in the app, and `unmarked` passes over it.

1. **Record.** `node scripts/post-reel.mjs ad --bpm <tempo>` writes `build/reel/ad-<day>.mp4`, with no sound, and `ad-<day>.cues.json` beside it.
   Give the music's own tempo: the club's glow beats with it, and the kicks only land on the glow when the two agree.
2. **Sound.** `python3 scripts/post-reel-sound.py build/reel/ad-<day>.mp4 --music <track> --drop <seconds>` adds the tap, push and stamp sounds, and
   the music from its drop. `--mix <clip>@<seconds>` adds a clip such as a voice, and the music dips under it. `--music-end` ends the music before a
   last line. Cut a clip from a downloaded video by input seek, `ffmpeg -ss <from> -to <to> -i <video> -vn <clip>.wav`: a downloaded
   file can have broken timestamps, and `atrim` on it gives silence.
3. **The levels the operator approved:**
    - the stamp is the loudest sound, and the music eases down before it, never in a step;
    - the taps tick a little above the music, the push chime is clearly above it;
    - the music is at −14 dB under the picture, lower under a voice.
4. **You cannot hear the reel: the operator listens.** Show the file, and change what the operator names. The levels are in `post-reel-sound.py`.
5. **Rights.** The sounds that `post-reel-sound.py` makes need no licence. A track, a voice or a clip from someone else needs one. A credit in the
   caption is no licence, and Instagram can mute a reel or take it down when it matches the music. Say so once. Posting without a licence is the
   operator's decision.
    - **A track comes from `python3 scripts/music-search.py search <genre>`**, or from a link the operator hands over from a site we may not script.
      The music picker in the app offers only the Meta Sound Collection on a business account.
    - **Only CC0 or CC BY**, the rule for a cover photo: no NC, ND or SA. The script lists nothing else, and a link the operator hands over is held to
      the same rule.
    - **The operator listens and picks.** Show the list, then `music-search.py fetch <id> <post folder>` writes the track and its
      `track-<id>.credit.txt` for `--music`.
    - **An artist can also register a CC track with a Content ID service**, so Instagram can still flag a correctly licensed track. The credit and
      the licence URL in the credit file are then the proof for a dispute. Keep the file.
6. **The caption** follows the rules above. It credits the club, the music and a voice. A Jamendo track takes the line from its credit file as
   written, `Track: <artist> - <title> (CC BY 3.0) via Jamendo: jamendo.com/track/<id>`: the API terms ask for the artist, Jamendo and the link to
   the track. Any other track: `Track: @<artist> - <title>`. A voice: `Voice: @<account>`.

## Steps

1. **Any checkout will do.** The posts are in `~/.local/state/event-junkie/instagram/`, outside every checkout, so a worktree sees the ones `/daily-check` sees. They never go into git. The slides of a post go 14 days after it was posted, its `post.json` and caption stay.
2. **Without an argument**, run `python3 scripts/post-slides.py due` and take the post it names. With none due, ask which one.
3. **Draft.** `python3 scripts/post-slides.py draft <kind>`, or `draft spotlight <subject> --from <from>` for a `spotlight-<subject>` row. A `tonight` story is drafted on its day. Without the forward from `scripts/ej.sh up production` it runs without the operator's picks:
   say so. `fresh` stops without it: only the admin API tells when an event was added. It leaves out a venue whose first
   event is that new, and names a venue with many new events, which may be re-keyed rather than announcing: check those. For a big date, write `~/.local/state/event-junkie/instagram/<first day>-<name>/post.json` yourself, in the shape of a draft, with the first day and the name of its calendar row. Take the events
   from `scripts/post-picks.py week --from <day> --to <day> --per-day 20`, then run `python3 scripts/post-slides.py rotate <folder>`.
4. **Edit** the post file by the rules above: the events, the titles, the notes, the headline and the caption. For a spotlight or a big date, read the
   matching note in [`docs/knowledge/`](../../../docs/knowledge/README.md) first, such as `type-comedy.md` for `spotlight-comedy` or `genre-jazz.md` for `spotlight-jazz`. A big date reads `berlin-calendar.md`. Use it for the
   headline, the notes and the caption. Check a fact again when its `Checked:` date is more than 180 days old. Without a note, go on without one.
5. **Build.** `python3 scripts/post-slides.py build <folder>`. It refuses an event that is off, and names a text that does not fit. Fix the post file, and
   build again.
6. **Look at every slide**, then show the operator the folder, the caption, and what is unchecked. With a cover photo, show `slide-1.jpg` and
   `cover-alt.jpg`, and set `layout` to the one the operator picks. Change what the operator names.
7. **On the day of the upload**, build again: a night can be cancelled or sold out since.
8. **On the operator's word, publish** a post. A story is uploaded by hand: go on at step 9. `python3 scripts/post-publish.py publish <folder>` is a dry run. The same with `--apply` publishes, marks the post as
   posted and prints its link. It stops when a slide changed since the operator saw it: show it again. After "got no answer", look at the account before
   anything else. A missing or expired token is the operator's step: `python3 scripts/post-publish.py token` in a terminal of their own. Once the post is live, remind the operator to add music: the post, Edit, Replace Audio.
9. **When the operator uploaded it by hand**: `python3 scripts/post-slides.py posted <folder>`. Never before.
10. **Propose what the run learned.** A fact this run found that the note lacks, or a fact in the note that was wrong: show it to the operator as a
    diff of the note, with its source and today's date. Write it only on the operator's word, and only in a branch for a PR. With no note for the
    subject yet, propose a new one by the rules in [`docs/knowledge/README.md`](../../../docs/knowledge/README.md).
