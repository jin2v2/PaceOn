package com.isixs.paceon.media

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.concurrent.Executors

/** Uses system capture; no broad photo-library or camera permission. */
class RunPhotoBridge(private val activity: Activity) {
    private val worker = Executors.newSingleThreadExecutor()
    private var pending: MethodChannel.Result? = null
    private var capture: File? = null
    private var exportBytes: ByteArray? = null

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (pending != null) { result.error("BUSY", "사진 작업을 마친 후 다시 시도해 주세요.", null); return }
        try {
            when (call.method) {
                "capture" -> {
                    pending = result
                    val directory = File(activity.cacheDir, "run-photos").apply { mkdirs() }
                    val file = File.createTempFile("capture-", ".jpg", directory)
                    capture = file
                    val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.runphotos", file)
                    activity.startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                        putExtra(MediaStore.EXTRA_OUTPUT, uri)
                        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        clipData = android.content.ClipData.newRawUri("PaceOn photo", uri)
                    }, CAPTURE)
                }
                "save" -> {
                    val bytes = requireNotNull(call.argument<ByteArray>("bytes"))
                    if (Build.VERSION.SDK_INT < 29) {
                        pending = result; exportBytes = bytes
                        activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            type = "image/png"; addCategory(Intent.CATEGORY_OPENABLE)
                            putExtra(Intent.EXTRA_TITLE, "PaceOn-${System.currentTimeMillis()}.png")
                        }, EXPORT)
                    } else worker.execute { save(bytes, result) }
                }
                else -> result.notImplemented()
            }
        } catch (error: Exception) {
            pending = null
            capture?.delete(); capture = null; exportBytes = null
            result.error("PHOTO_UNAVAILABLE", "사진 작업을 시작하지 못했어요. 다시 시도해 주세요.", null)
        }
    }

    fun onResult(code: Int, status: Int, data: Intent?): Boolean {
        if (code !in listOf(CAPTURE, EXPORT)) return false
        val result = pending ?: return true
        if (status != Activity.RESULT_OK) { pending = null; capture?.delete(); capture = null; exportBytes = null; result.success(null); return true }
        // Snapshot ownership before leaving the main thread. Capture is an app
        // file; only the document-picker export uses ContentResolver.
        val capturedFile = capture
        val uri = data?.data
        val bytes = exportBytes
        capture = null; exportBytes = null
        if ((code == CAPTURE && capturedFile == null) || (code == EXPORT && uri == null)) {
            pending = null
            capturedFile?.delete()
            result.error("NO_PHOTO", "사진을 읽지 못했어요. 다시 촬영해 주세요.", null)
            return true
        }
        worker.execute {
            var output: File? = null
            try {
                if (code == EXPORT) {
                    activity.contentResolver.openOutputStream(requireNotNull(uri))?.use { it.write(requireNotNull(bytes)) }
                        ?: error("No output stream")
                    activity.runOnUiThread { pending = null; result.success(uri.toString()) }
                } else {
                    val directory = File(activity.cacheDir, "run-photos").apply { mkdirs() }
                    val editedFile = File.createTempFile("edit-", ".jpg", directory)
                    output = editedFile
                    val bitmap = RunPhotoDecoder.decode(requireNotNull(capturedFile))
                    try {
                        editedFile.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
                    } finally {
                        bitmap.recycle()
                    }
                    activity.runOnUiThread { pending = null; result.success(editedFile.absolutePath) }
                }
            } catch (error: Exception) {
                output?.delete()
                activity.runOnUiThread { pending = null; result.error("PHOTO_READ_FAILED", "사진을 읽지 못했어요. 다시 촬영해 주세요.", null) }
            } finally {
                capturedFile?.delete()
            }
        }
        return true
    }

    private fun save(bytes: ByteArray, result: MethodChannel.Result) {
        var uri: Uri? = null
        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "PaceOn-${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PaceOn")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Cannot create image")
            activity.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot write image")
            activity.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            activity.runOnUiThread { result.success(uri.toString()) }
        } catch (error: Exception) {
            uri?.let { activity.contentResolver.delete(it, null, null) }
            activity.runOnUiThread { result.error("PHOTO_SAVE_FAILED", "사진을 저장하지 못했어요. 저장 공간을 확인해 주세요.", null) }
        }
    }
    companion object { private const val CAPTURE = 6402; private const val EXPORT = 6403 }
}
