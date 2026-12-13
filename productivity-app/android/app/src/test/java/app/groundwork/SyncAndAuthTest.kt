package app.groundwork

import app.groundwork.core.auth.AuthStep
import app.groundwork.core.sync.SyncDecision
import app.groundwork.core.sync.decide
import app.groundwork.feature.auth.AuthInput
import app.groundwork.feature.auth.AuthMode
import app.groundwork.feature.auth.AuthStage
import app.groundwork.feature.auth.AuthUi
import app.groundwork.feature.auth.applyStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SyncAndAuthTest {
    @Test fun syncRetriesTransientFailuresOnly() {
        assertEquals(SyncDecision.Done, decide(true, 200, false, 0))
        assertEquals(SyncDecision.Retry, decide(false, null, true, 0))
        assertEquals(SyncDecision.Retry, decide(false, 503, false, 3))
        assertEquals(SyncDecision.Retry, decide(false, 429, false, 3))
        assertEquals(SyncDecision.Retry, decide(false, 401, false, 3))
        assertEquals(SyncDecision.Drop, decide(false, 422, false, 0))
        assertEquals(SyncDecision.Drop, decide(false, 404, false, 0))
        assertEquals(SyncDecision.Drop, decide(false, 409, false, 0))
        assertEquals(SyncDecision.Drop, decide(false, null, true, 19))
    }

    @Test fun authInputChecks() {
        assertNull(AuthInput.emailError("a@b.co"))
        assertNotNull(AuthInput.emailError("not-an-email"))
        assertNotNull(AuthInput.passwordError("short"))
        assertNull(AuthInput.passwordError("long enough"))
        assertNull(AuthInput.codeError("123456"))
        assertNotNull(AuthInput.codeError("12a456"))
    }

    @Test fun signUpMovesToVerification() {
        val ui = AuthUi(mode = AuthMode.SignUp, busy = true, password = "secret123").applyStep(AuthStep.CodeSent("a@b.co"))
        assertEquals(AuthStage.VerifySignUp, ui.stage)
        assertEquals(false, ui.busy)
    }

    @Test fun resetAndCodeSignInPickTheirOwnStages() {
        assertEquals(AuthStage.ResetCode, AuthUi(mode = AuthMode.Reset).applyStep(AuthStep.CodeSent("a@b.co")).stage)
        assertEquals(AuthStage.VerifySignIn, AuthUi(mode = AuthMode.EmailCode).applyStep(AuthStep.CodeSent("a@b.co")).stage)
    }

    @Test fun doneClearsSecretsFromState() {
        val ui = AuthUi(password = "secret123", newPassword = "another1", code = "123456").applyStep(AuthStep.Done)
        assertEquals("", ui.password)
        assertEquals("", ui.newPassword)
        assertEquals("", ui.code)
    }

    @Test fun errorsKeepTheStage() {
        val ui = AuthUi(stage = AuthStage.VerifySignUp, busy = true).applyStep(AuthStep.Error("Wrong code"))
        assertEquals(AuthStage.VerifySignUp, ui.stage)
        assertEquals("Wrong code", ui.error)
    }
}
