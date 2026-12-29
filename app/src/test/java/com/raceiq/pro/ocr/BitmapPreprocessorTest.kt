package com.raceiq.pro.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BitmapPreprocessorTest {

    @Test
    fun computeOutputMaskBoundsScalesAndAdjustsForTopCrop() {
        // Source 1440x3200 with 64px top crop -> cropped height 3136, scaled to 1280x2787
        val mask = BitmapPreprocessor.computeOutputMaskBounds(
            sourceWidth = 1440,
            sourceHeight = 3200,
            topCropPx = 64,
            outputWidth = 1280,
            outputHeight = 2787,
            overlayLeft = 100,
            overlayTop = 300,
            overlayRight = 600,
            overlayBottom = 900,
            paddingPx = 6
        )

        assertNotNull(mask)
        val nonNull = mask!!
        assertTrue(nonNull.left in 75..95)
        assertTrue(nonNull.top in 195..220)
        assertTrue(nonNull.right in 525..550)
        assertTrue(nonNull.bottom in 730..760)
        assertTrue(nonNull.contains(200, 400))
    }

    @Test
    fun computeOutputMaskBoundsReturnsNullForEmptyOrInvalidRects() {
        assertNull(
            BitmapPreprocessor.computeOutputMaskBounds(
                sourceWidth = 1080,
                sourceHeight = 2400,
                topCropPx = 48,
                outputWidth = 1080,
                outputHeight = 2352,
                overlayLeft = 500,
                overlayTop = 500,
                overlayRight = 500,
                overlayBottom = 800
            )
        )
        assertNull(
            BitmapPreprocessor.computeOutputMaskBounds(
                sourceWidth = 0,
                sourceHeight = 2400,
                topCropPx = 0,
                outputWidth = 1080,
                outputHeight = 2400,
                overlayLeft = 10,
                overlayTop = 10,
                overlayRight = 200,
                overlayBottom = 200
            )
        )
    }
}
