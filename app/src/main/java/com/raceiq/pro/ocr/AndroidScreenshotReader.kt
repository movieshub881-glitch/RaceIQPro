package com.raceiq.pro.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.raceiq.pro.engine.RoadAnalysisMode
import kotlinx.coroutines.tasks.await

interface ScreenshotAnalyzer {
    suspend fun analyze(uri: Uri): ParsedScreenshotResult
}

class AndroidScreenshotReader(private val context: Context) : ScreenshotAnalyzer {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun analyze(uri: Uri): ParsedScreenshotResult {
        val inputImage = InputImage.fromFilePath(context, uri)
        val visionText = recognizer.process(inputImage).await()

        val effectiveW = if (inputImage.rotationDegrees == 90 || inputImage.rotationDegrees == 270) {
            inputImage.height
        } else {
            inputImage.width
        }
        val effectiveH = if (inputImage.rotationDegrees == 90 || inputImage.rotationDegrees == 270) {
            inputImage.width
        } else {
            inputImage.height
        }

        var parsed = ChametScreenshotParser.parse(
            imageWidth = effectiveW,
            imageHeight = effectiveH,
            lines = extractLines(visionText)
        )

        val decoded = decodeScaledOrientedBitmap(uri, inputImage.rotationDegrees)
        if (decoded != null) {
            try {
                val roadResult = LiveTrackRoadAnalyzer.analyze(decoded)
                parsed = enrichParsedWithVisualRoad(parsed, roadResult)
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        }
        return parsed
    }

    /**
     * OverlayCaptureService কর্তৃক সরাসরি র‍্যামে (ফাইল সেভ ছাড়াই) লাইভ OCR + রোড % +
     * PodiumWinnerMatcher বিশ্লেষণের জন্য ব্যবহৃত।
     */
    suspend fun analyzeLiveBitmaps(
        ocrBitmap: Bitmap,
        colorBitmap: Bitmap,
        maskedBounds: BitmapPreprocessor.MaskBounds? = null
    ): ParsedScreenshotResult {
        val ocrImage = InputImage.fromBitmap(ocrBitmap, 0)
        val ocrText = recognizer.process(ocrImage).await()
        var parsed = ChametScreenshotParser.parse(
            imageWidth = ocrBitmap.width,
            imageHeight = ocrBitmap.height,
            lines = extractLines(ocrText)
        )

        if (ocrBitmap !== colorBitmap &&
            parsed.detectedWinner == null &&
            (parsed.hasOutcomeBanner || !parsed.isComplete)
        ) {
            val rawImage = InputImage.fromBitmap(colorBitmap, 0)
            val rawText = recognizer.process(rawImage).await()
            val rawParsed = ChametScreenshotParser.parse(
                imageWidth = colorBitmap.width,
                imageHeight = colorBitmap.height,
                lines = extractLines(rawText)
            )
            if (rawParsed.detectedWinner != null ||
                (rawParsed.hasOutcomeBanner && !parsed.hasOutcomeBanner) ||
                (rawParsed.isComplete && !parsed.isComplete)
            ) {
                parsed = rawParsed
            }
        }

        // ভিজ্যুয়াল রোড টাইপ ও চলমান রেস % বিশ্লেষণ (সব ৬টি রোডের টেক্সচার + রঙ থেকে)
        if (!colorBitmap.isRecycled) {
            val roadResult = LiveTrackRoadAnalyzer.analyze(colorBitmap, maskedBounds)
            parsed = enrichParsedWithVisualRoad(parsed, roadResult)
        }

        // ভিজ্যুয়াল পোডিয়াম ফলব্যাক ("YOU WIN" ব্যানারে গাড়ির নাম না থাকলে)
        val activeCards = parsed.cards.mapNotNull { it.vehicle }
        if (parsed.detectedWinner == null && activeCards.size == 3 && !colorBitmap.isRecycled) {
            val strictMode = !parsed.hasOutcomeBanner
            val visualMatch = PodiumWinnerMatcher.matchWinningCard(
                colorBitmap = colorBitmap,
                outcomeAnchorTopY = parsed.outcomeAnchorTopY,
                strictVisualOnly = strictMode,
                maskedRect = maskedBounds
            )
            if (visualMatch != null) {
                val matchedCar = activeCards.getOrNull(visualMatch.cardIndex)
                if (matchedCar != null) {
                    parsed = parsed.copy(detectedWinner = matchedCar)
                }
            }
        }

        return parsed
    }

    private fun enrichParsedWithVisualRoad(
        parsed: ParsedScreenshotResult,
        roadResult: LiveTrackAnalysisResult
    ): ParsedScreenshotResult {
        if (roadResult.mode == RoadAnalysisMode.NONE) return parsed

        val fallbackTrack = parsed.knownTrack ?: roadResult.visualKnownTrack
        val fallbackSlot = parsed.knownSlot ?: roadResult.visualKnownSlot
        val cleanedWarnings = if (fallbackTrack != null || roadResult.segments.isNotEmpty()) {
            parsed.warnings.filterNot { it.contains("ট্র্যাকের নাম স্পষ্ট") }
        } else {
            parsed.warnings
        }
        return parsed.copy(
            knownTrack = fallbackTrack,
            knownSlot = fallbackSlot,
            warnings = cleanedWarnings,
            roadAnalysis = roadResult
        )
    }

    private fun decodeScaledOrientedBitmap(uri: Uri, rotationDegrees: Int): Bitmap? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while (origW / sampleSize > 1280) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val effectiveDeg = if (rotationDegrees != 0) rotationDegrees else readExifRotation(uri)
            if (effectiveDeg == 0) {
                raw
            } else {
                val matrix = Matrix().apply { postRotate(effectiveDeg.toFloat()) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                if (rotated !== raw) raw.recycle()
                rotated
            }
        }.getOrNull()
    }

    private fun readExifRotation(uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    private fun extractLines(visionText: Text): List<OcrTextLine> = buildList {
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                add(
                    OcrTextLine(
                        text = line.text,
                        centerX = box.exactCenterX(),
                        centerY = box.exactCenterY(),
                        left = box.left.toFloat(),
                        top = box.top.toFloat(),
                        right = box.right.toFloat(),
                        bottom = box.bottom.toFloat()
                    )
                )
            }
        }
    }
}
