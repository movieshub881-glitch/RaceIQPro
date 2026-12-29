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
}
