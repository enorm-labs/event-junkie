# Quiz nights in Berlin

The `QUIZ` event type: pub quizzes and game nights ([EVENT_SCOPE.md](../EVENT_SCOPE.md)). A quiz post or a weekly post with a quiz reads this
note.

## The format

- A quizmaster asks questions in rounds, and teams of friends write the answers. Many quizzes have a picture round and a music round.
- Berlin has quizzes in English and in German. The English quizzes are for the many international residents.
- Some quizzes have a theme, announced before the night, such as a music quiz or a film quiz.
- **Quizcarraldo** runs English quizzes at several venues in the city.
- A game night is not a quiz. Guests play board games, and there is no quizmaster.

Sources: [The Berliner, pub quizzes](https://www.the-berliner.com/berlin/pub-quizzes-bar-trivia-games-teams-queer-news-sports-fun-games/) · [visitBerlin, Quizcarraldo](https://www.visitberlin.de/en/event/pub-quiz-quizcarraldo)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- There were about 45 quiz nights. Most were on Wednesday or Thursday, and most started at 19:00 or 20:00.
- ART Stalker, The Playce, Alte Kantine and Cassiopeia listed the most.
- The series with the most dates were SOOT Game Night, Quiz Night Show, Quizcarraldo, Quiztape and Musikquiz Moabit.
- About a third were free. A paid quiz cost a few euros.
- Almost every quiz had no spoken language set. Check the title and the venue's page before a caption says English or German.

```text
GET https://event-junkie.de/api/events?eventType=QUIZ&from=2027-01-01&to=2027-04-30&size=100&page=0
```

Checked: 2026-12-26

## The rules for a post

- Say the language of each quiz. It is the first thing a reader wants to know.
- A quiz is a weekday event. It fits a `week` post better than a `weekend` post.
