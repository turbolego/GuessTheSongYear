package com.turbolego.songguesser

import android.os.SystemClock
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId

/**
 * Waits until a round is fully ready: the guess field is disabled (the fragment
 * reset/started its countdown) and then enabled again. Returning as soon as the
 * field is enabled can catch the pre-reset state, which lets a test guess during
 * the countdown and time out/auto-advance before the guess is processed.
 */
object TestWait {
    fun waitForReady(timeoutMs: Long = 20_000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        var sawDisabled = false
        while (SystemClock.uptimeMillis() < end) {
            try {
                onView(withId(R.id.editTextGuess)).check(matches(isEnabled()))
                if (sawDisabled) return
            } catch (_: AssertionError) {
                sawDisabled = true
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("guess field did not complete countdown/ready in time")
    }
}
