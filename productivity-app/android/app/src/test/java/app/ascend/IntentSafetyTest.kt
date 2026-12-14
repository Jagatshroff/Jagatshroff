package app.ascend

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class IntentSafetyTest {
    private fun route(value: String?) = MainActivity.safeRoute(Intent().apply { value?.let { putExtra(MainActivity.EXTRA_ROUTE, it) } })

    @Test fun ownNotificationsStillOpenTheirScreens() {
        assertEquals("focus", route("focus"))
        assertEquals("today", route("today"))
    }

    @Test fun otherAppsCantDeepLinkAnywhereElse() {
        assertNull(route("settings"))
        assertNull(route("premium/redeem"))
        assertNull(route("focus?task=x"))
        assertNull(route("no-such-screen"))
        assertNull(route(""))
        assertNull(route(null))
        assertNull(MainActivity.safeRoute(null))
    }
}
