package com.turbolego.songguesser

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.LargeTest
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class GuessFlowTest {

    @Test
    fun enterYearAndGuess_showsHintAndNextVideo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: android.content.Intent(context, MainActivity::class.java)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<MainActivity>(intent)

        // cold start + 3-2-1 countdown + video load on a software-rendered emulator
        Thread.sleep(8000)

        onView(withId(R.id.editTextGuess)).perform(typeText("2024"))
        onView(withId(R.id.buttonGuess)).perform(click())

        onView(withId(R.id.textViewHint)).check(matches(isDisplayed()))
        onView(withId(R.id.buttonNextVideo)).perform(scrollTo()).check(matches(isDisplayed()))
    }
}
