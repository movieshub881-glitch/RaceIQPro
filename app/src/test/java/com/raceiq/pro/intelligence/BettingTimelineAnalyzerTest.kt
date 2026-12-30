package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.BettingPoolSample
import com.raceiq.pro.engine.PoolDynamicsEntry
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BettingTimelineAnalyzerTest {

    @Test
    fun splitsFirst10sSecond10sAndLateEndPoolsWithVelocityAndSmartMoneyDetection() {
        val entries = listOf(
            RaceEntry(Vehicle.SUPERCAR, odds = 1.4, poolMillions = 18.0),
            RaceEntry(Vehicle.ORV, odds = 3.2, poolMillions = 16.0),
            RaceEntry(Vehicle.ATV, odds = 6.5, poolMillions = 3.0)
        )
        // t0 = 0s..26s বেটিং কার্ভ (Supercar ১ম ১০সে.-এ বাবল, ORV ২য় ১০সে. ও শেষে স্পাইক)
        val samples = listOf(
            BettingPoolSample(
                timestampMillis = 0L,
                countdownSec = 26,
                poolsMillions = mapOf(Vehicle.SUPERCAR to 1.0, Vehicle.ORV to 0.5, Vehicle.ATV to 0.5),
                totalBettors = 320
            ),
            BettingPoolSample(
                timestampMillis = 10_000L,
                countdownSec = 16,
                poolsMillions = mapOf(Vehicle.SUPERCAR to 14.0, Vehicle.ORV to 2.0, Vehicle.ATV to 1.0),
                totalBettors = 980
            ),
            BettingPoolSample(
                timestampMillis = 20_000L,
                countdownSec = 6,
                poolsMillions = mapOf(Vehicle.SUPERCAR to 17.0, Vehicle.ORV to 11.0, Vehicle.ATV to 2.0),
                totalBettors = 1520
            ),
            BettingPoolSample(
                timestampMillis = 26_000L,
                countdownSec = 0,
                poolsMillions = mapOf(Vehicle.SUPERCAR to 18.0, Vehicle.ORV to 16.0, Vehicle.ATV to 3.0),
                totalBettors = 1840
            )
        )
        val dynamics = listOf(
            PoolDynamicsEntry(Vehicle.SUPERCAR, initialOdds = 1.2, currentOdds = 1.4, initialPoolMillions = 14.0, currentPoolMillions = 18.0, oddsCompressionRatio = 0.85),
            PoolDynamicsEntry(Vehicle.ORV, initialOdds = 7.5, currentOdds = 3.2, initialPoolMillions = 2.0, currentPoolMillions = 16.0, oddsCompressionRatio = 2.34),
            PoolDynamicsEntry(Vehicle.ATV, initialOdds = 7.0, currentOdds = 6.5, initialPoolMillions = 1.0, currentPoolMillions = 3.0, oddsCompressionRatio = 1.07)
        )

        val report = BettingTimelineAnalyzer.analyze(
            entries = entries,
            samples = samples,
            poolDynamics = dynamics,
            history = emptyList(),
            knownTrack = TrackType.EXPRESSWAY
        )

        assertNotNull(report)
        report!!
        assertTrue(report.hasMultiSecondSamples)
        assertEquals(26.0, report.elapsedSeconds, 1e-6)
        assertEquals(0, report.countdownSecondsRemaining)
        assertEquals(1840, report.reportedBettors)
        assertEquals(17.0, report.first10sTotalM, 1e-4)
        assertEquals(13.0, report.second10sTotalM, 1e-4)
        assertEquals(7.0, report.lateEndTotalM, 1e-4)
        assertEquals(37.0, report.endTotalPoolM, 1e-4)
        assertEquals(1.70, report.first10sSpeedMPerSec, 1e-4)
        assertEquals(1.30, report.second10sSpeedMPerSec, 1e-4)
        assertEquals(37.0 / 26.0, report.overallSpeedMPerSec, 1e-4)
        assertEquals(Vehicle.SUPERCAR, report.dominantFlowVehicle)
        assertEquals(Vehicle.SUPERCAR, report.earlyTrapVehicle)
        assertEquals(Vehicle.ORV, report.smartMoneyFlowVehicle)
        assertTrue(report.howTotalFormedSummary.contains("প্রথম ১০সে."))
        assertTrue(report.howTotalFormedSummary.contains("পরের ১০সে."))
        assertTrue(report.howTotalFormedSummary.contains("মোট 37.00M"))
    }

    @Test
    fun comparesCurrentBetPoolAndVelocityAgainstPreviousRounds() {
        val history = listOf(
            RoundHistoryEntry(
                id = 2L,
                timestampMillis = 20_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.POTHOLES,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 19.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 74.0,
                mathLeader = Vehicle.ORV,
                hadBaitTrap = true,
                totalPoolMillions = 20.0,
                first10sPoolMillions = 12.0,
                second10sPoolMillions = 6.0,
                lateEndPoolMillions = 2.0,
                bettingSpeedMPerSec = 1.0
            ),
            RoundHistoryEntry(
                id = 1L,
                timestampMillis = 10_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.DESERT,
                predictedWinner = Vehicle.ATV,
                actualWinner = Vehicle.ATV,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 16.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 70.0,
                mathLeader = Vehicle.ATV,
                hadBaitTrap = true,
                totalPoolMillions = 30.0,
                bettingSpeedMPerSec = 1.2
            )
        )

        val entries = listOf(
            RaceEntry(Vehicle.SUPERCAR, odds = 1.3, poolMillions = 24.0),
            RaceEntry(Vehicle.ORV, odds = 4.2, poolMillions = 12.0),
            RaceEntry(Vehicle.ATV, odds = 8.0, poolMillions = 4.0)
        )
        val samples = listOf(
            BettingPoolSample(0L, poolsMillions = mapOf(Vehicle.SUPERCAR to 4.0, Vehicle.ORV to 1.0, Vehicle.ATV to 0.5)),
            BettingPoolSample(10_000L, poolsMillions = mapOf(Vehicle.SUPERCAR to 18.0, Vehicle.ORV to 4.0, Vehicle.ATV to 2.0)),
            BettingPoolSample(20_000L, poolsMillions = mapOf(Vehicle.SUPERCAR to 24.0, Vehicle.ORV to 12.0, Vehicle.ATV to 4.0))
        )

        val report = BettingTimelineAnalyzer.analyze(
            entries = entries,
            samples = samples,
            history = history,
            knownTrack = TrackType.EXPRESSWAY
        )!!

        val comp = report.previousComparison
        assertNotNull(comp)
        comp!!
        assertEquals(2, comp.previousRoundCount)
        assertEquals(20.0, comp.lastRoundTotalPoolM!!, 1e-6)
        assertEquals(100.0, comp.poolVsLastRoundPctDelta!!, 1e-4)
        assertEquals(100.0, comp.speedVsLastRoundPctDelta!!, 1e-4)
        assertEquals(false, comp.lastRoundCrowdFavWon)
        assertEquals(0.0, comp.sameTrackCrowdFavWinRatePct!!, 1e-4)
        assertTrue(comp.comparisonSummary.contains("আগের রাউন্ড"))
        assertTrue(comp.comparisonSummary.contains("এবার +100%"))
    }
}
