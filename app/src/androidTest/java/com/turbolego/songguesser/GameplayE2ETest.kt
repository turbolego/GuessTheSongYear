package com.turbolego.songguesser

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.openActionBarOverflowOrOptionsMenu
import androidx.test.espresso.NoMatchingViewException
import androidx.test.espresso.ViewAssertion
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end gameplay coverage. These tests interact with the rendered activity
 * instead of calling fragment methods, so countdown, input, reveal, multiplayer
 * navigation, and Arcade turn state are tested together.
 *
 * Deterministic video selection: debug builds honour the
 * [VideoPlayerFragment.EXTRA_FORCE_VIDEO_ID] intent extra, so scoring/hint
 * assertions do not depend on the random song queue.
 */
@RunWith(AndroidJUnit4::class)
class GameplayE2ETest {

    private lateinit var appContext: Context

    @Before
    fun resetPersistentState() {
        appContext = InstrumentationRegistry.getInstrumentation().targetContext
        appContext.getSharedPreferences("game_preferences", Context.MODE_PRIVATE).edit().clear().commit()
        appContext.getSharedPreferences("play_history", Context.MODE_PRIVATE).edit().clear().commit()
        appContext.getSharedPreferences("player_statistics", Context.MODE_PRIVATE).edit().clear().commit()
        appContext.getSharedPreferences("video_source_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        MultiPlayerManager.clear()
    }

    @After
    fun clearPlayers() {
        MultiPlayerManager.clear()
    }

    @Test
    fun soloRound_acceptsGuess_revealsAnswer_andAllowsNextRound() {
        ActivityScenario.launch<MainActivity>(testIntent()).use {
            waitForCountdown()

            onView(withId(R.id.editTextGuess)).check(matches(isDisplayed()))
            onView(withId(R.id.editTextGuess)).check(matches(isEnabled()))
            onView(withId(R.id.editTextGuess)).perform(replaceText("1999"))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())

            onView(withId(R.id.textViewFeedback)).check(matches(isDisplayed()))
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))
        }
    }

    @Test
    fun arcadeRound_revealsSinglePlayerResult_thenRotatesToNextPlayer() {
        GamePreferences.savePlayerNames(appContext, listOf("A", "B"))
        GamePreferences.setGameMode(appContext, GameMode.ARCADE)

        ActivityScenario.launch<MainActivity>(testIntent()).use {
            openActionBarOverflowOrOptionsMenu(appContext)
            onView(withText(R.string.menu_local_multiplayer)).perform(click())
            onView(withId(R.id.buttonStartGame)).check(matches(isEnabled()))
            onView(withId(R.id.buttonStartGame)).perform(click())

            waitForCountdown()
            onView(withId(R.id.textViewArcadeTurn)).check(matches(isDisplayed()))
            onView(withId(R.id.textViewArcadeTurn)).check(matches(withText(containsString("A"))))
            onView(withId(R.id.editTextGuess)).perform(replaceText("2000"))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))

            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).perform(click())
            waitForCountdown()
            onView(withId(R.id.textViewArcadeTurn)).check(matches(withText(containsString("B"))))
        }
    }

    @Test
    fun wrongGuess_revealsAnswerHintAndKeepsScore() {
        val entry = sampleEntry()
        // A year at the opposite end of the range is far enough to score 0.
        val wrongYear = if (entry.year < 1990) 2025 else 1960

        ActivityScenario.launch<MainActivity>(forcedIntent(entry)).use {
            waitForCountdown()
            val expectedScore = readText(R.id.textViewScore)

            onView(withId(R.id.textViewScore)).check(matches(withText(expectedScore)))

            onView(withId(R.id.editTextGuess)).perform(replaceText(wrongYear.toString()))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())

            onView(withId(R.id.textViewFeedback)).check(matches(isDisplayed()))
            onView(withId(R.id.textViewFeedback)).check(matches(withText(containsString(entry.year.toString()))))
            onView(withId(R.id.textViewHint)).check(matches(isDisplayed()))
            onView(withId(R.id.textViewHint)).check(matches(withText(containsString(((entry.year / 10) * 10).toString()))))
            // a wrong guess must not move the score
            onView(withId(R.id.textViewScore)).check(matches(withText(expectedScore)))

            // next round keeps the score and clears the board
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).perform(click())
            waitForCountdown()
            onView(withId(R.id.textViewScore)).check(matches(withText(expectedScore)))
            onView(withId(R.id.textViewFeedback)).check(matches(not(isDisplayed())))
        }
    }

    @Test
    fun correctGuess_increasesScoreAndRevealsAnswer() {
        val entry = sampleEntry()

        ActivityScenario.launch<MainActivity>(forcedIntent(entry)).use {
            waitForCountdown()
            val expectedScore = readText(R.id.textViewScore)

            onView(withId(R.id.textViewScore)).check(matches(withText(expectedScore)))

            onView(withId(R.id.editTextGuess)).perform(replaceText(entry.year.toString()))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())

            onView(withId(R.id.textViewFeedback)).check(matches(isDisplayed()))
            onView(withId(R.id.textViewHint)).check(matches(withText(containsString(((entry.year / 10) * 10).toString()))))

            val scoreText = readText(R.id.textViewScore)
            val value = Regex("\\d+").find(scoreText)!!.value.toInt()
            assertTrue("score should increase after a correct guess, was $scoreText", value > 0)
        }
    }

    @Test
    fun twoCorrectRounds_accumulateScoreAndStreak() {
        val first = sampleEntry()
        val second = sampleEntryExcept(first)

        ActivityScenario.launch<MainActivity>(forcedIntent(first, second)).use {
            waitForCountdown()
            onView(withId(R.id.textViewStreak)).check(matches(withText("Streak: 0")))

            onView(withId(R.id.editTextGuess)).perform(replaceText(first.year.toString()))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())

            onView(withId(R.id.textViewStreak)).check(matches(withText("Streak: 1")))
            val score1 = numberValue(readText(R.id.textViewScore))
            assertTrue("first correct guess should score points, was $score1", score1 > 0)

            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).perform(click())
            waitForCountdown()

            onView(withId(R.id.editTextGuess)).perform(replaceText(second.year.toString()))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())

            onView(withId(R.id.textViewStreak)).check(matches(withText("Streak: 2")))
            val score2 = numberValue(readText(R.id.textViewScore))
            assertTrue("score should accumulate across correct rounds: $score1 -> $score2", score2 > score1)
        }
    }

    private data class PlayRound(
        val entry: VideoProvider.VideoEntry,
        val guess: Int,
        val isWrong: Boolean
    )

    @Test
    fun fullWorkflow_menuTwoRoundPlaythrough_stopsAtThreePoints() {
        val wrongEntry = sampleEntry()
        val wrongYear = if (wrongEntry.year < 1990) 2025 else 1960
        val nearEntry = sampleEntryExcept(wrongEntry)
        // 15 years off lands in the new partial-credit tier (2 x 1.5 = 3 on MEDIUM).
        val nearYear = if (nearEntry.year >= 1975) nearEntry.year - 15 else nearEntry.year + 15
        val rounds = listOf(
            PlayRound(wrongEntry, wrongYear, isWrong = true),
            PlayRound(nearEntry, nearYear, isWrong = false)
        )

        ActivityScenario.launch<MainActivity>(forcedIntent(wrongEntry, nearEntry)).use { scenario ->
            // Exercise the app menu: Difficulty -> Medium, then play to 3 points.
            val labels = mutableListOf<String>()
            scenario.onActivity { a: MainActivity ->
                labels.add(a.getString(R.string.menu_difficulty))
                labels.add(a.getString(R.string.difficulty_medium))
                Unit
            }
            openActionBarOverflowOrOptionsMenu(appContext)
            onView(withText(labels[0])).perform(click())
            onView(withText(labels[1])).perform(click())

            var score = 0
            var played = 0
            var reachedThree = false

            for (round in rounds) {
                waitForCountdown()
                awaitVfxIdle(scenario)
                assertEquals(
                    "score should persist before round ${played + 1}",
                    score,
                    numberValue(readText(R.id.textViewScore))
                )

                val vfxEnd = armVfxEndListener(scenario)
                onView(withId(R.id.editTextGuess)).perform(replaceText(round.guess.toString()))
                closeSoftKeyboard()
                onView(withId(R.id.buttonGuess)).perform(click())
                awaitVfxEnd(vfxEnd)

                // Wait for the result UI before reading the score; the score is
                // updated by the same result flow, not synchronously with the click.
                onView(withId(R.id.textViewHint)).check(matches(isDisplayed()))
                onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))
                val newScore = numberValue(readText(R.id.textViewScore))
                if (round.isWrong) {
                    assertEquals("a wrong guess must not add points", score, newScore)
                    onView(withId(R.id.textViewFeedback)).check(
                        matches(withText(containsString(round.entry.year.toString())))
                    )
                } else {
                    // The 15-off guess is the 11-20 partial tier: 2 x 1.5 = 3 on MEDIUM.
                    assertEquals("a partial-credit round should reach 3 points", 3, newScore)
                }
                onView(withId(R.id.textViewHint)).check(
                    matches(withText(containsString(((round.entry.year / 10) * 10).toString())))
                )
                // the sakuga-style VFX overlay animates the result and returns to idle
                onView(withId(R.id.vfxOverlay)).check(matches(isDisplayed()))

                score = newScore
                played++
                if (score >= 3) {
                    reachedThree = true
                    break
                }
                onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).perform(click())
            }

            assertTrue("playthrough should reach 3 points after $played round(s)", reachedThree)
            assertEquals("playthrough should stop at exactly 3 points", 3, score)
        }
    }

    @Test
    fun easyDifficulty_offBySix_awardsFivePoints() {
        val entry = sampleEntry()
        val guess = if (entry.year >= 1970) entry.year - 6 else entry.year + 6
        ActivityScenario.launch<MainActivity>(forcedIntent(entry)).use { scenario ->
            waitForCountdown()
            val labels = mutableListOf<String>()
            scenario.onActivity { a: MainActivity ->
                labels.add(a.getString(R.string.menu_difficulty))
                labels.add(a.getString(R.string.difficulty_easy))
                Unit
            }
            val difficultyLabel = labels[0]
            val easyLabel = labels[1]

            openActionBarOverflowOrOptionsMenu(appContext)
            onView(withText(difficultyLabel)).perform(click())
            onView(withText(easyLabel)).perform(click())

            val scoreBefore = numberValue(readText(R.id.textViewScore))
            onView(withId(R.id.editTextGuess)).perform(replaceText(guess.toString()))
            closeSoftKeyboard()
            onView(withId(R.id.buttonGuess)).perform(click())

            val scoreAfter = numberValue(readText(R.id.textViewScore))
            assertEquals(
                "EASY off-by-six should award a 5-point delta, was $scoreBefore -> $scoreAfter",
                5,
                scoreAfter - scoreBefore
            )
            onView(withId(R.id.textViewFeedback)).check(matches(isDisplayed()))
            onView(withId(R.id.textViewHint)).check(matches(isDisplayed()))
        }
    }

    private fun forcedIntent(vararg entries: VideoProvider.VideoEntry): Intent =
        Intent(appContext, MainActivity::class.java)
            .putExtra(VideoPlayerFragment.EXTRA_FORCE_VIDEO_IDS, entries.joinToString(",") { it.id })
            .putExtra(VideoPlayerFragment.EXTRA_SUPPRESS_PLAYER_AUTO_ADVANCE, true)

    private fun testIntent(): Intent =
        Intent(appContext, MainActivity::class.java)
            .putExtra(VideoPlayerFragment.EXTRA_SUPPRESS_PLAYER_AUTO_ADVANCE, true)

    private fun sampleEntry(): VideoProvider.VideoEntry {
        VideoProvider.load(appContext)
        return VideoProvider.getAllEntries().firstOrNull { it.year in 1960..2025 && it.id.isNotBlank() }
            ?: error("default video list is empty")
    }

    private fun sampleEntryExcept(first: VideoProvider.VideoEntry): VideoProvider.VideoEntry {
        VideoProvider.load(appContext)
        return VideoProvider.getAllEntries().firstOrNull {
            it.year in 1960..2025 && it.id.isNotBlank() && it.id != first.id
        } ?: error("no second video available")
    }

    private fun numberValue(text: String): Int =
        Regex("\\d+").find(text)?.value?.toInt()
            ?: throw AssertionError("Expected a number in score text but was: '$text'")

    private fun waitForCountdown(timeoutMs: Long = 10_000) {
        // Poll instead of a fixed sleep: forced-video loads can delay the start.
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            try {
                onView(withId(R.id.editTextGuess)).check(matches(isEnabled()))
                return
            } catch (_: AssertionError) {
                SystemClock.sleep(100)
            }
        }
        throw AssertionError("guess field did not become enabled in time")
    }

    /** Reads a view's current text; fails loudly if the view is missing or has no text. */
    private fun readText(id: Int): String {
        var value: String? = null
        onView(withId(id)).check(object : ViewAssertion {
            override fun check(view: View?, noViewFound: NoMatchingViewException?) {
                if (noViewFound != null) throw noViewFound
                val textView = view as? TextView
                    ?: throw AssertionError("View 0x${id.toString(16)} is not a TextView")
                value = textView.text?.toString()
                    ?: throw AssertionError("View 0x${id.toString(16)} has no text")
            }
        })
        return value ?: throw AssertionError("View 0x${id.toString(16)} returned no text")
    }

    /** Waits until the VFX overlay has no running animation, so a stale transition can't satisfy a new assertion. */
    private fun awaitVfxIdle(scenario: ActivityScenario<MainActivity>, timeoutMs: Long = 5_000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            var idle = false
            scenario.onActivity { a: MainActivity ->
                idle = a.findViewById<VfxOverlayView>(R.id.vfxOverlay).isIdle
            }
            if (idle) return
            SystemClock.sleep(50)
        }
        throw AssertionError("VFX overlay did not become idle in time")
    }

    /** Arms the overlay's animation-end signal; returns a latch to await after the action. */
    private fun armVfxEndListener(scenario: ActivityScenario<MainActivity>): CountDownLatch {
        val end = CountDownLatch(1)
        scenario.onActivity { a: MainActivity ->
            a.findViewById<VfxOverlayView>(R.id.vfxOverlay).onAnimationEnd = { end.countDown() }
        }
        return end
    }

    private fun awaitVfxEnd(end: CountDownLatch, timeoutMs: Long = 5_000) {
        if (!end.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw AssertionError("VFX animation did not complete within ${timeoutMs}ms")
        }
    }
}
