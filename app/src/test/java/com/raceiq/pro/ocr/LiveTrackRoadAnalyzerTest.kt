package com.raceiq.pro.ocr

import com.raceiq.pro.engine.RoadAnalysisMode
import com.raceiq.pro.engine.TrackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LiveTrackRoadAnalyzerTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun solidGrid(w: Int, h: Int, colorProvider: (Int, Int) -> Int): PodiumWinnerMatcher.PixelGrid {
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = colorProvider(x, y)
            }
        }
        return PodiumWinnerMatcher.ArrayPixelGrid(w, h, pixels)
    }

    @Test
    fun classifiesAllSixRoadTypeTexturesAccurately() {
        val w = 160
        val h = 120

        val expressway = solidGrid(w, h) { _, y ->
            if (y in 56..63) rgb(245, 245, 245) else rgb(166, 166, 166)
        }
        val highway = solidGrid(w, h) { x, y ->
            if (y in 57..62 && (x / 20) % 2 == 0) rgb(235, 190, 40) else rgb(144, 142, 139)
        }
        val potholes = solidGrid(w, h) { x, y ->
            if ((x - 45) * (x - 45) + (y - 60) * (y - 60) < 180) rgb(62, 62, 62) else rgb(109, 109, 109)
        }
        val dirt = solidGrid(w, h) { _, _ -> rgb(120, 82, 42) }
        val desert = solidGrid(w, h) { _, y ->
            if (y in 58..60) rgb(85, 75, 55) else rgb(220, 196, 128)
        }
        val bumpy = solidGrid(w, h) { x, _ ->
            if ((x / 12) % 2 == 0) rgb(180, 152, 92) else rgb(96, 84, 58)
        }

        assertEquals(TrackType.EXPRESSWAY, LiveTrackRoadAnalyzer.classifyPatchInGrid(expressway, 0, 0, w, h))
        assertEquals(TrackType.HIGHWAY, LiveTrackRoadAnalyzer.classifyPatchInGrid(highway, 0, 0, w, h))
        assertEquals(TrackType.POTHOLES, LiveTrackRoadAnalyzer.classifyPatchInGrid(potholes, 0, 0, w, h))
        assertEquals(TrackType.DIRT, LiveTrackRoadAnalyzer.classifyPatchInGrid(dirt, 0, 0, w, h))
        assertEquals(TrackType.DESERT, LiveTrackRoadAnalyzer.classifyPatchInGrid(desert, 0, 0, w, h))
        assertEquals(TrackType.BUMPY, LiveTrackRoadAnalyzer.classifyPatchInGrid(bumpy, 0, 0, w, h))
    }

    @Test
    fun analyzesOngoingThreeLaneTrackWithSegmentsAndMasksFloatingOverlay() {
        val w = 360
        val h = 400
        val topCurbY0 = 280
        val topCurbY1 = 285
        val botCurbY0 = 370
        val botCurbY1 = 375
        val trackLeft = 20
        val trackRight = 340 // total 320px -> 40% = 128px, 20% = 64px, 40% = 128px
        val seg1End = trackLeft + 128
        val seg2End = seg1End + 64

        val grid = solidGrid(w, h) { x, y ->
            when {
                y in topCurbY0..topCurbY1 || y in botCurbY0..botCurbY1 -> {
                    if ((x / 12) % 2 == 0) rgb(240, 60, 80) else rgb(248, 248, 248)
                }
                y in (topCurbY1 + 1) until botCurbY0 -> {
                    when {
                        x < trackLeft || x >= trackRight -> {
                            val check = ((x / 4) + (y / 4)) % 2 == 0
                            if (check) rgb(20, 20, 20) else rgb(245, 245, 245)
                        }
                        x < seg1End -> rgb(162, 162, 162) // Expressway (40%)
                        x < seg2End -> rgb(125, 81, 36)   // Dirt (20%)
                        else -> rgb(235, 209, 129)        // Desert (40%)
                    }
                }
                else -> rgb(14, 24, 96)
            }
        }

        // ভাসমান HUD প্রথম ও দ্বিতীয় লেনের অংশ ঢেকে রেখেছে ধরে নিয়ে পরীক্ষা
        val hudMask = BitmapPreprocessor.MaskBounds(
            left = 135,
            top = 286,
            right = 230,
            bottom = 342
        )

        val result = LiveTrackRoadAnalyzer.analyzeGrid(grid, maskedRect = hudMask)

        assertEquals(RoadAnalysisMode.ONGOING_RACE, result.mode)
        assertEquals(3, result.segments.size)
        assertEquals(TrackType.EXPRESSWAY, result.segments[0].trackType)
        assertEquals(TrackType.DIRT, result.segments[1].trackType)
        assertEquals(TrackType.DESERT, result.segments[2].trackType)

        assertTrue("Expected ~40% Expressway, got ${result.segments[0].percentage}", abs(result.segments[0].percentage - 40.0) <= 3.0)
        assertTrue("Expected ~20% Dirt, got ${result.segments[1].percentage}", abs(result.segments[1].percentage - 20.0) <= 3.0)
        assertTrue("Expected ~40% Desert, got ${result.segments[2].percentage}", abs(result.segments[2].percentage - 40.0) <= 3.0)
        assertEquals(100.0, result.segments.sumOf { it.percentage }, 0.2)
    }

    @Test
    fun detectsPreRaceRevealedSlotFromCurbAndRoadTexture() {
        val w = 360
        val h = 600
        // Pre-race band sits around y = 0.635h..0.690h (y=381..414) with Middle slot revealed (Desert)
        val topCurb = 381..384
        val botCurb = 411..414
        val roadBand = 385..410
        val midX = 132..228 // ~0.365w..0.635w

        val grid = solidGrid(w, h) { x, y ->
            when {
                x in midX && (y in topCurb || y in botCurb) -> {
                    if ((x / 10) % 2 == 0) rgb(235, 65, 90) else rgb(245, 245, 245)
                }
                x in midX && y in roadBand -> rgb(235, 209, 129) // Desert
                y in roadBand && x in 18..342 -> rgb(108, 108, 108) // Hidden ??? boxes
                else -> rgb(14, 24, 96)
            }
        }

        val result = LiveTrackRoadAnalyzer.analyzeGrid(grid)
        assertEquals(RoadAnalysisMode.PRE_RACE_PREVIEW, result.mode)
        assertEquals(com.raceiq.pro.engine.TrackSlot.MIDDLE, result.visualKnownSlot)
        assertEquals(TrackType.DESERT, result.visualKnownTrack)
    }
}
