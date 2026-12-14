package app.ascend

import app.ascend.core.auth.AuthStep
import app.ascend.core.sync.SyncDecision
import app.ascend.core.sync.decide
import app.ascend.feature.auth.AuthInput
import app.ascend.feature.auth.AuthMode
import app.ascend.feature.auth.AuthStage
import app.ascend.feature.auth.AuthUi
import app.ascend.feature.auth.applyStep
import app.ascend.navigation.RootViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun aNewDeviceCodeSaysWhy() {
        // A password sign-in on a fresh install: Clerk asks for an emailed code (Client Trust).
        val ui = AuthUi(mode = AuthMode.SignIn, busy = true).applyStep(AuthStep.CodeSent("a@b.co", newDevice = true))
        assertEquals(AuthStage.VerifySignIn, ui.stage)
        assertTrue(ui.info!!.contains("new device"))
        assertTrue(ui.info!!.contains("a@b.co"))
    }

    @Test fun signingInLeavesACleanFormForNextTime() {
        // After signing out, "I already have an account" must open the form, not the old code screen.
        val ui = AuthUi(mode = AuthMode.SignIn, stage = AuthStage.VerifySignIn, info = "We sent a code", busy = true).applyStep(AuthStep.Done)
        assertEquals(AuthStage.Form, ui.stage)
        assertNull(ui.info)
        assertFalse(ui.busy)
    }

    @Test fun unreachableServerAfterSignInIsExplained() {
        val release = RootViewModel.unreachableMessage(debug = false, baseUrl = "https://api.example.com/")
        assertTrue(release.contains("couldn't reach the Ascend server"))
        assertFalse(release.contains("api.example.com"))
        val emulatorBuild = RootViewModel.unreachableMessage(debug = true, baseUrl = "http://10.0.2.2:8080/")
        assertTrue(emulatorBuild.contains("only works in the Android emulator"))
        val phoneBuild = RootViewModel.unreachableMessage(debug = true, baseUrl = "http://localhost:8080/")
        assertTrue(phoneBuild.contains("http://localhost:8080/"))
        assertFalse(phoneBuild.contains("emulator"))
    }

    @Test fun errorsKeepTheStage() {
        val ui = AuthUi(stage = AuthStage.VerifySignUp, busy = true).applyStep(AuthStep.Error("Wrong code"))
        assertEquals(AuthStage.VerifySignUp, ui.stage)
        assertEquals("Wrong code", ui.error)
    }
}
