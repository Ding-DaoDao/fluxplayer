package com.fluxplayer.app.feature.videopicker.cloudlogin

import org.junit.Assert.assertEquals
import org.junit.Test

class LoginResultDispositionTest {
    private val success = CloudLoginResult(true, "pan115", "account-a", "request-a", "fixture-credential")
    private fun outcome(result: CloudLoginResult, current: String = "account-a", pending: String? = "request-a") =
        loginResultDisposition(result, "pan115", current, "account-a", pending)
    @Test fun successMustMatchProviderAccountAndRequest() {
        assertEquals(LoginResultDisposition.Accept, outcome(success))
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(provider = "xunlei")))
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(account = "account-b")))
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(request = "request-b")))
    }
    @Test fun systemCancellationWithoutDataStillReturnsToBrowse() {
        assertEquals(LoginResultDisposition.Cancel, outcome(CloudLoginResult(false, null, null, null, null)))
    }
    @Test fun cancellationFromOldAccountCannotCloseNewAccountPage() {
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(successful = false), current = "account-b"))
    }
    @Test fun successfulResultCannotOmitOwnershipFields() {
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(request = null)))
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(account = null)))
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(provider = null)))
    }
    @Test fun duplicateOrConsumedResultsAreIgnored() {
        assertEquals(LoginResultDisposition.Ignore, outcome(success, pending = null))
    }
    @Test fun emptyCredentialIsNotAcceptedAsLoginSuccess() {
        assertEquals(LoginResultDisposition.Ignore, outcome(success.copy(credentials = "")))
    }
}
