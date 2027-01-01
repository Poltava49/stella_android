package com.samantha.assistant

import com.samantha.core.WebSearchController

/** Actual immutable anonymous provider profile, not a credential or evidence of live availability. */
internal class MwmblWebSearchSetup : WebSearchCredentialStore {
    override fun status(): CredentialResult<CredentialStatus> =
        CredentialResult.Success(CredentialStatus(true, 0))
    override fun replace(value: CharArray): CredentialResult<CredentialStatus> {
        value.fill('\u0000')
        return CredentialResult.Failure
    }
    override fun delete(): CredentialResult<CredentialStatus> = CredentialResult.Failure
    override fun readForRevision(expectedRevision: Long,
        use: (CharArray) -> WebSearchController.Outcome): WebSearchController.Outcome =
        WebSearchController.Outcome.Failure(WebSearchController.Code.CredentialStorageError)
    override fun toString() = "MwmblAnonymousProfile"
}

internal enum class WebSearchProvider { BRAVE, MWMBL }
