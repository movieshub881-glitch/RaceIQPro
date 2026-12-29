package com.raceiq.pro.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * MediaProjection + VirtualDisplay + ImageReader দিয়ে সরাসরি র‍্যামে (ফাইল সেভ ছাড়াই)
 * Chamet গেম স্ক্রিন ক্যাপচার করার কন্ট্রোলার। Android 14+ এর callback নিয়ম মেনে চলে।
 */
class ScreenCaptureController(
    private val context: Context,
    private val onProjectionStopped: () -> Unit = {}
) {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var lastCapturedCopy: Bitmap? = null

    private val pendingLatchRef = AtomicReference<CountDownLatch?>(null)

    @Volatile
    private var width: Int = 0

    @Volatile
    private var height: Int = 0

    @Volatile
    private var densityDpi: Int = DisplayMetrics.DENSITY_DEFAULT

    @Volatile
    var isActive: Boolean = false
        private set

    fun start(resultCode: Int, data: Intent): Boolean {
        stop()

        val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            ?: return false
        val projection = runCatching {
            projectionManager.getMediaProjection(resultCode, data)
        }.getOrNull() ?: return false

        readDisplayMetrics()

        val thread = HandlerThread("RaceIQ-ScreenCapture").apply { start() }
        val handler = Handler(thread.looper)

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    stop()
                    onProjectionStopped()
                }
            }
        }

        // Android 14+ (API 34+): createVirtualDisplay কল করার আগে callback রেজিস্টার করা বাধ্যতামূলক
        projection.registerCallback(callback, mainHandler)

        synchronized(lock) {
            captureThread = thread
            captureHandler = handler
            mediaProjection = projection
            projectionCallback = callback

            val created = createDisplayAndReaderLocked(projection, handler)
            if (!created) {
                isActive = false
            } else {
                isActive = true
            }
        }

        if (!isActive) {
            stop()
        }
        return isActive
    }

    fun updateDisplayMetrics() {
        val oldW = width
        val oldH = height
        val oldDpi = densityDpi
        readDisplayMetrics()
        if (width == oldW && height == oldH && densityDpi == oldDpi) return

        synchronized(lock) {
            val projection = mediaProjection ?: return
            val handler = captureHandler ?: return
            if (!isActive) return

            val newReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            attachReaderListener(newReader, handler)

            val existingVd = virtualDisplay
            val oldReader = imageReader
            if (existingVd != null) {
                runCatching {
                    existingVd.resize(width, height, densityDpi)
                    existingVd.setSurface(newReader.surface)
                    imageReader = newReader
                }.onFailure {
                    existingVd.release()
                    virtualDisplay = null
                    newReader.close()
                    createDisplayAndReaderLocked(projection, handler)
                }
            } else {
                newReader.close()
                createDisplayAndReaderLocked(projection, handler)
            }
            oldReader?.close()
            lastCapturedCopy?.let { if (!it.isRecycled) it.recycle() }
            lastCapturedCopy = null
        }
    }

    fun captureBitmap(timeoutMs: Long = 900L): Bitmap? {
        if (!isActive) return null

        val reader = synchronized(lock) { imageReader } ?: return null

        // ১. আগে থেকেই নতুন ফ্রেম রেডি থাকলে সরাসরি পড়া
        var image = runCatching { reader.acquireLatestImage() }.getOrNull()

        // ২. না থাকলে নতুন ফ্রেমের জন্য অপেক্ষা (স্ট্যাটিক স্ক্রিনে VirtualDisplay surface রিসেট করে ফোর্স-রিফ্রেশ)
        if (image == null) {
            val firstWait = (timeoutMs / 2).coerceAtLeast(250L)
            val latch = CountDownLatch(1)
            pendingLatchRef.set(latch)
            runCatching { latch.await(firstWait, TimeUnit.MILLISECONDS) }
            pendingLatchRef.compareAndSet(latch, null)
            image = runCatching { reader.acquireLatestImage() }.getOrNull()
        }

        if (image == null) {
            val secondLatch = CountDownLatch(1)
            pendingLatchRef.set(secondLatch)
            synchronized(lock) {
                val vd = virtualDisplay
                val activeReader = imageReader
                if (vd != null && activeReader != null) {
                    runCatching {
                        vd.setSurface(null)
                        vd.setSurface(activeReader.surface)
                    }
                }
            }
            val secondWait = (timeoutMs / 2).coerceAtLeast(250L)
            runCatching { secondLatch.await(secondWait, TimeUnit.MILLISECONDS) }
            pendingLatchRef.compareAndSet(secondLatch, null)
            image = runCatching { reader.acquireLatestImage() }.getOrNull()
        }

        if (image != null) {
            return try {
                val freshBitmap = imageToBitmap(image)
                if (freshBitmap != null) {
                    synchronized(lock) {
                        lastCapturedCopy?.let { if (!it.isRecycled) it.recycle() }
                        lastCapturedCopy = freshBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    }
                }
                freshBitmap
            } finally {
                image.close()
            }
        }

        // ৩. একেবারেই স্ট্যাটিক স্ক্রিন হলে সর্বশেষ সফল ফ্রেমের কপি ব্যবহার
        return synchronized(lock) {
            lastCapturedCopy?.takeIf { !it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false)
        }
    }

    fun stop() {
        isActive = false
        pendingLatchRef.getAndSet(null)?.countDown()

        synchronized(lock) {
            runCatching { imageReader?.setOnImageAvailableListener(null, null) }
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null

            runCatching { imageReader?.close() }
            imageReader = null

            val projection = mediaProjection
            val cb = projectionCallback
            mediaProjection = null
            projectionCallback = null
            if (projection != null) {
                if (cb != null) {
                    runCatching { projection.unregisterCallback(cb) }
                }
                runCatching { projection.stop() }
            }

            runCatching { captureThread?.quitSafely() }
            captureThread = null
            captureHandler = null

            lastCapturedCopy?.let { if (!it.isRecycled) it.recycle() }
            lastCapturedCopy = null
        }
    }

    private fun createDisplayAndReaderLocked(projection: MediaProjection, handler: Handler): Boolean {
        return runCatching {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            attachReaderListener(reader, handler)
            val vd = projection.createVirtualDisplay(
                "RaceIQ-Capture",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
            imageReader = reader
            virtualDisplay = vd
            true
        }.getOrElse { false }
    }

    private fun attachReaderListener(reader: ImageReader, handler: Handler) {
        reader.setOnImageAvailableListener({
            pendingLatchRef.getAndSet(null)?.countDown()
        }, handler)
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowStride = plane.rowStride
        val imgW = image.width.coerceAtLeast(1)
        val imgH = image.height.coerceAtLeast(1)
        val rowPadding = (rowStride - pixelStride * imgW).coerceAtLeast(0)
        val paddedWidth = imgW + rowPadding / pixelStride

        val rawBitmap = Bitmap.createBitmap(paddedWidth, imgH, Bitmap.Config.ARGB_8888)
        rawBitmap.copyPixelsFromBuffer(buffer)

        return if (paddedWidth != imgW) {
            val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, imgW, imgH)
            rawBitmap.recycle()
            cropped
        } else {
            rawBitmap
        }
    }

    private fun readDisplayMetrics() {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            width = bounds.width().coerceAtLeast(1)
            height = bounds.height().coerceAtLeast(1)
            densityDpi = context.resources.configuration.densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_DEFAULT)
        } else {
            @Suppress("DEPRECATION")
            val metrics = DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            width = metrics.widthPixels.coerceAtLeast(1)
            height = metrics.heightPixels.coerceAtLeast(1)
            densityDpi = metrics.densityDpi.coerceAtLeast(DisplayMetrics.DENSITY_DEFAULT)
        }
    }
}
