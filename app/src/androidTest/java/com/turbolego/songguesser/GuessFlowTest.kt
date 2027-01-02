package com.turbolego.songguesser

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.LargeTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Basic keyboard flow: type a year, guess, and see the hint/next controls.
 * Deterministic scoring is covered by GameplayE2ETest; this keeps the plain
 * UI path exercised without the forced-video seam.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class GuessFlowTest {

    private val prefs = listOf("game_preferences", "play_history", "player_statistics", "video_source_prefs")

    @Before
    fun resetPersistentState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        prefs.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        MultiPlayerManager.clear()
    }

    @After
    fun clearPlayers() {
        MultiPlayerManager.clear()
    }

    @Test
    fun enterYearAndGuess_showsHintAndNextVideo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.putExtra(VideoPlayerFragment.EXTRA_SUPPRESS_PLAYER_AUTO_ADVANCE, true)

        ActivityScenario.launch<MainActivity>(intent).use {
            waitUntilEnabled()
            onView(withId(R.id.editTextGuess)).perform(replaceText("2024"))
            onView(withId(R.id.buttonGuess)).perform(click())

            onView(withId(R.id.textViewHint)).check(matches(isDisplayed()))
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))
        }
    }

    private fun waitUntilEnabled(timeoutMs: Long = 10_000) {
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
}
