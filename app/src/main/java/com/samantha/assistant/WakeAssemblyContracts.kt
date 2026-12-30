package com.samantha.assistant

import android.os.Handler
import com.samantha.core.RouteEnumeration
import com.samantha.core.WakeServiceSessionPolicy
import java.io.File

internal data class WakeAccessFacts(
    val observedAtMs: Long,
    val foreground: WakeServiceSessionPolicy.Foreground,
    val lock: WakeServiceSessionPolicy.Lock,
    val screen: WakeServiceSessionPolicy.Screen,
    val permissions: WakeServiceSessionPolicy.Permissions,
    val notifications: WakeServiceSessionPolicy.Notifications,
    val interruption: WakeServiceSessionPolicy.Interruption,
)
internal interface WakePlatformPort {
    fun accessFacts(): WakeAccessFacts
    fun routes(): RouteEnumeration
    fun startService(requestId: Long)
}
internal interface WakeServiceHost {
    fun promote(stopId: Long)
    fun stopForegroundAndSelf()
}
internal interface WakeModelPort { fun prepare(isCancelled: () -> Boolean): File }
internal interface WakeNavigationPort { fun openVoiceInput(lookupId: Long) }
internal data class WakeLanes(
    val main: Handler, val control: Handler,
    val audio: Handler, val decoder: Handler,
)
internal data class WakeAssemblyPorts(
    val clock: () -> Long,
    val platform: WakePlatformPort,
    val model: WakeModelPort,
    val capture: CaptureBackendFactory,
    val native: WakeNativeDriver,
    val navigation: WakeNavigationPort,
)
internal enum class WakeEnableResult { REQUESTED, DENIED, BUSY }
