package com.samantha.assistant

import android.media.AudioManager
import java.util.concurrent.atomic.AtomicBoolean

/** A driver never regains authority after an independently delivered loss event. */
internal class FullSpeechRevocation {
    private val revoked = AtomicBoolean()
    val allows: Boolean get() = !revoked.get()
    fun revoke() { revoked.set(true) }
    fun focusChanged(change: Int): Boolean {
        if (change != AudioManager.AUDIOFOCUS_LOSS && change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT &&
            change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) return false
        revoke()
        return true
    }
}
