package com.raceiq.pro.service

import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.ocr.ParsedScreenshotResult
import com.raceiq.pro.ocr.ParsedVehicleCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RaceAutoSessionCoordinatorTest {

    private fun sampleDesertCards(
        atvOdds: Double = 5.6,
        motoOdds: Double = 36.1,
        stockOdds: Double = 1.2
    ) = listOf(
        ParsedVehicleCard(0, Vehicle.ATV, atvOdds, 3.5, 12.99),
        ParsedVehicleCard(1, Vehicle.MOTORCYCLE, motoOdds, 3.7, 2.03),
        ParsedVehicleCard(2, Vehicle.STOCK_CAR, stockOdds, 2.5, 58.20)
    )

    @Test
    fun autoFillsLineupAndPredictsThenUpdatesWhenOddsChange() {
        val engine = RaceIQEngine(Random(7))
        val coordinator = RaceAutoSessionCoordinator(engine)

        // অসম্পূর্ণ ফ্রেম (শুধু ট্র্যাক) -> প্রেডিকশন নেই
        val partialUpdate = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = emptyList()
            ),
            nowMillis = 1_000L
        )
        assertEquals(TrackType.DESERT, partialUpdate.overlayState.knownTrack)
        assertNull(partialUpdate.overlayState.prediction)

        // সম্পূর্ণ ফ্রেম -> অটো-ফিল + প্রেডিকশন
        val readyUpdate = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards()
            ),
            nowMillis = 2_500L
        )
        assertNotNull(readyUpdate.overlayState.prediction)
        assertEquals(Vehicle.STOCK_CAR, readyUpdate.overlayState.prediction?.primaryPick)
        assertTrue(readyUpdate.overlayState.syncSequence > partialUpdate.overlayState.syncSequence)

        // অডস বদলালে পুনরায় প্রেডিকশন আপডেট হয়
        val oddsUpdated = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards(atvOdds = 1.4, stockOdds = 4.8)
            ),
            nowMillis = 4_000L
        )
        assertTrue(oddsUpdated.overlayState.syncSequence > readyUpdate.overlayState.syncSequence)
        assertEquals(1.4, oddsUpdated.overlayState.cards[0].liveOdds!!, 1e-6)
    }

    @Test
    fun autoLogsWinnerOnceAndDebouncesCountdownFramesUntilNextRound() {
        val engine = RaceIQEngine(Random(11))
        val coordinator = RaceAutoSessionCoordinator(engine)

        // ১. সক্রিয় রেস ফ্রেম
        val preRace = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards()
            ),
            nowMillis = 10_000L
        )
        assertNotNull(preRace.overlayState.prediction)
        assertNull(preRace.newHistoryEntry)

        // ২. বিজয়ী ব্যানার ("ATV won, Next 9 s") -> ১ বার সেভ ও ট্রেইন হবে
        val winFrame1 = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards(),
                detectedWinner = Vehicle.ATV,
                hasOutcomeBanner = true
            ),
            nowMillis = 25_000L
        )
        assertNotNull(winFrame1.updatedSnapshot)
        assertNotNull(winFrame1.newHistoryEntry)
        assertEquals(Vehicle.ATV, winFrame1.newHistoryEntry?.actualWinner)
        assertEquals(1, winFrame1.updatedSnapshot?.roundsTrained)
        assertTrue(winFrame1.overlayState.isOutcomeLogged)

        // ৩. কাউন্টডাউনের পরের ফ্রেম ("Next 6 s") -> ডুপ্লিকেট লগ হবে না
        val winFrame2 = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards(),
                detectedWinner = Vehicle.ATV,
                hasOutcomeBanner = true
            ),
            nowMillis = 27_000L
        )
        assertNull(winFrame2.updatedSnapshot)
        assertNull(winFrame2.newHistoryEntry)
        assertEquals(1, engine.snapshot().roundsTrained)

        // ৪. পরবর্তী নতুন রেস শুরু (নতুন ট্র্যাক ও গাড়ি) -> লগ লক খুলে যাবে
        val nextRound = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.EXPRESSWAY,
                knownSlot = TrackSlot.LEFT,
                cards = listOf(
                    ParsedVehicleCard(0, Vehicle.SUPERCAR, 1.4, 4.7, 38.0),
                    ParsedVehicleCard(1, Vehicle.CAR, 5.2, 2.7, 10.0),
                    ParsedVehicleCard(2, Vehicle.SUV, 6.8, 2.6, 8.0)
                ),
                detectedWinner = null,
                hasOutcomeBanner = false
            ),
            nowMillis = 36_000L
        )
        assertFalse(nextRound.overlayState.isOutcomeLogged)
        assertNull(nextRound.overlayState.detectedWinner)
        assertEquals(TrackType.EXPRESSWAY, nextRound.overlayState.knownTrack)
        assertNotNull(nextRound.overlayState.prediction)
    }

    @Test
    fun ignoresWinnerThatWasNotPartOfActiveRaceLineup() {
        val engine = RaceIQEngine(Random(3))
        val coordinator = RaceAutoSessionCoordinator(engine)

        coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards()
            ),
            nowMillis = 1_000L
        )

        val falseBanner = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards(),
                detectedWinner = Vehicle.MONSTER_TRUCK, // এই রেসে নেই
                hasOutcomeBanner = true
            ),
            nowMillis = 5_000L
        )

        assertNull(falseBanner.newHistoryEntry)
        assertFalse(falseBanner.overlayState.isOutcomeLogged)
        assertEquals(0, engine.snapshot().roundsTrained)
    }

    @Test
    fun manualCycleAndQuickWinnerStayDistinctAndTrainEngine() {
        val engine = RaceIQEngine(Random(5))
        val coordinator = RaceAutoSessionCoordinator(engine)

        val trackUpdate = coordinator.cycleTrack(nowMillis = 1_000L)
        assertEquals(TrackType.EXPRESSWAY, trackUpdate.overlayState.knownTrack)

        val slotUpdate = coordinator.cycleSlot(nowMillis = 1_100L)
        assertEquals(TrackSlot.RIGHT, slotUpdate.overlayState.knownSlot)

        val carUpdate = coordinator.cycleVehicle(slotIndex = 0, nowMillis = 1_200L)
        val distinctCars = carUpdate.overlayState.cards.mapNotNull { it.vehicle }.distinct()
        assertEquals(3, distinctCars.size)
        assertNotNull(carUpdate.overlayState.prediction)

        val winner = carUpdate.overlayState.cards[0].vehicle!!
        val winSave = coordinator.logQuickWinner(winner = winner, nowMillis = 2_000L)
        assertNotNull(winSave.updatedSnapshot)
        assertNotNull(winSave.newHistoryEntry)
        assertEquals(winner, winSave.newHistoryEntry?.actualWinner)
        assertEquals(1, winSave.updatedSnapshot?.roundsTrained)
    }

    @Test
    fun ongoingRaceAnalysisUpdatesExactPredictionLearnsOnceAndRecordsSegments() {
        val engine = RaceIQEngine(Random(13))
        val coordinator = RaceAutoSessionCoordinator(engine)

        // ১. প্রি-রেস: মাঝের স্লটে Desert জানা আছে, বাকি ২টি ???
        val pre = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = TrackType.DESERT,
                knownSlot = TrackSlot.MIDDLE,
                cards = sampleDesertCards()
            ),
            nowMillis = 1_000L
        )
        assertNotNull(pre.overlayState.upcomingRoadPrediction)
        assertTrue((pre.overlayState.prediction?.unknownTrackPct ?: 0.0) > 65.0)

        // ২. চলমান রেস শুরু: ৩টি সেগমেন্টই মাপা গেছে (Potholes 46%, Desert 25%, Potholes 29%)
        val ongoingRoad = com.raceiq.pro.ocr.LiveTrackAnalysisResult(
            mode = com.raceiq.pro.engine.RoadAnalysisMode.ONGOING_RACE,
            segments = listOf(
                com.raceiq.pro.engine.AnalyzedRoadSegment(0, TrackType.POTHOLES, 46.0),
                com.raceiq.pro.engine.AnalyzedRoadSegment(1, TrackType.DESERT, 25.0),
                com.raceiq.pro.engine.AnalyzedRoadSegment(2, TrackType.POTHOLES, 29.0)
            ),
            confidence = 0.94
        )
        val live1 = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = null,
                knownSlot = null,
                cards = emptyList(),
                roadAnalysis = ongoingRoad
            ),
            nowMillis = 5_000L
        )
        assertEquals(com.raceiq.pro.engine.RoadAnalysisMode.ONGOING_RACE, live1.overlayState.roadAnalysisMode)
        assertEquals(3, live1.overlayState.ongoingSegments.size)
        assertEquals(0.0, live1.overlayState.prediction?.unknownTrackPct ?: -1.0, 0.01)
        assertNotNull(live1.updatedSnapshot)
        assertEquals(1, engine.snapshot().slotPctCounts[com.raceiq.pro.engine.TrackSlot.MIDDLE])
        val desertPotholesWeightAfterLive1 = engine.snapshot().transitionCounts[TrackType.DESERT]?.get(TrackType.POTHOLES)

        // ৩. চলমান রেসের ২য় ফ্রেম: রোড দ্বিতীয়বার ডাবল-কাউন্ট হবে না
        val live2 = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = null,
                knownSlot = null,
                cards = emptyList(),
                roadAnalysis = ongoingRoad
            ),
            nowMillis = 6_500L
        )
        assertNull(live2.updatedSnapshot)
        assertEquals(1, engine.snapshot().slotPctCounts[com.raceiq.pro.engine.TrackSlot.MIDDLE])

        // ৪. ফলাফল ব্যানার: হিস্ট্রিতে observedSegments সেভ হবে ও ট্রানজিশন ডাবল-কাউন্ট হবে না
        val win = coordinator.onScanResult(
            parsed = ParsedScreenshotResult(
                knownTrack = null,
                knownSlot = null,
                cards = emptyList(),
                detectedWinner = Vehicle.ATV,
                hasOutcomeBanner = true,
                roadAnalysis = ongoingRoad
            ),
            nowMillis = 12_000L
        )
        assertNotNull(win.newHistoryEntry)
        assertEquals(3, win.newHistoryEntry?.observedSegments?.size)
        assertEquals(1, engine.snapshot().roundsTrained)
        assertEquals(
            desertPotholesWeightAfterLive1,
            engine.snapshot().transitionCounts[TrackType.DESERT]?.get(TrackType.POTHOLES)
        )
    }
}
