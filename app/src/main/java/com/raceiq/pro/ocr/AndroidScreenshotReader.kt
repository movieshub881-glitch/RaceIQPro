package com.raceiq.pro.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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

        return ChametScreenshotParser.parse(
            imageWidth = effectiveW,
            imageHeight = effectiveH,
            lines = extractLines(visionText)
        )
    }

    /**
     * Used by OverlayCaptureService for zero-disk live screen capture analysis, including
     * un-contrasted retry and PodiumWinnerMatcher visual fallback when "YOU WIN" omits text.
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

        // Visual podium fallback when Chamet shows "YOU WIN" with podium sprite instead of car name text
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
