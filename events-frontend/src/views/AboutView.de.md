<script lang="ts" setup>
/**
 * „Über das Projekt“ — deutsche Fassung von `AboutView.en.md`.
 *
 * Written rather than translated. The beta section is brand voice, not neutral prose
 * (BRANDING.md §8), and a literal rendering of *"still finding its feet"* or
 * *"the nights worth showing up for"* reads as a machine translation of an English site — which
 * is the one thing the page is there to disprove.
 *
 * Markdown, like the English version; its header says how the `<section>` blocks work.
 */
import { RouterLink } from 'vue-router'
import ProsePage from '@/components/ProsePage.vue'
import SectionLabel from '@/components/SectionLabel.vue'
import { useLocalePath } from '@/composables/useLocalePath'
import { feedbackMailto } from '@/lib/feedback'
import { CONTROLLER } from '@/lib/legal'
import { KOFI_URL } from '@/lib/links'

const localePath = useLocalePath()
</script>

<ProsePage>

# Über das Projekt

<div class="space-y-4 text-muted-foreground">

Event Junkie ist dein Überblick über das, was in Berlin und Umgebung läuft: Konzerte, Clubnächte, Comedy, Festivals und mehr in einem Feed, auf großen Bühnen und in kleinen Hinterzimmern.

Stöbere durch alles und plan im Kalender deine Woche. So findest du die Abende, für die es sich lohnt, rauszugehen.

</div>

<!-- Das Inhaltsverzeichnis. Jeder Link nennt die id einer <section> weiter unten; AboutToc.spec.ts hält beide gleich.
     RouterLink vergleicht den Pfad, nicht den Hash: Ohne `:aria-current` wäre jeder Link die aktuelle Seite (#7469). -->
<nav aria-label="Auf dieser Seite" data-testid="about-toc">
  <SectionLabel as="p">Auf dieser Seite</SectionLabel>
  <ul class="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-body">
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#what' }">Was du hier findest</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#why' }">Warum es das gibt</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#berlin' }">Warum Berlin</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#ai' }">Mit KI-Agenten gebaut</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#install' }">Als App installieren</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#help' }">Mithelfen</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#support' }">Laufende Kosten</RouterLink></li>
    <li><RouterLink :aria-current="undefined" :to="{ hash: '#beta' }">Warum da „beta“ steht</RouterLink></li>
  </ul>
</nav>

<section id="what" class="scroll-mt-8">

## Was du hier findest

Die Regel ist einfach: **Was in Berlin und Umgebung abends auf einer Bühne stattfindet, gehört hierher.** Umgebung heißt: der VBB-Tarifbereich Berlin ABC, also auch Potsdam und der Rest vom Speckgürtel. Nicht nur Livemusik, und ganz sicher nicht nur Techno. Den größten Teil machen Konzerte und Clubnächte aus, danach kommen Stand-up und Kabarett. Dazu Festivals, Bühnenshows, Lesungen und Spoken Word, Filmvorführungen und Open-Air-Kino, Ausstellungen von der Eröffnung bis zum letzten Tag und ab und zu ein Kneipenquiz.

Was für ein Abend es ist, sagt uns die Location – und so übernehmen wir es. Punk, Jazz, Indie, Metal, Klassik-Crossover, Drag und Singer-Songwriter-Abende stehen im selben Feed wie die Clubtermine.

**Ein paar Dinge fehlen mit Absicht:**

- **Sport**, auch in den Arenen, in denen sonst Konzerte laufen. Wegen eines Basketballspiels bist du nicht hier, und neben dem Sport würden die Konzerte untergehen.
- **Führungen, Workshops und Kurse** wie Yoga. Dort lernst oder übst du etwas, statt einen Abend zu erleben.
- **Messen und Kongresse.**
- **Vorstellungen nur für Kita- und Schulgruppen**, etwa das Puppentheater am Vormittag, das nur Gruppen buchen können. Kindertheater und Familienkonzerte für alle stehen auf einer eigenen Seite, „Für Kinder“, verlinkt im Footer.
- **Reine Livestreams.** Dafür gibt es keinen Ort, an den du gehen kannst.
- **Klassische Konzerte, vorerst.** Ein Orchester mit Dirigent\*in und Solist\*innen passt nicht in ein Modell, das auf Headliner und Support ausgelegt ist. Das ist ein „noch nicht“, und die Frage steht auf meiner Liste.

</section>

<section id="why" class="scroll-mt-8">

## Warum es das gibt

Weil ich **die Event-App bauen wollte, die Berlin verdient.**

Angefangen hat das lange vor dem Code. Ich war jahrelang auf Indie-Partys und Konzerten unterwegs und habe dafür jede Woche die Seiten meiner Lieblingsclubs von Hand abgeklappert, eine nach der anderen. Resident Advisor kannte ich damals noch nicht, und ob dort eine Indie-Party in einem kleinen Club überhaupt aufgetaucht wäre, ist eine andere Frage.

Berlins Szene ist riesig und verstreut. Was läuft, steht auf Dutzenden Websites von Locations und Veranstaltern, jede mit eigenem Layout und eigenen Lücken. Eine ganz normale Frage wie _Was läuft dieses Wochenende in meiner Nähe, in meinem Genre, und was kann ich mir leisten?_ heißt: ein Dutzend Browser-Tabs und viel Raten. Die Informationen sind alle da. Sie stehen nur nirgends zusammen.

Die bestehenden Angebote lösen jeweils nur einen Teil davon. **Resident Advisor** ist stark bei elektronischer Musik, aber einen Abend in einer Punkkneipe in Friedrichshain oder in einem Kabarettsaal in Wilmersdorf hat es nicht im Blick. **Bandsintown und Songkick** folgen _Künstler\*innen_. Das hilft, wenn du schon weißt, wen du sehen willst, aber gar nicht, wenn du wissen willst, was am Donnerstag los ist. Ticketportale zeigen, was sie verkaufen. Abende mit freiem Eintritt oder nur Abendkasse fehlen dort, genauso wie die kleinen Läden, die noch nie ein Ticket online verkauft haben.

Keins davon bietet, was eigentlich fehlt: **ein Feed für alles**, für jede Art von Location und jedes Genre, ob umsonst oder mit Ticket. Du filterst nach dem, was für dich sowieso zählt (heute Abend, in der Nähe, dein Genre, unter 15 €). Jeder Eintrag verlinkt auf die Seite der Location: Dort gibt es die Tickets, und dort steht, was am Ende gilt.

Ich habe es mehrmals versucht, aber als Hobbyprojekt neben allem anderen war es für eine Person jedes Mal zu viel Arbeit. Mit KI-Agenten geht es jetzt.

</section>

<section id="berlin" class="scroll-mt-8">

## Warum Berlin

Berlin ist eine der besten Städte der Welt. Nicht immer sauber, ziemlich verrückt, arm, aber sexy. Vor allem ist es ein Ort, an dem man frei leben und der Mensch sein kann, der man ist. Diese Stadt ist divers und bunt, und abends hört das nicht auf, sondern fängt erst richtig an.

Die Clubkultur, die daraus entstanden ist, gibt es so kein zweites Mal. Seit 2024 steht die [Technokultur in Berlin](https://www.unesco.de/staette/technokultur-in-berlin/) im bundesweiten Verzeichnis des immateriellen Kulturerbes. Das Verzeichnis führt keine Gebäude, sondern gelebte Kultur. Und was gelebt wird, kann auch verschwinden.

Genau das passiert gerade. Die [Clubcommission](https://www.clubcommission.de/), der Verband der Berliner Clubkultur, nennt es [Clubsterben](https://www.clubcommission.de/pressemitteilung-clubsterben-ist-wieder-an-der-tagesordnung/): steigende Mieten, wegfallende Räume, Häuser, die nach Jahrzehnten zumachen. Eine Location, die niemand mehr findet, ist dabei nicht das größte Problem. Aber sie ist eines, an dem ich etwas ändern kann.

Am sichtbarsten ist das beim Weiterbau der A100: Die geplante Verlängerung führt durch Treptow, direkt an Clubs und Kulturorten vorbei. Dagegen kämpft [A100 Wegbassen](https://a100-wegbassen.de/), ein Bündnis aus Clubs, Nachbarschaftsinitiativen und Klimagruppen. Es fordert, den Weiterbau zu stoppen, und organisiert dafür Demos und Raves.

Ich möchte etwas zurückgeben. Wenn diese Website dazu führt, dass ein paar Leute in einem kleinen Laden landen, von dem sie noch nie gehört haben, hat sie ihren Zweck erfüllt. Die großen Namen findet man auch ohne mich, die anderen nicht.

Hilft das wirklich? Braucht das jemand? Ich weiß es nicht. Aber ich will es versuchen. Am Leben halten wir die Clubkultur ohnehin nur gemeinsam, Abend für Abend, indem wir hingehen.

</section>

<section id="ai" class="scroll-mt-8">

## Mit KI-Agenten gebaut

Ich habe das auch gebaut, um zu lernen, vor allem über **KI-gestützte Entwicklung**. Der größte Teil des Codes hier stammt von KI-Agenten (hauptsächlich [Claude Code](https://claude.com/claude-code)). Die Vision, die Produktentscheidungen, die Architektur und die Prioritäten sind meine. Die Agenten setzen sie um, und ich prüfe jede Änderung, bevor sie übernommen wird.

Ich erzähle das, weil genau hier der spannende Teil liegt. Erst an einem echten Projekt mit Nutzer\*innen und realen Grenzen merkt man, was diese Arbeitsweise gut kann und wo weiter ein Mensch hinschauen muss. Das Ganze ist [öffentlich auf GitHub](https://github.com/enorm-labs/event-junkie), Konventionen und Prompts inklusive, falls du sehen willst, wie es gemacht wurde.

</section>

<!-- Der Link „Als App installieren“ im Footer führt hierher, wenn der Browser keinen eigenen
     Installationsdialog anbietet (#2727). Die id ist in beiden Sprachfassungen dieselbe. -->
<section id="install" class="scroll-mt-8">

## Als App installieren

Event Junkie läuft auch als App: mit eigenem Icon auf dem Homescreen, im eigenen Fenster, ohne Browserleiste drumherum. Es ist dieselbe Website, du lädst also nichts aus einem Store und musst nichts aktualisieren.

**iPhone und iPad:** Öffne die Seite in Safari, tippe auf Teilen und dann auf _Zum Home-Bildschirm_.

**Android:** Öffne das Browsermenü (⋮) und tippe auf _App installieren_ oder _Zum Startbildschirm hinzufügen_.

**Computer:** Klick in Chrome oder Edge auf das Installationssymbol rechts in der Adressleiste. Firefox und Safari können eine Website am Computer nicht als App installieren.

</section>

<!-- Die Seite einer Location ohne Foto verlinkt hierher (#4630). Die id ist in beiden Sprachfassungen dieselbe. -->
<section id="help" class="scroll-mt-8">

## Mithelfen

Zwei Dinge bekomme ich von keiner Website, und vielleicht hast du sie: die Spielzeiten eines Abends und ein Foto einer Location.

**Spielzeiten.** Viele Clubs posten erst am Tag selbst auf Instagram, wer wann spielt. Wenn du so einen Post siehst, schick ihn an <a :href="feedbackMailto('Spielzeiten')">{{ CONTROLLER.email }}</a>, als Text oder als Screenshot, mit dem Link zum Event hier. Ich trage die Zeiten von Hand ein. Du betreibst einen Club oder veranstaltest Partys? Dann schick mir deine Spielzeiten am besten jede Woche. Das hilft am meisten.

**Fotos von Locations.** Lade dein eigenes Foto der Location bei [Wikimedia Commons](https://commons.wikimedia.org/wiki/Special:UploadWizard?uselang=de) hoch, unter CC BY-SA 4.0 oder CC0, und schick den Link an <a :href="feedbackMailto('Foto einer Location')">{{ CONTROLLER.email }}</a>. Die Seite der Location nennt dich mit dem Namen, den du dort gewählt hast. So bleibt das Foto auch für Wikipedia und OpenStreetMap frei, und ich muss keine Datei bei mir speichern.

Was ein Foto braucht:

- **Das Gebäude von außen, von der Straße aus fotografiert.** Nie von innen: Viele Clubs erlauben keine Fotos, und frei zeigen darf man ein Gebäude nur so, wie man es von der Straße aus sieht.
- **Keine Menschen, die man erkennen kann.**
- **Dein eigenes Foto.** Kein Flyer, kein Screenshot und kein Bild von der Website der Location.
- **Querformat, mindestens 1600 Pixel breit**, scharf, ohne Wasserzeichen und ohne Text.

</section>

<!-- „Event Junkie unterstützen“ im Footer verlinkt hierher (#480). Die id ist in beiden Sprachfassungen dieselbe. -->
<section id="support" class="scroll-mt-8">

## Laufende Kosten

Der Betrieb von Event Junkie kostet rund 50 € im Monat: die Server, die Domains und die Postanschrift, die das Impressum verlangt. Ich bezahle das selbst.

Wenn dir die Seite etwas wert ist, kannst du bei <a :href="KOFI_URL">Ko-fi</a> etwas beitragen. Jede Spende fließt in diese Kosten. Eine Gegenleistung gibt es nicht: Alles auf Event Junkie bleibt für alle kostenlos, ohne Werbung und ohne bezahlte Platzierungen. Spenden sind nicht steuerlich absetzbar, denn Event Junkie ist nicht gemeinnützig.

</section>

<!-- Das Beta-Abzeichen im Header verlinkt hierher. `scroll-mt` hält die Überschrift frei vom
     Header, wenn der Anker angesprungen wird. Die id muss `beta` bleiben: sie ist in beiden
     Sprachfassungen dasselbe Ziel. -->
<section id="beta" class="scroll-mt-8">

## Warum da „beta“ steht

Event Junkie funktioniert, und ich nutze es selbst jede Woche. „beta“ steht trotzdem noch da, weil die Daten noch nicht immer stimmen.

- **Die Abdeckung ist breit, aber nicht vollständig.** Jede Location, die ich kenne und die ihr Programm online veröffentlicht, wird importiert. Eine Location, die ihre Abende nur in sozialen Medien ankündigt, oder eine, die ich noch nicht gefunden habe, fehlt. Wenn bei Event Junkie wenig los ist, heißt das also nicht, dass in Berlin wenig los ist.
- **Details können falsch oder veraltet sein.** Der Importer liest die Events automatisch von den Websites der Locations. Wird eine Show verlegt, ist sie ausverkauft oder fällt sie aus, erfährt er das erst beim nächsten Durchlauf. Frag im Zweifel bei der Location nach, bevor du losziehst.
- **Manches ändert sich ohne Ankündigung.** Seiten, Filter und die Daten dahinter sind noch in Bewegung.

Was „beta“ _nicht_ heißt: Das hier ist keine Testphase, nach der du zahlen musst. Es werden keine Daten über dich verkauft oder weitergegeben, und nichts trackt dich. Das steht auch in der Kurzfassung ganz oben auf der <RouterLink :to="localePath('/legal/privacy')">Datenschutzseite</RouterLink>.

Etwas gefunden, das nicht stimmt? Sag mir Bescheid, dann ist es am schnellsten korrigiert. Schreib an <a :href="feedbackMailto('Feedback zu Event Junkie')">{{ CONTROLLER.email }}</a>, ganz ohne Konto, oder [melde den Fehler auf GitHub](https://github.com/enorm-labs/event-junkie/issues/new/choose). Was sich zuletzt geändert hat, steht auf der [Releases-Seite auf GitHub](https://github.com/enorm-labs/event-junkie/releases).

</section>

</ProsePage>
