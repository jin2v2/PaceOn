package com.isixs.paceon.preferences

import android.app.Activity
import android.content.Intent
import android.net.Uri
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/** Opens the health guide. Profile data is never stored on the device. */
class OnboardingBridge(private val activity: Activity) {
    fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (call.method != "openHealthGuide") {
            result.notImplemented()
            return
        }
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse("https://store.csep.ca/pages/getactivequestionnaire")))
            result.success(null)
        } catch (_: Exception) {
            result.error("BROWSER_UNAVAILABLE", "Could not open the health guide", null)
        }
    }
}
