package com.tigerworkshop.sms2telegram.ui

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tigerworkshop.sms2telegram.R
import com.google.android.material.textfield.TextInputEditText
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {
    @Test
    fun appLaunchesAfterPinSetupAndUnlocksOnNextLaunch() {
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getSharedPreferences("notepad_pin_lock", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withText(R.string.pin_setup_title)).check(matches(isDisplayed()))

            enterPin("123456")
            onView(withText(R.string.pin_submit)).perform(click())
            onView(withText(R.string.pin_confirm_title)).check(matches(isDisplayed()))

            enterPin("123456")
            onView(withText(R.string.pin_submit)).perform(click())

            scenario.recreate()
            onView(withText(R.string.pin_unlock_title)).check(matches(isDisplayed()))
            enterPin("123456")
            onView(withText(R.string.pin_submit)).perform(click())
            onView(withText(R.string.app_name)).check(matches(isDisplayed()))
        }
    }

    private fun enterPin(pin: String) {
        onView(isAssignableFrom(TextInputEditText::class.java))
            .perform(replaceText(pin), closeSoftKeyboard())
    }
}
