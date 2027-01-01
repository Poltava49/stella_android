package com.samantha.assistant

import com.samantha.core.WebSearchController as Core

/** Observational only. A disabled sink is never initialized and cannot allocate an event. */
internal fun recordSearchDiagnostic(sink: () -> DeviceDiagnosticSink?, event: () -> DeviceDiagnosticEvent) {
    try { sink()?.record(event()) } catch (_: Throwable) { /* Diagnostics never replace a product result or cleanup. */ }
}

internal fun searchDiagnosticCode(code: Core.Code): DiagnosticCode = when (code) {
    Core.Code.RateLimited -> DiagnosticCode.RATE_LIMITED
    Core.Code.ProviderUnavailable -> DiagnosticCode.PROVIDER_UNAVAILABLE
    Core.Code.RequestRejected -> DiagnosticCode.REQUEST_REJECTED
    Core.Code.Timeout -> DiagnosticCode.TIMEOUT
    Core.Code.InvalidQuery, Core.Code.InvalidResponse, Core.Code.ResponseLimit -> DiagnosticCode.INVALID_DATA
    Core.Code.SetupRequired, Core.Code.AuthenticationFailed -> DiagnosticCode.ACCESS_DENIED
    Core.Code.CredentialStorageError, Core.Code.NetworkError -> DiagnosticCode.IO_ERROR
    Core.Code.TlsError -> DiagnosticCode.SECURITY_ERROR
    Core.Code.Busy -> DiagnosticCode.BUSY
    Core.Code.RestartRequired -> DiagnosticCode.CLEANUP_UNKNOWN
    else -> DiagnosticCode.UNKNOWN
}

internal fun recordSearchState(sink: () -> DeviceDiagnosticSink?, state: Core.State, busy: Boolean) {
    recordSearchDiagnostic(sink) {
        val stage = when (state) {
            is Core.State.Draft -> DiagnosticStage.IDLE
            is Core.State.Review -> DiagnosticStage.AWAITING_CONFIRMATION
            is Core.State.Searching -> DiagnosticStage.SEARCHING
            is Core.State.Stopping -> DiagnosticStage.RELEASING
            is Core.State.Results, is Core.State.EmptyResults -> DiagnosticStage.SETTLED
            Core.State.Cancelled -> DiagnosticStage.CANCELLED
            is Core.State.Error -> DiagnosticStage.FAILED
            Core.State.RestartRequired -> DiagnosticStage.UNKNOWN
        }
        val code = when (state) {
            is Core.State.Error -> searchDiagnosticCode(state.code)
            Core.State.Cancelled -> DiagnosticCode.USER_STOP
            Core.State.RestartRequired -> DiagnosticCode.CLEANUP_UNKNOWN
            else -> DiagnosticCode.NONE
        }
        DeviceDiagnosticEvent.Stage(DiagnosticArea.SEARCH, stage, code,
            if (busy) DiagnosticFlag.YES else DiagnosticFlag.NO)
    }
}
