package com.raceiq.pro.ocr

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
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

        val lines = buildList {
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
            lines = lines
        )
    }
}
