package com.samantha.assistant

import android.content.Context
import java.io.File

internal class AndroidWakeModelPort(context: Context) : WakeModelPort {
    private val assets = ModelAssets(context.applicationContext)
    override fun prepare(isCancelled: () -> Boolean): File = assets.prepare(isCancelled)
}
