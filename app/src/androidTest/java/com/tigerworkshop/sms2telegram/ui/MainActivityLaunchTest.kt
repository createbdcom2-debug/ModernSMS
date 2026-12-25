package com.tigerworkshop.sms2telegram.ui

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tigerworkshop.sms2telegram.R
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {
    @Test
    fun firstLaunchShowsPinSetupAfterActivityResumes() {
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getSharedPreferences("notepad_pin_lock", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withText(R.string.pin_setup_title)).check(matches(isDisplayed()))
        }
    }
}
