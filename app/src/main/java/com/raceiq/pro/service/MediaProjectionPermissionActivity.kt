package com.raceiq.pro.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.raceiq.pro.R

/**
 * স্বচ্ছ অ্যাক্টিভিটি যা ব্যবহারকারীর কাছ থেকে MediaProjection স্ক্রিন ক্যাপচার অনুমতি নিয়ে
 * সরাসরি OverlayCaptureService চালু করে।
 */
class MediaProjectionPermissionActivity : ComponentActivity() {

    private var requestedAutoCapture: Boolean = true

    private val capturePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            OverlayCaptureService.startWithProjection(
                context = this,
                resultCode = result.resultCode,
                resultData = data,
                autoCapture = requestedAutoCapture
            )
        } else {
            Toast.makeText(
                this,
                getString(R.string.projection_permission_denied),
                Toast.LENGTH_SHORT
            ).show()
            LiveOverlayBus.update {
                it.copy(
                    hasProjection = false,
                    statusMessage = getString(R.string.projection_permission_denied)
                )
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedAutoCapture = intent?.getBooleanExtra(EXTRA_AUTO_CAPTURE, true) ?: true

        if (savedInstanceState == null) {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            if (manager == null) {
                Toast.makeText(
                    this,
                    getString(R.string.projection_permission_denied),
                    Toast.LENGTH_SHORT
                ).show()
                finish()
                return
            }
            capturePermissionLauncher.launch(manager.createScreenCaptureIntent())
        }
    }

    companion object {
        const val EXTRA_AUTO_CAPTURE = "extra_auto_capture"

        fun createIntent(context: Context, autoCapture: Boolean = true): Intent {
            return Intent(context, MediaProjectionPermissionActivity::class.java).apply {
                putExtra(EXTRA_AUTO_CAPTURE, autoCapture)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
