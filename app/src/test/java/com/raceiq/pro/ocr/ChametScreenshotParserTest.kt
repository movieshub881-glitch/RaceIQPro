package com.raceiq.pro.ocr

import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChametScreenshotParserTest {

    @Test
    fun parsesChametPreRace1ScreenshotLayoutAccurately() {
        // Mirrors pre_race1.png (720x1600): Middle Desert, ATV 5.6/3.5 12,987,007, Motorcycle 36.1/3.7 2,027,386, Stock Car 1.2/2.5 58,198,582
        val lines = listOf(
            OcrTextLine("1648 / 74,067,818 | 1s", centerX = 280f, centerY = 850f),
            OcrTextLine("???", centerX = 140f, centerY = 920f),
            OcrTextLine("Desert >", centerX = 360f, centerY = 920f),
            OcrTextLine("???", centerX = 580f, centerY = 920f),
            // Card 1 (Left)
            OcrTextLine("5.6/3.5", centerX = 85f, centerY = 1090f),
            OcrTextLine("ATV", centerX = 140f, centerY = 1265f),
            OcrTextLine("12,987,007", centerX = 140f, centerY = 1295f),
            // Card 2 (Middle)
            OcrTextLine("36.1/3.7", centerX = 310f, centerY = 1090f),
            OcrTextLine("Motorcycle", centerX = 360f, centerY = 1265f),
            OcrTextLine("2,027,386", centerX = 360f, centerY = 1295f),
            // Card 3 (Right)
            OcrTextLine("1.2/2.5", centerX = 530f, centerY = 1090f),
            OcrTextLine("Stock Car", centerX = 580f, centerY = 1265f),
            OcrTextLine("58,198,582", centerX = 580f, centerY = 1295f)
        )

        val parsed = ChametScreenshotParser.parse(720, 1600, lines)

        assertTrue(parsed.isComplete)
        assertEquals(TrackType.DESERT, parsed.knownTrack)
        assertEquals(TrackSlot.MIDDLE, parsed.knownSlot)
        assertEquals(Vehicle.ATV, parsed.cards[0].vehicle)
        assertEquals(5.6, parsed.cards[0].liveOdds!!, 1e-6)
        assertEquals(12.987007, parsed.cards[0].poolMillions!!, 1e-5)

        assertEquals(Vehicle.MOTORCYCLE, parsed.cards[1].vehicle)
        assertEquals(36.1, parsed.cards[1].liveOdds!!, 1e-6)

        assertEquals(Vehicle.STOCK_CAR, parsed.cards[2].vehicle)
        assertEquals(1.2, parsed.cards[2].liveOdds!!, 1e-6)
        assertEquals(58.198582, parsed.cards[2].poolMillions!!, 1e-5)
    }

    @Test
    fun infersVehicleFromBaseOddsWhenNameIsMissedAndHandlesLeftSlot() {
        val lines = listOf(
            OcrTextLine("Expressway >", centerX = 140f, centerY = 920f),
            OcrTextLine("4.8/2.5", centerX = 85f, centerY = 1090f), // Stock Car missed name -> inferred from 2.5
            OcrTextLine("11,402,692", centerX = 140f, centerY = 1295f),
            OcrTextLine("1.4/4.7", centerX = 310f, centerY = 1090f),
            OcrTextLine("Supercar", centerX = 360f, centerY = 1265f),
            OcrTextLine("38,794,868", centerX = 360f, centerY = 1295f),
            OcrTextLine("11.2/3.5", centerX = 530f, centerY = 1090f),
            OcrTextLine("ATV", centerX = 580f, centerY = 1265f),
            OcrTextLine("4,680,339", centerX = 580f, centerY = 1295f)
        )

        val parsed = ChametScreenshotParser.parse(720, 1600, lines)
        assertEquals(TrackType.EXPRESSWAY, parsed.knownTrack)
        assertEquals(TrackSlot.LEFT, parsed.knownSlot)
        assertEquals(Vehicle.STOCK_CAR, parsed.cards[0].vehicle)
        assertEquals(Vehicle.SUPERCAR, parsed.cards[1].vehicle)
        assertEquals(Vehicle.ATV, parsed.cards[2].vehicle)
        assertNotNull(parsed.cards[0].liveOdds)
    }

    @Test
    fun handlesDashBeforeOddsAtRoundStart() {
        val lines = listOf(
            OcrTextLine("Dirt", centerX = 360f, centerY = 920f),
            OcrTextLine("-/2.6", centerX = 90f, centerY = 1090f),
            OcrTextLine("SUV", centerX = 140f, centerY = 1265f),
            OcrTextLine("-/3.5", centerX = 310f, centerY = 1090f),
            OcrTextLine("ATV", centerX = 360f, centerY = 1265f),
            OcrTextLine("1.0/2.7", centerX = 530f, centerY = 1090f),
            OcrTextLine("Car", centerX = 580f, centerY = 1265f)
        )

        val parsed = ChametScreenshotParser.parse(720, 1600, lines)
        assertTrue(parsed.isComplete)
        assertEquals(null, parsed.cards[0].liveOdds)
        assertEquals(2.6, parsed.cards[0].baseOdds!!, 1e-6)
        assertEquals(1.0, parsed.cards[2].liveOdds!!, 1e-6)
        assertEquals(Vehicle.CAR, parsed.cards[2].vehicle)
    }

    @Test
    fun extractsWinnerFromStandardWonAndJoinedWonBanners() {
        val lines = listOf(
            OcrTextLine("ATV won, Next 9 s", centerX = 360f, centerY = 540f, left = 180f, top = 510f, right = 540f, bottom = 570f),
            OcrTextLine("Desert >", centerX = 360f, centerY = 920f),
            OcrTextLine("ATV", centerX = 140f, centerY = 1265f),
            OcrTextLine("Motorcycle", centerX = 360f, centerY = 1265f),
            OcrTextLine("Stock Car", centerX = 580f, centerY = 1265f)
        )

        val parsed = ChametScreenshotParser.parse(720, 1600, lines)
        assertTrue(parsed.hasOutcomeBanner)
        assertEquals(Vehicle.ATV, parsed.detectedWinner)

        val joinedParsed = ChametScreenshotParser.parse(
            720,
            1600,
            listOf(
                OcrTextLine("SUVwon, Next 8s", centerX = 360f, centerY = 540f, left = 200f, top = 520f, right = 520f, bottom = 560f),
                OcrTextLine("Dirt", centerX = 360f, centerY = 920f)
            )
        )
        assertTrue(joinedParsed.hasOutcomeBanner)
        assertEquals(Vehicle.SUV, joinedParsed.detectedWinner)
    }

    @Test
    fun detectsYouWinOutcomeBannerAndCapturesAnchorTopYForVisualPodium() {
        val lines = listOf(
            OcrTextLine("YOU WIN", centerX = 360f, centerY = 480f, left = 220f, top = 445f, right = 500f, bottom = 515f),
            OcrTextLine("Highway", centerX = 140f, centerY = 920f),
            OcrTextLine("Supercar", centerX = 140f, centerY = 1265f),
            OcrTextLine("Car", centerX = 360f, centerY = 1265f),
            OcrTextLine("ORV", centerX = 580f, centerY = 1265f)
        )

        val parsed = ChametScreenshotParser.parse(720, 1600, lines)
        assertTrue(parsed.hasOutcomeBanner)
        assertEquals(445, parsed.outcomeAnchorTopY)
        assertEquals(null, parsed.detectedWinner)
    }

    @Test
    fun extractsBettingCountdownBettorCountAndIgnoresNextRoundBanner() {
        val lines = listOf(
            OcrTextLine("1648 / 74,067,818 | 18s", centerX = 280f, centerY = 850f),
            OcrTextLine("Expressway >", centerX = 140f, centerY = 920f),
            OcrTextLine("1.4/4.7", centerX = 85f, centerY = 1090f),
            OcrTextLine("Supercar", centerX = 140f, centerY = 1265f),
            OcrTextLine("38,794,868", centerX = 140f, centerY = 1295f)
        )
        val parsed = ChametScreenshotParser.parse(720, 1600, lines)
        assertEquals(18, parsed.countdownSecondsRemaining)
        assertEquals(1648, parsed.reportedBettors)
        assertEquals(74.067818, parsed.reportedTotalPoolMillions!!, 1e-4)

        val outcomeLines = listOf(
            OcrTextLine("ATV won, Next 9 s", centerX = 360f, centerY = 540f, left = 180f, top = 510f, right = 540f, bottom = 570f),
            OcrTextLine("Desert >", centerX = 360f, centerY = 920f)
        )
        val outcomeParsed = ChametScreenshotParser.parse(720, 1600, outcomeLines)
        assertEquals(null, outcomeParsed.countdownSecondsRemaining)
    }
}
