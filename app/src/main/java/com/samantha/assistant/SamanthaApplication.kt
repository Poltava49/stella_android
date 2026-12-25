package com.samantha.assistant

import android.app.Application
import android.content.ComponentCallbacks2

class SamanthaApplication : Application() {
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            DictationCoordinator.cancelActive()
            LocalLlmCoordinator.get(this).cancel()
        }
    }
    override fun onLowMemory() {
        super.onLowMemory()
        DictationCoordinator.cancelActive()
        LocalLlmCoordinator.get(this).cancel()
    }
}
