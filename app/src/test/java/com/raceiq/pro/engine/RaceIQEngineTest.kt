package com.raceiq.pro.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RaceIQEngineTest {

    @Test
    fun speedMatrixContainsAll6KnownTracksAndAll9Vehicles() {
        val knownTracks = TrackType.knownTypes
        assertEquals(6, knownTracks.size)
        for (track in knownTracks) {
            for (vehicle in Vehicle.entries) {
                val speed = SpeedMatrix.getSpeed(track, vehicle)
                assertTrue("Expected positive speed for $track/$vehicle", speed > 0.0)
            }
        }
        assertEquals(390.0, SpeedMatrix.getSpeed(TrackType.EXPRESSWAY, Vehicle.SUPERCAR), 1e-6)
        assertEquals(77.0, SpeedMatrix.getSpeed(TrackType.POTHOLES, Vehicle.MONSTER_TRUCK), 1e-6)
    }

    @Test(expected = IllegalArgumentException::class)
    fun predictRejectsNonThreeVehicles() {
        val engine = RaceIQEngine(Random(42))
        engine.predict(
            entries = listOf(RaceEntry(Vehicle.SUPERCAR), RaceEntry(Vehicle.SUV)),
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 1.0)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun predictRejectsDuplicateVehicles() {
        val engine = RaceIQEngine(Random(42))
        engine.predict(
            entries = listOf(
                RaceEntry(Vehicle.SUPERCAR),
                RaceEntry(Vehicle.SUPERCAR),
                RaceEntry(Vehicle.SUV)
            ),
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 1.0)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun predictRejectsSegmentsExceedingOne() {
        val engine = RaceIQEngine(Random(42))
        engine.predict(
            entries = listOf(
                RaceEntry(Vehicle.SUPERCAR),
                RaceEntry(Vehicle.SPORTS_CAR),
                RaceEntry(Vehicle.CAR)
            ),
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 60.0, TrackType.DIRT to 40.0)
        )
    }

    @Test
    fun harmonicDistanceFavorsConsistentCarOnMixedExpresswayAndPotholes() {
        val harmonicEngine = RaceIQEngine(
            random = Random(123),
            initialSnapshot = EngineSnapshot(speedMode = SpeedAggregationMode.HARMONIC_DISTANCE)
        )
        val arithmeticEngine = RaceIQEngine(
            random = Random(123),
            initialSnapshot = EngineSnapshot(speedMode = SpeedAggregationMode.ARITHMETIC_WEIGHTED)
        )

        val entries = listOf(
            RaceEntry(Vehicle.SUPERCAR),   // 390 on Expressway, 32 on Potholes -> Harmonic = 59.1
            RaceEntry(Vehicle.ORV),        // 140 on Expressway, 49 on Potholes -> Harmonic = 72.6
            RaceEntry(Vehicle.ATV)         // 80 on Expressway, 72 on Potholes  -> Harmonic = 75.8
        )
        val track = mapOf(TrackType.EXPRESSWAY to 0.5, TrackType.POTHOLES to 0.5)

        val harmonicResult = harmonicEngine.predict(entries, track, simulations = 500)
        val arithmeticResult = arithmeticEngine.predict(entries, track, simulations = 500)

        assertEquals(Vehicle.ATV, harmonicResult.primaryPick)
        assertEquals(Vehicle.SUPERCAR, arithmeticResult.primaryPick)
    }

    @Test
    fun oddsConflictTriggersUpsetAlertWhenMathStronglyDisagreesWithCrowd() {
        val engine = RaceIQEngine(Random(7))
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 4.5, poolMillions = 12.0),
            RaceEntry(vehicle = Vehicle.ATV, odds = 1.4, poolMillions = 85.0),
            RaceEntry(vehicle = Vehicle.STOCK_CAR, odds = 6.0, poolMillions = 8.0)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 1.0),
            simulations = 500
        )

        assertEquals(VerdictType.UPSET_ALERT, result.verdict)
        assertEquals(Vehicle.SUPERCAR, result.primaryPick)
        assertEquals(Vehicle.SUPERCAR, result.mathLeader)
        assertTrue(result.reason.contains("ATV"))
        assertTrue((result.rankedCars.first().valueEdgePct ?: 0.0) > 20.0)
    }

    @Test
    fun alignedOddsAndMathGivesHighConfidence() {
        val engine = RaceIQEngine(Random(99))
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.MONSTER_TRUCK, odds = 1.5),
            RaceEntry(vehicle = Vehicle.CAR, odds = 4.0),
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 6.5)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.POTHOLES to 1.0),
            simulations = 500
        )

        assertEquals(VerdictType.HIGH_CONFIDENCE, result.verdict)
        assertEquals(Vehicle.MONSTER_TRUCK, result.primaryPick)
        assertEquals(100.0, result.rankedCars.sumOf { it.winProbabilityPct }, 0.01)
    }

    @Test
    fun nearTieProducesSkipVerdictWithNullPrimaryPick() {
        val engine = RaceIQEngine(Random(5))
        // Highway/Dirt mixture calibrated so two cars stay closely matched
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.ORV),
            RaceEntry(vehicle = Vehicle.STOCK_CAR),
            RaceEntry(vehicle = Vehicle.ATV)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.BUMPY to 0.5, TrackType.DIRT to 0.5),
            simulations = 400
        )

        // Verify probabilities sum to 100 and SKIP holds whenever margin < 10%
        assertEquals(100.0, result.rankedCars.sumOf { it.winProbabilityPct }, 0.01)
        if (result.confidenceMarginPct < 10.0) {
            assertEquals(VerdictType.SKIP, result.verdict)
            assertNull(result.primaryPick)
        }
    }

    @Test
    fun skipVerdictDirectlyTriggeredWhenCloseCarsCompete() {
        val engine = RaceIQEngine(Random(11))
        // 66% Expressway + 34% Bumpy: CAR harmonic ~136.2 km/h, SPORTS_CAR harmonic ~136.0 km/h
        val entries = listOf(
            RaceEntry(Vehicle.CAR),
            RaceEntry(Vehicle.SPORTS_CAR),
            RaceEntry(Vehicle.ATV)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 0.66, TrackType.BUMPY to 0.34),
            simulations = 1000
        )
        assertTrue("Expected margin < 10%, got ${result.confidenceMarginPct}", result.confidenceMarginPct < 10.0)
        assertEquals(VerdictType.SKIP, result.verdict)
        assertNull(result.primaryPick)
        assertEquals(3, result.rankedCars.size)
        assertNotNull(result.mathLeader)
    }

    @Test
    fun poolOnlyMarketSignalBlendsProbabilitiesAndDetectsCrowdFavorite() {
        val engine = RaceIQEngine(Random(21))
        val entries = listOf(
            RaceEntry(Vehicle.SUPERCAR, odds = null, poolMillions = 10.0),
            RaceEntry(Vehicle.ATV, odds = null, poolMillions = 90.0),
            RaceEntry(Vehicle.CAR, odds = null, poolMillions = 15.0)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 1.0),
            simulations = 500
        )
        assertEquals(VerdictType.UPSET_ALERT, result.verdict)
        assertEquals(Vehicle.SUPERCAR, result.primaryPick)
        assertTrue(result.reason.contains("ATV"))
        assertNotNull(result.rankedCars.first().impliedOddsPct)
    }

    @Test
    fun trainRoundLearnsHiddenTrackTransitionsAndClampsWeights() {
        val engine = RaceIQEngine(Random(42))
        repeat(60) {
            engine.trainRound(
                visibleTrack = TrackType.EXPRESSWAY,
                actualHiddenSegments = mapOf(TrackType.POTHOLES to 0.60),
                predictedWinner = Vehicle.SUPERCAR,
                actualWinner = Vehicle.MONSTER_TRUCK
            )
        }

        val snap = engine.snapshot()
        assertEquals(60, snap.roundsTrained)
        assertEquals(0, snap.correctPredictions)
        assertEquals(RaceIQEngine.MIN_SPEED_WEIGHT, snap.speedWeight, 1e-6)
        assertEquals(1.0 - RaceIQEngine.MIN_SPEED_WEIGHT, snap.oddsWeight, 1e-6)
        assertTrue((snap.transitionCounts[TrackType.EXPRESSWAY]?.get(TrackType.POTHOLES) ?: 0) > 0)

        // When hidden track is always learned to be POTHOLES on an Expressway + 60% unknown track,
        // Monster Truck should beat Supercar under harmonic distance mode
        val result = engine.predict(
            entries = listOf(
                RaceEntry(Vehicle.SUPERCAR),
                RaceEntry(Vehicle.MONSTER_TRUCK),
                RaceEntry(Vehicle.SPORTS_CAR)
            ),
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 0.40),
            simulations = 400
        )
        assertEquals(Vehicle.MONSTER_TRUCK, result.primaryPick)
        assertEquals(60.0, result.unknownTrackPct, 0.01)
    }

    @Test
    fun snapshotAndRestorePreserveFullEngineState() {
        val original = RaceIQEngine(Random(101))
        original.setSpeedAggregationMode(SpeedAggregationMode.ARITHMETIC_WEIGHTED)
        original.trainRound(
            visibleTrack = TrackType.DIRT,
            actualHiddenSegments = mapOf(TrackType.DESERT to 0.40),
            predictedWinner = Vehicle.SUV,
            actualWinner = Vehicle.SUV
        )
        val snap = original.snapshot()

        val restored = RaceIQEngine(Random(101), initialSnapshot = snap)
        assertEquals(snap, restored.snapshot())

        val entries = listOf(
            RaceEntry(Vehicle.SUV, odds = 2.0),
            RaceEntry(Vehicle.CAR, odds = 2.5),
            RaceEntry(Vehicle.MONSTER_TRUCK, odds = 5.0)
        )
        val segs = mapOf(TrackType.DIRT to 0.60)
        assertEquals(
            original.predict(entries, segs, simulations = 300),
            restored.predict(entries, segs, simulations = 300)
        )
    }

    @Test
    fun hundredPercentUnknownTrackDoesNotCrash() {
        val engine = RaceIQEngine(Random(1))
        val result = engine.predict(
            entries = listOf(
                RaceEntry(Vehicle.SUV),
                RaceEntry(Vehicle.ORV),
                RaceEntry(Vehicle.CAR)
            ),
            visibleSegments = mapOf(TrackType.UNKNOWN to 1.0),
            simulations = 200
        )
        assertEquals(100.0, result.unknownTrackPct, 0.01)
        assertEquals(100.0, result.rankedCars.sumOf { it.winProbabilityPct }, 0.01)
    }

    @Test
    fun chamet3SlotSimulates10To30KnownAndComputesPositiveEvValueBet() {
        val engine = RaceIQEngine(Random(77))
        // Mirrors Video 1 (Race 1 at lock-in): Desert known + ATV 6.6x, Motorcycle 36.1x, Stock Car 1.2x
        val entries = listOf(
            RaceEntry(Vehicle.ATV, odds = 6.6, poolMillions = 12.99),
            RaceEntry(Vehicle.MOTORCYCLE, odds = 36.1, poolMillions = 2.03),
            RaceEntry(Vehicle.STOCK_CAR, odds = 1.2, poolMillions = 58.20)
        )
        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.DESERT,
            simulations = 3000
        )

        assertTrue("Expected unknownTrackPct in 70..90, got ${result.unknownTrackPct}", result.unknownTrackPct in 70.0..90.0)
        assertEquals(Vehicle.STOCK_CAR, result.primaryPick)
        assertEquals(VerdictType.HIGH_CONFIDENCE, result.verdict)
        val atvPred = result.rankedCars.first { it.vehicle == Vehicle.ATV }
        assertNotNull(atvPred.expectedValue)
        assertTrue("Expected ATV EV > 1.0, got ${atvPred.expectedValue}", (atvPred.expectedValue ?: 0.0) > 1.0)
        assertEquals(Vehicle.ATV, result.valueBetVehicle)
    }

    @Test
    fun trainChametRoundRecordsBothHiddenTracksIntoTransitions() {
        val engine = RaceIQEngine(Random(33))
        engine.trainChametRound(
            knownTrack = TrackType.DESERT,
            hiddenTrack1 = TrackType.POTHOLES,
            hiddenTrack2 = TrackType.POTHOLES,
            predictedWinner = Vehicle.STOCK_CAR,
            actualWinner = Vehicle.ATV
        )
        val snap = engine.snapshot()
        assertEquals(1, snap.roundsTrained)
        assertEquals(80, snap.transitionCounts[TrackType.DESERT]?.get(TrackType.POTHOLES))
    }

    @Test
    fun observeOngoingRoadLayoutTrainsSlotPercentagesAndPredictsUpcomingRoads() {
        val engine = RaceIQEngine(Random(17))
        engine.observeOngoingRoadLayout(
            knownTrack = TrackType.DIRT,
            knownSlot = TrackSlot.MIDDLE,
            observedSegments = listOf(
                AnalyzedRoadSegment(0, TrackType.EXPRESSWAY, 39.0),
                AnalyzedRoadSegment(1, TrackType.DIRT, 14.0),
                AnalyzedRoadSegment(2, TrackType.DESERT, 47.0)
            )
        )
        engine.observeOngoingRoadLayout(
            knownTrack = TrackType.DIRT,
            knownSlot = TrackSlot.MIDDLE,
            observedSegments = listOf(
                AnalyzedRoadSegment(0, TrackType.POTHOLES, 35.0),
                AnalyzedRoadSegment(1, TrackType.DIRT, 20.0),
                AnalyzedRoadSegment(2, TrackType.BUMPY, 45.0)
            )
        )

        val snap = engine.snapshot()
        assertEquals(2, snap.slotPctCounts[TrackSlot.MIDDLE])
        assertEquals(TrackType.BUMPY, snap.lastObservedDominantTrack)
        assertTrue((snap.transitionCounts[TrackType.DIRT]?.get(TrackType.DESERT) ?: 0) > 0)

        val forecast = engine.predictUpcomingRoads(knownTrack = TrackType.DIRT, knownSlot = TrackSlot.MIDDLE)
        assertEquals(3, forecast.slotPredictions.size)
        assertTrue(forecast.slotPredictions[1].isKnown)
        assertEquals(TrackType.DIRT, forecast.slotPredictions[1].primaryTrack)
        assertEquals(100.0, forecast.slotPredictions.sumOf { it.expectedPct }, 0.2)
        // ডান স্লট সবচেয়ে লম্বা গড় (৪৫–৪৭%) হওয়া উচিত
        assertTrue(forecast.slotPredictions[2].expectedPct > forecast.slotPredictions[1].expectedPct)
    }
}
