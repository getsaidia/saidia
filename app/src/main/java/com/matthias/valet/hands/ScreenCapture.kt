// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * A shrunk JPEG of the screen, taken by Valet's accessibility service (Android 11 and later;
 * the service's config sets canTakeScreenshot). For brains that can look at one, when the
 * screen's text isn't enough (brain/ScreenshotRule.kt).
 *
 * Android blacks out a window whose app forbids screenshots: the app's developer sets
 * FLAG_SECURE on that window (many banking and password apps do), and Android enforces it in
 * every screenshot. It's per window, not per field: a password field in an ordinary window isn't
 * blacked out, it shows dots, and ScreenFilter keeps its text from the model. A secure screen
 * comes back black: it's reported as [Shot.blocked] and never sent. Valet's private check uses
 * the same blackness, with one test screenshot that's only sampled ([probe], PrivateScreens).
 */
object ScreenCapture {

    /** The longer side after shrinking: a phone's 2400 px becomes 1024 (about 50-90 KB as JPEG). */
    const val MAX_SIDE = 1024
    const val QUALITY = 70

    /**
     * [jpeg] is what's sent; [saved] the run's copy with [masked] private boxes blacked out
     * ([ShotMask]), or null when nothing needed it (then the saved copy is [jpeg] itself).
     */
    class Shot(val jpeg: ByteArray, val width: Int, val height: Int, val blocked: Boolean,
               val saved: ByteArray? = null, val masked: Int = 0,
               /** The shrunk picture without JPEG loss, only when asked ([take]'s png): for test screens. */
               val png: ByteArray? = null)

    /**
     * Takes and shrinks a screenshot; blocking (up to [timeoutMs]), so never on the main thread. Null if it couldn't.
     * Android allows only one screenshot so often: when it refuses for that, it's asked again
     * after a moment, since the private check ([probe]) may have just taken one.
     */
    fun take(service: AccessibilityService, timeoutMs: Long = 3_000, masks: List<Box> = emptyList(), png: Boolean = false): Shot? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val tooSoon = AtomicBoolean(false)
            val shot = takeOnce(service, deadline - android.os.SystemClock.uptimeMillis(), tooSoon, masks, png)
            if (shot != null || !tooSoon.get()) return shot
            if (android.os.SystemClock.uptimeMillis() + PrivateScreens.RETRY_MS >= deadline) return null
            Thread.sleep(PrivateScreens.RETRY_MS)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun takeOnce(service: AccessibilityService, timeoutMs: Long, tooSoon: AtomicBoolean, masks: List<Box>, png: Boolean): Shot? {
        val bars = bars(service)
        val out = AtomicReference<Shot?>(null)
        val done = CountDownLatch(1)
        service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                // Shrinking takes ~50 ms: off the main thread, where Valet's service works.
                Thread({
                    try {
                        val buffer = result.hardwareBuffer
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        buffer.close()
                        if (hardware != null) out.set(shrink(hardware, bars, masks, png))
                    } catch (e: Exception) {
                        com.matthias.valet.Logs.warn("Valet", "screenshot: ${com.matthias.valet.Logs.why(e)}")
                    } finally {
                        done.countDown()
                    }
                }, "valet-shot").start()
            }

            override fun onFailure(errorCode: Int) {
                com.matthias.valet.Logs.warn("Valet", "screenshot failed: error $errorCode")
                tooSoon.set(errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)
                done.countDown()
            }
        })
        done.await(timeoutMs.coerceAtLeast(1), TimeUnit.MILLISECONDS)
        return out.get()
    }

    /** What one test screenshot for the private check said. */
    sealed class Probe {
        class Seen(val look: PrivateScreens.Look) : Probe()
        /** No answer: [tooSoon] when Android refused for its rate limit (ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT). */
        class Refused(val tooSoon: Boolean, val why: String) : Probe()
    }

    /** The private check's own thread: the pixels are read off Valet's main thread, where the service works. */
    private val probeThread by lazy { Executors.newSingleThreadExecutor { Thread(it, "valet-private-check") } }

    /**
     * One test screenshot for the private check (Android 11 and later): whether [region] of it,
     * less what [covers] it, is nearly all black ([PrivateScreens.look]). Cheap on purpose:
     * a grid of pixels is read from the full-size copy, nothing is shrunk or
     * encoded, and the image is never kept or sent: every buffer is freed at once. [done] is
     * called once, on the check's own thread.
     */
    /** The system bars' and camera cutout's sizes at each edge (left, top, right, bottom): never blacked out. */
    @RequiresApi(Build.VERSION_CODES.R)
    fun bars(service: AccessibilityService): Box = try {
        val insets = service.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
        Box(insets.left, insets.top, insets.right, insets.bottom)
    } catch (e: Exception) { Box(0, 0, 0, 0) }

    fun probe(service: AccessibilityService, region: Box, covers: List<Box>, drawn: Boolean, done: (Probe) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return done(Probe.Refused(false, "Android 10 or older"))
        val bars = bars(service)
        service.takeScreenshot(Display.DEFAULT_DISPLAY, probeThread, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val look = try { sample(result, region, covers, bars, drawn) } catch (e: Exception) { null }
                done(look?.let { Probe.Seen(it) } ?: Probe.Refused(false, "its pixels couldn't be read"))
            }

            override fun onFailure(errorCode: Int) {
                done(Probe.Refused(errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT, "error $errorCode"))
            }
        })
    }

    /** Reads the grid of pixels and frees everything. A hardware bitmap can't be read pixel by pixel, so one plain copy is made. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun sample(result: AccessibilityService.ScreenshotResult, region: Box, covers: List<Box>, bars: Box, drawn: Boolean): PrivateScreens.Look? {
        val buffer = result.hardwareBuffer
        val hardware = try { Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) } finally { buffer.close() } ?: return null
        val soft = try { hardware.copy(Bitmap.Config.ARGB_8888, false) } finally { hardware.recycle() } ?: return null
        try {
            val look = PrivateScreens.look(soft.width, soft.height, region, covers, bars = bars, drawn = drawn) { x, y -> soft.getPixel(x, y) }
            if (com.matthias.valet.BuildConfig.DEBUG) com.matthias.valet.Logs.status("Valet", "Private check sampled $region inside bars $bars of ${soft.width}x${soft.height}" +
                (if (covers.isEmpty()) "" else ", without ${covers.joinToString()}") + ": $look")
            return look
        } finally {
            soft.recycle()
        }
    }

    private fun shrink(hardware: Bitmap, bars: Box, masks: List<Box> = emptyList(), png: Boolean = false): Shot {
        val (fullW, fullH) = hardware.width to hardware.height
        val (w, h) = fit(fullW, fullH)
        val soft = hardware.copy(Bitmap.Config.ARGB_8888, false)
        hardware.recycle()
        val small = if (w == soft.width && h == soft.height) soft else Bitmap.createScaledBitmap(soft, w, h, true).also { soft.recycle() }
        val pixels = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        val jpeg = ByteArrayOutputStream().use { small.compress(Bitmap.CompressFormat.JPEG, QUALITY, it); it.toByteArray() }
        val lossless = if (png) ByteArrayOutputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() } else null
        small.recycle()
        // The run's copy: the same picture with the private boxes black, compressed the same way.
        val (maskedPixels, masked) = ShotMask.painted(pixels, w, h, ShotMask.scaled(masks, fullW, fullH, w, h))
        val saved = if (masked == 0) null else Bitmap.createBitmap(maskedPixels, w, h, Bitmap.Config.ARGB_8888).let { b ->
            ByteArrayOutputStream().use { b.compress(Bitmap.CompressFormat.JPEG, QUALITY, it); it.toByteArray() }.also { b.recycle() }
        }
        // Judged between the bars (scaled to the shrunk size): they're never blacked out.
        val inner = PrivateScreens.inside(Box(0, 0, w, h), Box(bars.left * w / fullW, bars.top * h / fullH,
            bars.right * w / fullW, bars.bottom * h / fullH), w, h)
        val middle = if (inner.right > inner.left && inner.bottom > inner.top)
            IntArray((inner.right - inner.left) * (inner.bottom - inner.top)).also { out ->
                var i = 0
                for (y in inner.top until inner.bottom) for (x in inner.left until inner.right) out[i++] = pixels[y * w + x]
            } else pixels
        // One flat colour is a hidden window too (black tinted by a blue light filter), and of no use to a model.
        return Shot(jpeg, w, h, mostlyBlack(middle) || flat(middle), saved, masked, lossless)
    }

    /** The size to shrink to: the longer side at most [MAX_SIDE], keeping the shape. */
    fun fit(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        val longer = maxOf(width, height)
        if (longer <= maxSide) return width to height
        val scale = maxSide.toDouble() / longer
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }

    /**
     * Whether nearly all of the picture is black: a window that forbids screenshots. Every
     * 7th pixel is enough to tell. A dark-mode screen still has text and icons in it.
     */
    /** Whether nearly all of the picture is one flat colour, of any shade. */
    fun flat(argb: IntArray): Boolean {
        if (argb.isEmpty()) return true
        val lumas = IntArray(256)
        var seen = 0
        for (i in argb.indices step 7) { lumas[PrivateScreens.luma(argb[i])]++; seen++ }
        val usual = lumas.indices.maxByOrNull { lumas[it] } ?: return true
        val near = (maxOf(0, usual - PrivateScreens.FLAT_BAND)..minOf(255, usual + PrivateScreens.FLAT_BAND)).sumOf { lumas[it] }
        return near >= seen * 0.995
    }

    fun mostlyBlack(argb: IntArray): Boolean {
        if (argb.isEmpty()) return true
        var dark = 0
        var seen = 0
        for (i in argb.indices step 7) {
            val p = argb[i]
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            if (r < 12 && g < 12 && b < 12) dark++
            seen++
        }
        return dark >= seen * 0.995
    }
}
