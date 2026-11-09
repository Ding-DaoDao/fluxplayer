package com.fluxplayer.app.core.data.persondrive

import org.junit.Assert.assertEquals
import org.junit.Test

class XunleiRetryPolicyTest {
    @Test fun allowsNewCaptchaAfterTokenWasRenewed() {
        val retry = XunleiRetryPolicy()
        assertEquals(XunleiRetryPolicy.Action.RenewCaptcha, retry.next(403, "captcha_required"))
        assertEquals(XunleiRetryPolicy.Action.RenewToken, retry.next(401, "unauthenticated"))
        assertEquals(XunleiRetryPolicy.Action.RenewCaptcha, retry.next(403, "captcha_invalid"))
        assertEquals(XunleiRetryPolicy.Action.Finish, retry.next(200, ""))
    }
    @Test fun repeatedTokenRejectionDoesNotLoop() {
        val retry = XunleiRetryPolicy()
        assertEquals(XunleiRetryPolicy.Action.RenewToken, retry.next(401, ""))
        assertEquals(XunleiRetryPolicy.Action.Finish, retry.next(401, "unauthenticated"))
    }
    @Test fun captchaRejectionIsRetriedOnlyOncePerTokenCycle() {
        val retry = XunleiRetryPolicy()
        assertEquals(XunleiRetryPolicy.Action.RenewCaptcha, retry.next(403, "captcha_invalid"))
        assertEquals(XunleiRetryPolicy.Action.Finish, retry.next(403, "captcha_required"))
    }
    @Test fun unrelatedErrorsAreNotRetriedAsLoginFailures() {
        assertEquals(XunleiRetryPolicy.Action.Finish, XunleiRetryPolicy().next(500, "server_error"))
    }
}
