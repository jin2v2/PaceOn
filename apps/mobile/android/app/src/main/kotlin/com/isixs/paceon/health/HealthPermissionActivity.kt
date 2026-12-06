package com.isixs.paceon.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.health.connect.client.PermissionController

/** Uses the Activity Result registry, including Android 14 runtime health permissions. */
class HealthPermissionActivity : ComponentActivity() {
    private val launcher = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        setResult(RESULT_OK)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            try {
                launcher.launch(intent.getStringArrayExtra("permissions")?.toSet() ?: emptySet())
            } catch (_: Exception) {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
    }
}
