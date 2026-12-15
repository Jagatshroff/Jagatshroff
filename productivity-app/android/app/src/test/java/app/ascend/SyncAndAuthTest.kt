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
import app.ascend.core.network.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrl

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
        val message = RootViewModel.unreachableMessage()
        assertTrue(message.contains("couldn't reach its server"))
        assertFalse(message.contains("http"))
        val emulatorBuild = RootViewModel.serverHelp("http://10.0.2.2:8080/")
        assertTrue(emulatorBuild.contains("only exists inside the Android emulator"))
        assertTrue(emulatorBuild.contains("same Wi-Fi"))
        val usbBuild = RootViewModel.serverHelp("http://localhost:8080/")
        assertTrue(usbBuild.contains("adb reverse"))
        assertFalse(usbBuild.contains("emulator"))
        assertTrue(RootViewModel.serverHelp("http://192.168.1.20:8080/").contains("same network"))
    }

    private fun address(debug: Boolean, start: String? = null): Pair<ServerAddress, () -> String?> {
        var stored = start
        return ServerAddress({ stored }, { stored = it }, "http://10.0.2.2:8080/", debug) to { stored }
    }

    @Test fun aTestBuildCanBePointedAtAnotherServer() {
        val (server, stored) = address(debug = true)
        assertEquals("http://10.0.2.2:8080/", server.current)
        assertEquals("http://192.168.1.20:8080/", server.set(" 192.168.1.20:8080 ").getOrThrow())
        assertEquals("http://192.168.1.20:8080/", stored())
        assertEquals("http://192.168.1.20:8080/", server.current)
        val rewritten = server.rewrite("http://10.0.2.2:8080/v1/me?x=1".toHttpUrl())
        assertEquals("http://192.168.1.20:8080/v1/me?x=1", rewritten.toString())
        // Somewhere else entirely (Clerk) is never touched.
        assertEquals("https://clerk.example/v1/client", server.rewrite("https://clerk.example/v1/client".toHttpUrl()).toString())
        assertEquals("https://api.example.com/base/", server.set("https://api.example.com/base").getOrThrow())
        assertEquals("https://api.example.com/base/v1/me", server.rewrite("http://10.0.2.2:8080/v1/me".toHttpUrl()).toString())
        // Blank, or the built-in address, goes back to the default.
        server.set("")
        assertNull(stored())
        assertEquals("http://10.0.2.2:8080/", server.current)
    }

    @Test fun badServerAddressesAreRefused() {
        val (server, stored) = address(debug = true)
        for (bad in listOf("not a url ://", "http://", "http://user:pw@host:8080", "http://host:8080/?q=1", "ftp://host")) {
            assertTrue(bad, server.set(bad).isFailure)
        }
        assertNull(stored())
    }

    @Test fun releaseBuildsIgnoreAnyStoredAddress() {
        val (server, stored) = address(debug = false, start = "http://evil.example/")
        assertFalse(server.canChange)
        assertEquals("http://10.0.2.2:8080/", server.current)
        assertTrue(server.set("http://192.168.1.20:8080").isFailure)
        assertEquals("http://evil.example/", stored())
        assertEquals("http://10.0.2.2:8080/v1/me", server.rewrite("http://10.0.2.2:8080/v1/me".toHttpUrl()).toString())
    }

    @Test fun errorsKeepTheStage() {
        val ui = AuthUi(stage = AuthStage.VerifySignUp, busy = true).applyStep(AuthStep.Error("Wrong code"))
        assertEquals(AuthStage.VerifySignUp, ui.stage)
        assertEquals("Wrong code", ui.error)
    }
}
