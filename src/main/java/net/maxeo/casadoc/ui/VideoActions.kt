package net.maxeo.casadoc.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Rational
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.media.longClock
import java.io.IOException
import kotlin.coroutines.resume

/** Luminosità (della sola finestra) e volume, da 0 a 1. */
class ScreenLevels(context: Context, private val activity: Activity?) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val resolver = context.contentResolver

    fun get(brightness: Boolean): Float {
        if (!brightness) return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val own = activity?.window?.attributes?.screenBrightness ?: -1f
        // non ancora cambiata: si parte da quella del telefono
        return if (own >= 0) own else runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f).coerceIn(0f, 1f)
    }

    fun set(brightness: Boolean, value: Float) {
        if (brightness) light(value.coerceAtLeast(0.01f))
        else runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0) }
    }

    /** La luminosità torna quella del telefono. */
    fun release() = light(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)

    private fun light(value: Float) {
        val window = activity?.window ?: return
        window.attributes = window.attributes.also { it.screenBrightness = value }
    }
}

/** Mette l'app nella finestra piccola; falso se il telefono non la ha o è vietata nelle impostazioni. */
fun Activity.enterSmall(ratio: Float): Boolean {
    if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
    // Android accetta forme fra 1:2,39 e 2,39:1
    val r = (if (ratio > 0) ratio else 16f / 9f).coerceIn(0.42f, 2.38f)
    return try {
        enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((r * 1000).toInt(), 1000)).build())
    } catch (e: IllegalStateException) {
        false
    }
}

/** Salva nella galleria il fotogramma che si vede, grande quanto il video. */
suspend fun saveFrame(context: Context, surface: SurfaceView, pixels: Pair<Int, Int>, title: String, seconds: Double): Boolean {
    if (pixels.first <= 0 || !surface.holder.surface.isValid) return false
    val bitmap = Bitmap.createBitmap(pixels.first, pixels.second, Bitmap.Config.ARGB_8888)
    val copied = suspendCancellableCoroutine { next ->
        try {
            PixelCopy.request(surface, bitmap, { next.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        } catch (e: IllegalArgumentException) {
            next.resume(false)
        }
    }
    if (!copied) return false
    return withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val row = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, Library.fileName("$title ${longClock(seconds).replace(':', '.')}", ".jpg"))
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Casadoc")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), row) }.getOrNull() ?: return@withContext false
        val written = try {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) } == true
        } catch (e: IOException) {
            false
        }
        if (written) resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) else resolver.delete(uri, null, null)
        written
    }
}
