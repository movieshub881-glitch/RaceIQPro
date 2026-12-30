package com.raceiq.pro.data

import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineStateCodecTest {

    @Test
    fun encodeAndDecodeSnapshotRoundTrip() {
        val snapshot = EngineSnapshot(
            transitionCounts = mapOf(
                TrackType.EXPRESSWAY to mapOf(TrackType.POTHOLES to 120, TrackType.DIRT to 45),
                TrackType.HIGHWAY to mapOf(TrackType.DESERT to 80)
            ),
            speedWeight = 0.81,
            oddsWeight = 0.19,
            speedMode = SpeedAggregationMode.ARITHMETIC_WEIGHTED,
            roundsTrained = 14,
            correctPredictions = 10
        )

        val encoded = EngineStateCodec.encodeSnapshot(snapshot)
        val decoded = EngineStateCodec.decodeSnapshot(encoded)

        assertEquals(snapshot, decoded)
    }

    @Test
    fun encodeAndDecodeHistoryRoundTrip() {
        val history = listOf(
            RoundHistoryEntry(
                id = 1L,
                timestampMillis = 1700000000000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.POTHOLES,
                hiddenTrack2 = TrackType.DIRT,
                predictedWinner = Vehicle.SUPERCAR,
                actualWinner = Vehicle.MONSTER_TRUCK,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 24.5,
                wasCorrect = false
            ),
            RoundHistoryEntry(
                id = 2L,
                timestampMillis = 1700000500000L,
                primaryVisibleTrack = TrackType.DIRT,
                hiddenTrack = null,
                predictedWinner = null,
                actualWinner = Vehicle.SUV,
                verdict = VerdictType.SKIP,
                confidenceMarginPct = 4.2,
                wasCorrect = false
            )
        )

        val encoded = EngineStateCodec.encodeHistory(history)
        val decoded = EngineStateCodec.decodeHistory(encoded)

        assertEquals(history, decoded)
    }

    @Test
    fun corruptedStringsFallbackSafely() {
        assertEquals(EngineSnapshot(), EngineStateCodec.decodeSnapshot("corrupt|data|here"))
        assertTrue(EngineStateCodec.decodeHistory("bad\nline|only").isEmpty())
    }

    @Test
    fun v2SnapshotAndObservedHistorySegmentsPreserveRoadPercentAnalytics() {
        val snap = EngineSnapshot(
            transitionCounts = mapOf(TrackType.DESERT to mapOf(TrackType.POTHOLES to 75)),
            speedWeight = 0.87,
            oddsWeight = 0.13,
            speedMode = SpeedAggregationMode.HARMONIC_DISTANCE,
            roundsTrained = 8,
            correctPredictions = 6,
            slotTrackCounts = mapOf(
                com.raceiq.pro.engine.TrackSlot.LEFT to mapOf(TrackType.EXPRESSWAY to 39),
                com.raceiq.pro.engine.TrackSlot.MIDDLE to mapOf(TrackType.DIRT to 14),
                com.raceiq.pro.engine.TrackSlot.RIGHT to mapOf(TrackType.DESERT to 47)
            ),
            slotPctSums = mapOf(
                com.raceiq.pro.engine.TrackSlot.LEFT to 39.0,
                com.raceiq.pro.engine.TrackSlot.MIDDLE to 14.0,
                com.raceiq.pro.engine.TrackSlot.RIGHT to 47.0
            ),
            slotPctCounts = mapOf(
                com.raceiq.pro.engine.TrackSlot.LEFT to 1,
                com.raceiq.pro.engine.TrackSlot.MIDDLE to 1,
                com.raceiq.pro.engine.TrackSlot.RIGHT to 1
            ),
            trackPctSums = mapOf(TrackType.EXPRESSWAY to 39.0, TrackType.DIRT to 14.0),
            trackPctCounts = mapOf(TrackType.EXPRESSWAY to 1, TrackType.DIRT to 1),
            nextRaceTransitions = mapOf(TrackType.DESERT to mapOf(TrackType.POTHOLES to 46)),
            lastObservedDominantTrack = TrackType.DESERT
        )

        val decodedSnap = EngineStateCodec.decodeSnapshot(EngineStateCodec.encodeSnapshot(snap))
        assertEquals(snap, decodedSnap)

        val legacyV1 = "v1|0.82|0.18|HARMONIC_DISTANCE|5|4|DESERT=DIRT:40"
        val decodedV1 = EngineStateCodec.decodeSnapshot(legacyV1)
        assertEquals(5, decodedV1.roundsTrained)
        assertEquals(40, decodedV1.transitionCounts[TrackType.DESERT]?.get(TrackType.DIRT))

        val entry = RoundHistoryEntry(
            id = 99L,
            timestampMillis = 1700000999000L,
            primaryVisibleTrack = TrackType.DIRT,
            hiddenTrack = TrackType.EXPRESSWAY,
            hiddenTrack2 = TrackType.DESERT,
            predictedWinner = Vehicle.SUPERCAR,
            actualWinner = Vehicle.SUV,
            verdict = VerdictType.HIGH_CONFIDENCE,
            confidenceMarginPct = 31.2,
            wasCorrect = false,
            observedSegments = listOf(
                com.raceiq.pro.engine.AnalyzedRoadSegment(0, TrackType.EXPRESSWAY, 39.0),
                com.raceiq.pro.engine.AnalyzedRoadSegment(1, TrackType.DIRT, 14.0),
                com.raceiq.pro.engine.AnalyzedRoadSegment(2, TrackType.DESERT, 47.0)
            )
        )
        val decodedHistory = EngineStateCodec.decodeHistory(EngineStateCodec.encodeHistory(listOf(entry)))
        assertEquals(listOf(entry), decodedHistory)
    }

    @Test
    fun psychologyHistoryMetadataRoundTripsAndReadsLegacyFormat() {
        val richEntry = RoundHistoryEntry(
            id = 321L,
            timestampMillis = 1700001234000L,
            primaryVisibleTrack = TrackType.DESERT,
            hiddenTrack = TrackType.POTHOLES,
            hiddenTrack2 = TrackType.BUMPY,
            predictedWinner = Vehicle.ATV,
            actualWinner = Vehicle.ATV,
            verdict = VerdictType.UPSET_ALERT,
            confidenceMarginPct = 18.4,
            wasCorrect = true,
            observedSegments = listOf(
                com.raceiq.pro.engine.AnalyzedRoadSegment(0, TrackType.POTHOLES, 42.0),
                com.raceiq.pro.engine.AnalyzedRoadSegment(1, TrackType.DESERT, 27.0),
                com.raceiq.pro.engine.AnalyzedRoadSegment(2, TrackType.BUMPY, 31.0)
            ),
            crowdFavorite = Vehicle.STOCK_CAR,
            crowdFavoriteSharePct = 78.6,
            mathLeader = Vehicle.ATV,
            actualWinnerOdds = 5.6,
            lateMoverVehicle = Vehicle.ATV,
            hadBaitTrap = true
        )

        val encoded = EngineStateCodec.encodeHistory(listOf(richEntry))
        val decoded = EngineStateCodec.decodeHistory(encoded)
        assertEquals(listOf(richEntry), decoded)

        // পুরনো ৯-কলাম ফরম্যাটও নির্বিঘ্নে লোড হবে
        val legacyLine = "55|1700000000000|DIRT|POTHOLES|ATV|MONSTER_TRUCK|SKIP|5.0|false"
        val legacyDecoded = EngineStateCodec.decodeHistory(legacyLine)
        assertEquals(1, legacyDecoded.size)
        assertEquals(55L, legacyDecoded.first().id)
        assertEquals(null, legacyDecoded.first().crowdFavorite)
        assertEquals(false, legacyDecoded.first().hadBaitTrap)
    }

    @Test
    fun flowMetricsHistoryRoundTripPreservesBettingPhaseData() {
        val flowEntry = RoundHistoryEntry(
            id = 777L,
            timestampMillis = 1700009999000L,
            primaryVisibleTrack = TrackType.HIGHWAY,
            hiddenTrack = TrackType.BUMPY,
            predictedWinner = Vehicle.ORV,
            actualWinner = Vehicle.ORV,
            verdict = VerdictType.UPSET_ALERT,
            confidenceMarginPct = 22.0,
            wasCorrect = true,
            crowdFavorite = Vehicle.SUPERCAR,
            crowdFavoriteSharePct = 71.0,
            mathLeader = Vehicle.ORV,
            totalPoolMillions = 44.5,
            first10sPoolMillions = 20.1,
            second10sPoolMillions = 16.4,
            lateEndPoolMillions = 8.0,
            bettingSpeedMPerSec = 1.78
        )
        val encoded = EngineStateCodec.encodeHistory(listOf(flowEntry))
        val decoded = EngineStateCodec.decodeHistory(encoded)
        assertEquals(listOf(flowEntry), decoded)
    }
}
