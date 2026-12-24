package com.samantha.assistant

import android.graphics.Rect
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertTrue

/** Scrolls a real foreground control into view; state and text assertions remain in each test. */
internal object UiTestViewport {
    fun reveal(viewId: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        assertTrue("Expected a laid-out foreground control $viewId", device.wait(object : Condition<UiDevice, Boolean> {
            override fun apply(device: UiDevice): Boolean {
                var found = false
                instrumentation.runOnMainSync {
                    for (activity in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                        val view = activity.findViewById<View>(viewId)
                        if (view != null && view.isShown && view.width > 0 && view.height > 0) {
                            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
                            found = true
                            break
                        }
                    }
                }
                return found
            }
        }, 15_000L))
    }
}
