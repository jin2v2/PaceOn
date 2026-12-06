package com.isixs.paceon.preferences

import android.app.Activity
import android.content.Intent
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class OnboardingBridgeTest {
    private class Reply : MethodChannel.Result {
        var error: String? = null
        override fun success(result: Any?) = Unit
        override fun error(code: String, message: String?, details: Any?) { error = code }
        override fun notImplemented() { error = "NOT_IMPLEMENTED" }
    }

    @Test fun opensTheHealthGuide() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val result = Reply()

        OnboardingBridge(activity).handle(MethodCall("openHealthGuide", null), result)

        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://store.csep.ca/pages/getactivequestionnaire", intent.dataString)
        assertEquals(null, result.error)
    }

    @Test fun obsoleteLocalProfileMethodsAreUnavailable() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val result = Reply()

        OnboardingBridge(activity).handle(MethodCall("save", mapOf("json" to "{}")), result)

        assertEquals("NOT_IMPLEMENTED", result.error)
    }
}
