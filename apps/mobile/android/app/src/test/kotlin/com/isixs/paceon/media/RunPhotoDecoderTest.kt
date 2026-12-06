package com.isixs.paceon.media

import android.media.ExifInterface
import android.graphics.Bitmap
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
// ImageDecoder's file descriptor path needs the Android runtime. Cover the
// BitmapFactory/EXIF fallback here; verify the modern decoder on an Android device.
@Config(sdk = [27], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RunPhotoDecoderTest {
    @get:Rule val files = TemporaryFolder()

    private fun jpeg(width: Int, height: Int): File = files.newFile("capture.jpg").also {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            it.outputStream().use { stream -> assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)) }
        } finally { bitmap.recycle() }
    }

    @Test fun localCaptureIsDownsampledToTheEditorLimit() {
        val bitmap = RunPhotoDecoder.decode(jpeg(4096, 512))
        try {
            assertEquals(2048, bitmap.width)
            assertEquals(256, bitmap.height)
        } finally { bitmap.recycle() }
    }

    @Test fun localExifRotationIsApplied() {
        val capture = jpeg(120, 80)
        ExifInterface(capture.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val bitmap = RunPhotoDecoder.decode(capture)
        try {
            assertEquals(80, bitmap.width)
            assertEquals(120, bitmap.height)
        } finally { bitmap.recycle() }
    }

    @Test fun unreadableFileFailsInsteadOfProducingAnEditorPhoto() {
        val capture = files.newFile("broken.jpg").apply { writeText("not an image") }
        assertThrows(Exception::class.java) { RunPhotoDecoder.decode(capture) }
    }
}
