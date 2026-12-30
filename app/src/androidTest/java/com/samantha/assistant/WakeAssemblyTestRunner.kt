package com.samantha.assistant

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/** Explicit runner required; this slice does not change manifests or workflow. */
class WakeAssemblyTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, WakeAssemblyTestApplication::class.java.name, context)
}
