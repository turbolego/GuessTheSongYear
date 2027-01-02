package com.turbolego.songguesser

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.BaseMatcher
import org.hamcrest.Description
import org.hamcrest.Matchers.not
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * One journey: pick a year in the wheel, submit, advance, and confirm the next
 * round is reset. Single test because the fragment keeps in-memory round state
 * (hasGuessedThisRound) that must not leak between tests.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class PickerRoundE2ETest {

    private val prefs = listOf(
        "game_preferences", "play_history", "player_statistics", "video_source_prefs"
    )

    @Before
    fun resetPersistentState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        prefs.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        MultiPlayerManager.clear()
    }

    @Test
    fun pickerGuess_thenNextRound_resetsAndAcceptsNewGuess() {
        ActivityScenario.launch(
            Intent(InstrumentationRegistry.getInstrumentation().targetContext, MainActivity::class.java)
                .putExtra(VideoPlayerFragment.EXTRA_SUPPRESS_PLAYER_AUTO_ADVANCE, true)
        ).use {
            prepareFreshRound()
            waitUntilEnabled()

            // empty input disables the guess button
            onView(withId(R.id.buttonGuess)).check(matches(not(isEnabled())))

            // --- year picker ---
            onView(withId(R.id.buttonYearPicker)).perform(click())
            onView(withId(R.id.numberPickerYear)).check(matches(isDisplayed()))
            onView(withId(R.id.buttonGuess)).check(matches(not(isDisplayed())))

            onView(withId(R.id.buttonYearPicker)).perform(click())
            onView(withId(R.id.editTextGuess)).check(matches(isDisplayed()))
            onView(withId(R.id.editTextGuess)).check(matches(fourDigitYear()))
            onView(withId(R.id.buttonGuess)).check(matches(isEnabled()))

            // --- first guess ---
            onView(withId(R.id.buttonGuess)).perform(click())
            onView(withId(R.id.textViewFeedback)).check(matches(isDisplayed()))
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))

            // --- next round resets everything ---
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).perform(click())
            waitUntilEnabled()
            onView(withId(R.id.textViewFeedback)).check(matches(not(isDisplayed())))
            onView(withId(R.id.textViewHint)).check(matches(not(isDisplayed())))
            onView(withId(R.id.editTextGuess)).check(matches(emptyText()))
            onView(withId(R.id.buttonGuess)).check(matches(not(isEnabled())))

            // --- second round accepts a new guess ---
            onView(withId(R.id.editTextGuess)).perform(replaceText("2021"))
            closeSoftKeyboard()
            onView(withId(R.id.editTextGuess)).check(matches(fourDigitYear()))
            onView(withId(R.id.buttonGuess)).check(matches(isEnabled()))
            onView(withId(R.id.buttonGuess)).perform(click())
            onView(withId(R.id.textViewFeedback)).check(matches(isDisplayed()))
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))
        }
    }

    private fun prepareFreshRound() {
        // If a previous test left a revealed round on screen, advance it so the
        // fragment's hasGuessedThisRound flag is reset before this test starts.
        try {
            onView(withId(R.id.buttonNextVideo)).perform(scrollTo())
            onView(withId(R.id.buttonNextVideo)).perform(click())
        } catch (_: Throwable) {
            // fresh round already
        }
        waitUntilEnabled()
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

    private fun fourDigitYear(): BaseMatcher<View> = object : BaseMatcher<View>() {
        override fun matches(item: Any?): Boolean {
            val edit = item as? EditText ?: return false
            val text = edit.text.toString()
            return text.length == 4 && text.all { it.isDigit() }
        }

        override fun describeTo(description: Description) {
            description.appendText("a 4-digit year")
        }
    }

    private fun emptyText(): BaseMatcher<View> = object : BaseMatcher<View>() {
        override fun matches(item: Any?): Boolean {
            val edit = item as? EditText ?: return false
            return edit.text.toString().isEmpty()
        }

        override fun describeTo(description: Description) {
            description.appendText("an empty edit text")
        }
    }
}