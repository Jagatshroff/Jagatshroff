package app.ascend.about

import android.os.Bundle
import app.ascend.expo.BrownfieldActivity

/**
 * "About Ascend": a React Native screen built with Expo in `ascend-expo/`.
 * React Native starts the first time this screen opens, not at app launch,
 * so the rest of the app pays nothing for it.
 */
class AboutActivity : BrownfieldActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The screen keeps no state, and its fragment host gets a new view id each
        // time, so a restored fragment would have nowhere to attach: start fresh.
        super.onCreate(null)
        showReactNativeFragment(rootComponent = "main")
    }
}
