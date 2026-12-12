package de.norm.events.scraper

import de.norm.events.common.stripMarkup
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalTime

/**
 * Unit tests for shared scraping extension functions in `ScrapingExtensions.kt`.
 *
 * These are pure functions with no I/O, so tests use simple Jsoup-parsed
 * HTML snippets — no mocking or Spring context needed.
 */
class ScrapingExtensionsTest {
    /** Helper to parse an HTML snippet into a root [Element]. */
    private fun html(snippet: String): Element = Jsoup.parseBodyFragment(snippet).body()

    /** Runs [block] under jsoup's legacy and web query modes, restoring the property after (#4871). */
    private fun inBothQueryModes(block: () -> Unit) {
        val before = System.getProperty(QUERY_MODE)
        try {
            listOf("legacy", "web").forEach { mode ->
                System.setProperty(QUERY_MODE, mode)
                withClue("jsoup.queryMode=$mode") { block() }
            }
        } finally {
            if (before == null) System.clearProperty(QUERY_MODE) else System.setProperty(QUERY_MODE, before)
        }
    }

    @Nested
    inner class QueryModeIndependentSelection {
        @Test
        fun `selectFirstOrSelf returns the element itself when it matches, else its first match below`() =
            inBothQueryModes {
                val p = html("""<p class="t">A <span class="t">B</span></p>""").child(0)
                p.selectFirstOrSelf(".t") shouldBe p
                html("""<div><span class="t">B</span></div>""").child(0).selectFirstOrSelf(".t")?.text() shouldBe "B"
                p.selectFirstOrSelf("h1, h2") shouldBe null
            }

        @Test
        fun `selectWithSelf lists the element itself first, then its matches below`() =
            inBothQueryModes {
                val body = html("""<a href="/x">x</a><b><a href="/z">z</a></b><div id="o" class="k"><div id="i" class="k"></div></div>""")
                body.child(0).selectWithSelf("a[href]").map { it.attr("href") } shouldBe listOf("/x")
                body.child(1).selectWithSelf("a[href]").map { it.attr("href") } shouldBe listOf("/z")
                body.child(2).selectWithSelf(".k").map { it.id() } shouldBe listOf("o", "i")
                html("""<i>no link</i>""").child(0).selectWithSelf("a[href]") shouldBe emptyList()
            }

        @Test
        fun `selectWithSelf over a list keeps the listed elements and drops duplicates`() =
            inBothQueryModes {
                val body = html("""<img id="a" alt="x"><div id="d"><img id="b" alt="y"></div>""")
                val content = body.children() + body.children()
                content.selectWithSelf("img[alt]").map { it.id() } shouldBe listOf("a", "b")
            }

        @Test
        fun `selfAndDescendants starts at the document, so a comment above html is found`() =
            inBothQueryModes {
                val document = Jsoup.parse("<!-- top --><html><body><!-- inner --><p>x</p></body></html>")
                val elements = document.selfAndDescendants()
                elements.first() shouldBe document
                elements.flatMap { it.childNodes().filterIsInstance<Comment>() }.map { it.data.trim() } shouldBe listOf("top", "inner")
            }
    }

    @Nested
    inner class TextAt {
        @Test
        fun `returns trimmed text when element matches`() {
            val el = html("""<div><h1 class="title">  Hello World  </h1></div>""")
            el.textAt("h1.title") shouldBe "Hello World"
        }

        @Test
        fun `returns null when no element matches`() {
            val el = html("""<div><p>text</p></div>""")
            el.textAt("h1.missing") shouldBe null
        }

        @Test
        fun `returns null when text is blank`() {
            val el = html("""<div><span class="empty">   </span></div>""")
            el.textAt("span.empty") shouldBe null
        }
    }

    @Nested
    inner class AttrAt {
        @Test
        fun `returns attribute value when element matches`() {
            val el = html("""<div><a class="link" href="https://example.com">click</a></div>""")
            el.attrAt("a.link", "href") shouldBe "https://example.com"
        }

        @Test
        fun `returns null when no element matches`() {
            val el = html("""<div></div>""")
            el.attrAt("a.missing", "href") shouldBe null
        }

        @Test
        fun `returns null when attribute is blank`() {
            val el = html("""<div><a class="link" href="">click</a></div>""")
            el.attrAt("a.link", "href") shouldBe null
        }
    }

    @Nested
    inner class ImgSrcAt {
        @Test
        fun `returns absolute image URL`() {
            val el = html("""<div><img class="photo" src="https://cdn.example.com/img.jpg"></div>""")
            el.imgSrcAt("img.photo") shouldBe "https://cdn.example.com/img.jpg"
        }

        @Test
        fun `returns null for relative image URL`() {
            val el = html("""<div><img class="photo" src="/images/img.jpg"></div>""")
            el.imgSrcAt("img.photo") shouldBe null
        }

        @Test
        fun `returns null when no element matches`() {
            val el = html("""<div></div>""")
            el.imgSrcAt("img.missing") shouldBe null
        }
    }

    @Nested
    inner class LazyImgSrcAt {
        @Test
        fun `returns the absolute data-src, not the placeholder src`() {
            val el = html("""<div><img class="photo" src="data:image/gif;base64,R0lGOD" data-src="https://cdn.example.com/img.jpg"></div>""")
            el.lazyImgSrcAt("img.photo") shouldBe "https://cdn.example.com/img.jpg"
        }

        @Test
        fun `returns null for a relative or blank data-src`() {
            html("""<div><img class="photo" data-src="/images/img.jpg"></div>""").lazyImgSrcAt("img.photo") shouldBe null
            html("""<div><img class="photo" src="https://cdn.example.com/img.jpg" data-src=""></div>""").lazyImgSrcAt("img.photo") shouldBe null
        }

        @Test
        fun `returns null when no element matches`() {
            html("""<div></div>""").lazyImgSrcAt("img.missing") shouldBe null
        }
    }

    @Nested
    inner class HrefAt {
        @Test
        fun `returns absolute href`() {
            val el = html("""<div><a class="ticket" href="https://tickets.example.com/buy">buy</a></div>""")
            el.hrefAt("a.ticket") shouldBe "https://tickets.example.com/buy"
        }

        @Test
        fun `returns null for relative href`() {
            val el = html("""<div><a class="ticket" href="/buy">buy</a></div>""")
            el.hrefAt("a.ticket") shouldBe null
        }

        @Test
        fun `returns null when no element matches`() {
            val el = html("""<div></div>""")
            el.hrefAt("a.missing") shouldBe null
        }
    }

    @Nested
    inner class HasVisibleWebflowFlag {
        @Test
        fun `returns true when flag is visible and text matches`() {
            val el = html("""<div><span class="flag sold-out">Sold-Out</span></div>""")
            el.hasVisibleWebflowFlag(".flag.sold-out", "Sold-Out") shouldBe true
        }

        @Test
        fun `returns false when flag has w-condition-invisible class`() {
            val el = html("""<div><span class="flag sold-out w-condition-invisible">Sold-Out</span></div>""")
            el.hasVisibleWebflowFlag(".flag.sold-out", "Sold-Out") shouldBe false
        }

        @Test
        fun `returns false when text does not match`() {
            val el = html("""<div><span class="flag sold-out">Cancelled</span></div>""")
            el.hasVisibleWebflowFlag(".flag.sold-out", "Sold-Out") shouldBe false
        }

        @Test
        fun `matches text case-insensitively`() {
            val el = html("""<div><span class="flag sold-out">sold-out</span></div>""")
            el.hasVisibleWebflowFlag(".flag.sold-out", "Sold-Out") shouldBe true
        }

        @Test
        fun `returns false when no element matches selector`() {
            val el = html("""<div><span>Sold-Out</span></div>""")
            el.hasVisibleWebflowFlag(".flag.sold-out", "Sold-Out") shouldBe false
        }
    }

    @Nested
    inner class ParseTime {
        @Test
        fun `parses valid HH-mm time`() {
            parseTime("19:30") shouldBe LocalTime.of(19, 30)
        }

        @Test
        fun `trims whitespace before parsing`() {
            parseTime("  20:00  ") shouldBe LocalTime.of(20, 0)
        }

        @Test
        fun `returns null for null input`() {
            parseTime(null) shouldBe null
        }

        @Test
        fun `returns null for blank input`() {
            parseTime("   ") shouldBe null
        }

        @Test
        fun `returns null for unparseable text`() {
            parseTime("TBA") shouldBe null
        }

        @Test
        fun `returns null for invalid time values`() {
            parseTime("25:00") shouldBe null
        }
    }

    @Nested
    inner class ParseClock {
        @Test
        fun `reads a clock without a meridiem as 24-hour`() {
            parseClock("23:30") shouldBe LocalTime.of(23, 30)
            parseClock("9:30") shouldBe LocalTime.of(9, 30)
        }

        @Test
        fun `moves a pm clock into the evening`() {
            parseClock("11:30", "pm") shouldBe LocalTime.of(23, 30)
            parseClock("7:00", "p") shouldBe LocalTime.of(19, 0)
        }

        @Test
        fun `keeps noon at noon and moves midnight to zero`() {
            parseClock("12:00", "pm") shouldBe LocalTime.of(12, 0)
            parseClock("12:30", "AM") shouldBe LocalTime.of(0, 30)
            parseClock("10:00", "am") shouldBe LocalTime.of(10, 0)
        }

        @Test
        fun `returns null for a missing or unparseable clock`() {
            parseClock(null, "pm") shouldBe null
            parseClock("TBA") shouldBe null
        }
    }

    @Nested
    inner class IsPlaceholderName {
        @Test
        fun `TBA is a placeholder`() {
            isPlaceholderName("TBA") shouldBe true
        }

        @Test
        fun `TBD is a placeholder`() {
            isPlaceholderName("TBD") shouldBe true
        }

        @Test
        fun `N-N- is a placeholder`() {
            isPlaceholderName("N.N.") shouldBe true
        }

        @Test
        fun `t-b-a- with dots is a placeholder`() {
            isPlaceholderName("t.b.a.") shouldBe true
        }

        @Test
        fun `case-insensitive matching`() {
            isPlaceholderName("tba") shouldBe true
        }

        @Test
        fun `trims whitespace`() {
            isPlaceholderName("  TBA  ") shouldBe true
        }

        @Test
        fun `real artist name is not a placeholder`() {
            isPlaceholderName("Aska") shouldBe false
        }
    }

    @Nested
    inner class ResolveUrl {
        @Test
        fun `returns absolute href as-is`() {
            resolveUrl("https://venue.com/events", "https://other.com/bar") shouldBe "https://other.com/bar"
        }

        @Test
        fun `resolves relative path against base URL`() {
            resolveUrl("https://venue.com/events", "/event/foo") shouldBe "https://venue.com/event/foo"
        }

        @Test
        fun `resolves relative path without leading slash`() {
            resolveUrl("https://venue.com/events/", "foo") shouldBe "https://venue.com/events/foo"
        }

        @Test
        fun `handles http prefix in href`() {
            resolveUrl("https://venue.com", "http://insecure.com/page") shouldBe "http://insecure.com/page"
        }
    }

    @Nested
    inner class QuerySeparator {
        @Test
        fun `opens the query string when the URL carries none`() {
            "https://venue.com/wp-json/wp/v2/event".querySeparator() shouldBe '?'
        }

        @Test
        fun `appends to a query string the configured URL already carries`() {
            "https://venue.com/api/v2/pages/?type=home.EventPage".querySeparator() shouldBe '&'
        }
    }

    @Nested
    inner class TextLines {
        @Test
        fun `textLinesAt splits the matched element on br, trimming and dropping blanks`() {
            val article = html("""<div class="event__subtitle">+ Support: Jeff Clarke<br><br>ABGESAGT. Ticket info.</div>""")
            article.textLinesAt(".event__subtitle") shouldBe listOf("+ Support: Jeff Clarke", "ABGESAGT. Ticket info.")
        }

        @Test
        fun `textLinesAt returns an empty list when nothing matches`() {
            html("<div>text</div>").textLinesAt(".missing") shouldBe emptyList()
        }

        @Test
        fun `textLines splits the element's own text on br`() {
            val paragraph = html("<p>Lineup:<br>Alexa Fluor<br>ALIS.</p>").selectFirst("p")!!
            paragraph.textLines() shouldBe listOf("Lineup:", "Alexa Fluor", "ALIS.")
        }

        // Only a direct-child `<br>` breaks a line: text inside a nested inline element belongs to
        // the line it sits on, which is what lets a bolded act name stay attached to its own line.
        @Test
        fun `textLines appends nested inline text to the current line`() {
            val paragraph = html("<p><strong>Support:</strong> Jeff Clarke<br>ALIS.</p>").selectFirst("p")!!
            paragraph.textLines() shouldBe listOf("Support: Jeff Clarke", "ALIS.")
        }

        @ParameterizedTest
        @CsvSource(
            delimiter = '|',
            value = [
                "<span>a </span><span>b</span>|a b",
                "<span>a</span><span> b</span>|a b",
                "<span>a</span><span>b</span>|ab",
                "<span>a </span> <span>b</span>|a b"
            ]
        )
        fun `textLines keeps the space at the edge of an inline element, once (#6054)`(
            inner: String,
            expected: String
        ) {
            html("<p>$inner</p>").selectFirst("p")!!.textLines() shouldBe listOf(expected)
        }
    }

    @Nested
    inner class DescriptionText {
        @Test
        fun `a paragraph ends with a blank line, and a br at any depth and a list item each end a line`() {
            val content =
                html(
                    """
                    <div><p><strong>Support:</strong> Zander Hawley<br>Noah Gundersen ist ein <em>Singer-Songwriter</em>.</p>
                    <p>Line-up:<br><span>Act One<br>Act Two</span></p><ul><li>Einlass 19:00</li><li>Beginn 20:00</li></ul></div>
                    """.trimIndent()
                )

            content.descriptionText() shouldBe
                listOf(
                    "Support: Zander Hawley",
                    "Noah Gundersen ist ein Singer-Songwriter.",
                    "",
                    "Line-up:",
                    "Act One",
                    "Act Two",
                    "",
                    "- Einlass 19:00",
                    "- Beginn 20:00"
                ).joinToString("\n")
        }

        @Test
        fun `a list item opens with a dash, once, and its first text decides`() {
            html("<ul><li><p>Einlass <b>19:00</b></p></li><li> <a href=\"#\">Tickets</a></li><li><img></li></ul>").descriptionText() shouldBe
                "- Einlass 19:00\n\n- Tickets"
            html("<ul><li>Outer<ul><li>Inner</li></ul></li></ul>").descriptionText() shouldBe "- Outer\n\n- Inner"
            html("<ol><li>• typed</li><li>– typed too</li></ol>").descriptionText() shouldBe "• typed\n– typed too"
        }

        @Test
        fun `a list item keeps its emphasis after the dash`() {
            html("<ul><li><strong>Act</strong> live</li></ul>").descriptionText(keepMarkup = true) shouldBe "- **Act** live"
        }

        @Test
        fun `inline text around a block stays on its own lines, and a run of breaks counts as its strongest`() {
            html("intro<div>block</div>tail<p> </p><br><br>end").descriptionText() shouldBe "intro\nblock\ntail\n\nend"
        }

        // Event 5426: Sisyphos separates its paragraphs with `<br><br>`.
        @Test
        fun `two br in a row end a paragraph, and one ends a line`() {
            html("<p>Erstens! <br/><br/>Zweitens.<br>Drittens.</p>").descriptionText() shouldBe "Erstens!\n\nZweitens.\nDrittens."
        }

        @Test
        fun `a div of lines ends only lines, and a heading ends a paragraph`() {
            html("<div>Einlass 19:00</div><div>Beginn 20:00</div><h3>Line-up</h3>Act One").descriptionText() shouldBe
                "Einlass 19:00\nBeginn 20:00\n\nLine-up\n\nAct One"
        }

        @Test
        fun `an element with no text is null`() {
            html("<p> </p><br>").descriptionText() shouldBe null
        }

        @Test
        fun `a fragment is read the same way`() {
            descriptionTextOf("<p>One</p><p>Two &amp; three</p>") shouldBe "One\n\nTwo & three"
        }
    }

    @Nested
    inner class DescriptionTextWithMarkup {
        private fun marked(snippet: String) = html(snippet).descriptionText(keepMarkup = true)

        @Test
        fun `keeps headings, bold and italic as the Markdown subset`() {
            marked(
                """
                <div><h2>Aquabahn</h2><p>The <strong>electro</strong> series, <em>since 2016</em>.</p>
                <h3>Mechatronica</h3><p><b>Label</b> and <i>collective</i>.</p></div>
                """.trimIndent()
            ) shouldBe "## Aquabahn\n\nThe **electro** series, _since 2016_.\n\n## Mechatronica\n\n**Label** and _collective_."
        }

        @Test
        fun `off by default, so the same markup gives today's plain text`() {
            html("<h2>Aquabahn</h2><p>The <strong>electro</strong> series.</p>").descriptionText() shouldBe "Aquabahn\n\nThe electro series."
        }

        @Test
        fun `moves the whitespace inside an emphasis outside it`() {
            marked("<p>with<b> Name </b>tonight</p>") shouldBe "with **Name** tonight"
            // A space after a link inside the bold is a text node of its own (Heimathafen, #5983).
            marked("<p><b><a href=\"#\">one.com</a> </b>/<b><a href=\"#\">two.nu</a></b></p>") shouldBe "**one.com** /**two.nu**"
            // An image before the text writes a space of its own, so the marker goes beside the text (Weltwirtschaft, #5983).
            marked("<p><b><img src=\"a.jpg\">Im Rahmen</b> der Reihe</p>") shouldBe "**Im Rahmen** der Reihe"
        }

        @Test
        fun `nests bold and italic, and writes one pair for a bold inside a bold`() {
            marked("<p><b><i>both</i></b>, <i><b>both</b></i> and <b><strong>one</strong></b></p>") shouldBe
                "**_both_**, _**both**_ and **one**"
        }

        @Test
        fun `joins two emphases of one kind that touch into one span`() {
            // Orania and silent green split one bold over two elements (#6023).
            marked("<p>with <strong>Matti Klein</strong><strong>.</strong></p>") shouldBe "with **Matti Klein.**"
            marked("<p><strong>with </strong><a href=\"#\"><strong>Matti Klein</strong></a><strong>.&nbsp;</strong></p>") shouldBe "**with** **Matti Klein.**"
            marked("<p>'<strong>Mo'ong &amp; Bilawa</strong><strong>'</strong> ist</p>") shouldBe "'**Mo'ong & Bilawa'** ist"
            marked("<p><b>one</b> <b>two</b></p>") shouldBe "**one** **two**"
            marked("<p><b>one</b><br><b>two</b></p><p><b>three</b></p>") shouldBe "**one**\n**two**\n\n**three**"
        }

        @Test
        fun `moves a break at an emphasis's edge outside it`() {
            // Admiralspalast's editor ends each bold line inside the bold (#6065).
            marked("<p><strong>Live!<br></strong><strong>Auf Tour<br><br></strong>Text</p>") shouldBe "**Live!**\n**Auf Tour**\n\nText"
            marked("<p>Intro<b><br>Lead</b> text</p>") shouldBe "Intro\n**Lead** text"
            marked("<p><b><span>Name<br></span> </b>next</p>") shouldBe "**Name**\nnext"
            // Hafenbar's date, split inside its words, stays plain.
            marked("<p>Freitag<strong>, den 16.10</strong><strong>.2026<br></strong></p>") shouldBe "Freitag, den 16.10.2026"
        }

        @Test
        fun `marks each line of an emphasis that holds a break on its own`() {
            // Wabe and Pastiche break a bold title inside the bold (#6073). Each line follows the rules on its own.
            marked("<p><b>one<br>two</b></p>") shouldBe "**one**\n**two**"
            marked("<p><b>one<br>two<br></b></p>") shouldBe "**one**\n**two**"
            marked("<p><b>Foo<br>bar</b>baz</p>") shouldBe "**Foo**\nbarbaz"
            marked("<p><b><i>one<br>two</i> three</b></p>") shouldBe "**_one_**\n**_two_ three**"
            marked("<p><b><a href=\"#\">one<br>two</a></b></p>") shouldBe "**one**\n**two**"
            marked("<p><b>one<br> <br>two</b></p>") shouldBe "**one**\n\n**two**"
            marked("<p><b>*one<br>two</b></p>") shouldBe "*one\n**two**"
            // An emphasis that holds a block stays plain.
            marked("<b>one<br>two<p>three</p></b>") shouldBe "one\ntwo\n\nthree"
        }

        @Test
        fun `drops emphasis inside a heading, because the heading is already bold`() {
            marked("<h4>Line-up <strong>tonight</strong></h4>") shouldBe "## Line-up tonight"
        }

        @Test
        fun `leaves plain what could not be read back`() {
            marked("<p>Foo<b>bar</b> baz</p>") shouldBe "Foobar baz"
            marked("<p><i class=\"icon\"></i>Text <b> </b>end</p>") shouldBe "Text end"
            marked("<p><i>_already_</i></p>") shouldBe "_already_"
            marked("<h2> </h2><p>Text</p>") shouldBe "Text"
        }

        @Test
        fun `leaves plain an emphasis whose word goes on past an empty element or a parent's edge`() {
            // Pfefferberg-Theater's editor leaves both shapes (#6023).
            marked("<p><b>Otoo</b><b><span></span></b><span>ist</span></p>") shouldBe "Otooist"
            marked("<p><span><b>Echtzeit-</b></span><b>Ko</b><span><b>mposition</b>:</span></p>") shouldBe "Echtzeit-Komposition:"
            marked("<p><span><b>Name</b></span>, more</p>") shouldBe "**Name**, more"
        }

        @Test
        fun `keeps h1 and h6 plain`() {
            marked("<h1>Title</h1><h6>Small</h6>") shouldBe "Title\n\nSmall"
        }

        @Test
        fun `stripping the markup gives the plain text`() {
            val snippet = "<div><h2>Head</h2><p>A <b>bold</b> and <em>italic</em> word.<br>Next line.</p></div>"
            stripMarkup(marked(snippet)!!) shouldBe html(snippet).descriptionText()
        }
    }

    @Nested
    inner class ExtractEventSlug {
        @Test
        fun `extractEventSlug strips the path prefix and any trailing slash`() {
            extractEventSlug("https://www.lido-berlin.de/events/2026-06-15-sorry") shouldBe "2026-06-15-sorry"
            extractEventSlug("https://www.lido-berlin.de/events/2026-06-15-sorry/") shouldBe "2026-06-15-sorry"
            extractEventSlug("https://example.com/event/mucco", prefix = "/event/") shouldBe "mucco"
        }

        // The platform keeps the slug when an event moves, so a `sourceId` built from it survives
        // a reschedule that a date-derived one would not.
        @Test
        fun `extractEventSlug keeps a stale embedded date, which is what makes it stable`() {
            val slug = extractEventSlug("https://www.astra-berlin.de/events/2026-06-15-sorry")
            slug shouldBe "2026-06-15-sorry"
            parseIsoDate(slug.take(ISO_DATE_LENGTH)) shouldBe java.time.LocalDate.of(2026, 6, 15)
        }

        @Test
        fun `extractEventSlug leaves a path that does not carry the prefix`() {
            extractEventSlug("https://example.com/other/thing") shouldBe "/other/thing"
        }
    }

    @Nested
    inner class ParagraphText {
        @Test
        fun `joins the trimmed texts with a blank line between each, dropping blank ones`() {
            val el = html("""<div><p>  One  </p><p> </p><p>Two</p></div>""")
            el.select("p").paragraphText() shouldBe "One\n\nTwo"
        }

        @Test
        fun `keeps a repeated paragraph unless distinct is set`() {
            val el = html("""<div><p>Bio</p><p>Blurb</p><p>Bio</p></div>""")
            el.select("p").paragraphText() shouldBe "Bio\n\nBlurb\n\nBio"
            el.select("p").paragraphText(distinct = true) shouldBe "Bio\n\nBlurb"
        }

        @Test
        fun `returns null when every paragraph is blank or none matches`() {
            val el = html("""<div><p> </p><p>&nbsp;</p></div>""")
            el.select("p").paragraphText() shouldBe null
            el.select("h1").paragraphText() shouldBe null
        }
    }

    @Nested
    inner class CssUrlValue {
        @Test
        fun `reads the URL out of a background-image declaration`() {
            cssUrlValue("background-image: url(https://x.test/a.png); background-size: cover;") shouldBe "https://x.test/a.png"
        }

        @Test
        fun `reads the URL out of any other declaration, quoted either way`() {
            cssUrlValue("""--bg: url('https://x.test/b.png')""") shouldBe "https://x.test/b.png"
            cssUrlValue("""--bg: url("https://x.test/c.png")""") shouldBe "https://x.test/c.png"
        }

        @Test
        fun `returns null without a url value, and for the empty one a template may render`() {
            cssUrlValue("background-size: cover;") shouldBe null
            cssUrlValue("background-image: url(); background-size: cover;") shouldBe null
            cssUrlValue(null) shouldBe null
        }

        @Test
        fun `reads only the named property's url, whatever the order`() {
            val style = "--bg-mobil:url(/m.jpg); background-image:url(/d.jpg)"

            cssUrlValue(style) shouldBe "/m.jpg"
            cssUrlValue(style, "background-image") shouldBe "/d.jpg"
            cssUrlValue("Background-Image: URL('/e.jpg')", "background-image") shouldBe "/e.jpg"
            cssUrlValue("--bg: url(/f.jpg)", "background-image") shouldBe null
        }

        @Test
        fun `returns null for a value that is no address, the template token Zitadelle rendered included`() {
            cssUrlValue("--bg: url(#_CUSTOMEVENTIMAGETHUMB)") shouldBe null
            cssUrlValue("--bg: url('#_CUSTOMEVENTIMAGETHUMB')") shouldBe null
            cssUrlValue("background-image: url(data:image/png;base64,iVBORw0KGgo=)") shouldBe null
            cssUrlValue("""background-image: url("DATA:image/gif;base64,R0lGOD=")""") shouldBe null
            cssUrlValue("background-image: url('')") shouldBe null
            cssUrlValue("background-image: url(   )") shouldBe null
            cssUrlValue("--bg: url({{image}})") shouldBe null
            cssUrlValue("--bg: url('<%= thumb %>')") shouldBe null
            cssUrlValue("--bg: url(javascript:alert)") shouldBe null
        }

        @Test
        fun `keeps an absolute, protocol-relative, root-relative or relative address`() {
            cssUrlValue("--bg: url('https://x.test/a.jpg')") shouldBe "https://x.test/a.jpg"
            cssUrlValue("--bg: url(HTTPS://X.test/a.jpg)") shouldBe "HTTPS://X.test/a.jpg"
            cssUrlValue("--bg: url(http://x.test/a.jpg)") shouldBe "http://x.test/a.jpg"
            cssUrlValue("--bg: url(//cdn.x.test/a.jpg)") shouldBe "//cdn.x.test/a.jpg"
            cssUrlValue("background-image: url(/img/a.jpg)") shouldBe "/img/a.jpg"
            cssUrlValue("background-image: url(images/events/a.jpg)") shouldBe "images/events/a.jpg"
        }

        @Test
        fun `trims the whitespace around the address, inside quotes or out`() {
            cssUrlValue("--bg: url(  https://x.test/a.jpg  )") shouldBe "https://x.test/a.jpg"
            cssUrlValue("""--bg: url( " https://x.test/b.jpg " )""") shouldBe "https://x.test/b.jpg"
            cssUrlValue("--bg: url( '/c.jpg' )") shouldBe "/c.jpg"
        }

        @Test
        fun `keeps a hash inside a real address's query or fragment`() {
            cssUrlValue("--bg: url('https://x.test/a.jpg?v=2#crop')") shouldBe "https://x.test/a.jpg?v=2#crop"
            cssUrlValue("background-image: url(/a.jpg#x)") shouldBe "/a.jpg#x"
        }
    }

    @Test
    fun `ogImageUrl reads an absolute og image, trimmed, and nothing else`() {
        Jsoup.parse("""<meta property="og:image" content=" https://venue.example/p.jpg ">""").ogImageUrl() shouldBe "https://venue.example/p.jpg"
        Jsoup.parse("""<meta property="og:image" content="/p.jpg">""").ogImageUrl() shouldBe null
        Jsoup.parse("""<meta property="og:image" content="">""").ogImageUrl() shouldBe null
        Jsoup.parse("<p>no meta</p>").ogImageUrl() shouldBe null
    }

    @Test
    fun `drops the WordPress size suffix and keeps a name that only holds digits`() {
        "https://example.de/wp-content/uploads/2026/11/poster-300x200.jpg".withoutThumbnailSize() shouldBe
            "https://example.de/wp-content/uploads/2026/11/poster.jpg"
        "https://example.de/wp-content/uploads/2026/11/poster-2026.jpg".withoutThumbnailSize() shouldBe
            "https://example.de/wp-content/uploads/2026/11/poster-2026.jpg"
    }
}

private const val QUERY_MODE = "jsoup.queryMode"
