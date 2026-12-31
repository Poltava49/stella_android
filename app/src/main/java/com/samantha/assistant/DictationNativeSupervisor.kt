package com.samantha.assistant

import com.samantha.core.DictationSession
import com.samantha.core.InferenceLease
import com.samantha.core.InferenceOwnership
import com.samantha.core.PublicationReceipt
import com.samantha.core.UseCompletion
import java.util.concurrent.atomic.AtomicBoolean

internal enum class DictationNativeCall { LOAD, NEW_SESSION, PUSH, FINISH, CLOSE_SESSION, CLOSE_MODELS }
internal enum class DictationNativeRelease { NOT_ACQUIRED, OWNED, RELEASED, UNKNOWN }
internal enum class DictationNativeStop { STOP, CANCEL, ROUTE_LOSS, PERMISSION_LOSS, ADMISSION_LOSS, TIMEOUT }

/** Resource facts only: no transcript, PCM, native handle or publication authority. */
internal data class DictationNativeSnapshot(
    val inFlight: DictationNativeCall?,
    val models: DictationNativeRelease,
    val recognizer: DictationNativeRelease,
    val operationFailure: Throwable?,
    val finishFailure: Throwable?,
    val recognizerCloseFailure: Throwable?,
    val modelCloseFailure: Throwable?,
)

internal interface DictationNativeOperationPort {
    fun <T : Any> run(call: DictationNativeCall, action: () -> T): T
    fun snapshot(): DictationNativeSnapshot
}

internal fun interface DictationObservedDecoderFactory {
    fun create(observations: DictationNativeOperationPort): DictationCoordinator.Decoder
}

/** One-way publication revocation; no reset and no ownership substitution. */
internal class DictationNativeFence {
    private val stopped = AtomicBoolean(false)
    val revoked: Boolean get() = stopped.get()
    fun revoke() { stopped.set(true) }
}

internal data class DictationNativeBinding(
    val session: DictationSession,
    val token: Long,
    val owner: Long?,
    val gate: InferenceOwnership,
    val lease: InferenceLease,
    val publication: PublicationReceipt,
    val fence: DictationNativeFence,
    val factory: DictationObservedDecoderFactory,
    val decodeDeadlineMillis: Long,
)

/** Constructor seam wraps only the same actual gate's finishUse delegate. */
internal fun interface DictationUseFinalizer {
    fun finish(settleActual: () -> UseCompletion): UseCompletion
}

internal data class DictationUseSettlement(
    val native: DictationNativeSnapshot,
    val delegateInvoked: Int,
    val actualCompletion: UseCompletion?,
    val useSettlementFailure: Throwable?,
    val knownCleanup: Boolean,
)
