package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.PoolDynamicsEntry
import com.raceiq.pro.engine.PsychologySignalType
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GamePsychologyAnalyzerTest {

    @Test
    fun detectsAnchoringBaitTrapExtremeHerdingAndSleeperValue() {
        val engine = RaceIQEngine(Random(7))
        // Expressway দেখাচ্ছে -> দর্শক Supercar (1.2x, 81% pool)-এ ঝাঁপিয়ে পড়েছে,
        // অথচ ৮০% অজানা ট্র্যাকে অল-টেরেইন ORV উচ্চ অডস (12.0x) নিয়ে স্লিপার ভ্যালু হয়ে আছে
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 1.2, poolMillions = 81.0),
            RaceEntry(vehicle = Vehicle.ORV, odds = 12.0, poolMillions = 10.0),
            RaceEntry(vehicle = Vehicle.CAR, odds = 6.5, poolMillions = 9.0)
        )
        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 1500
        )

        val report = result.psychologyReport
        assertNotNull(report)
        report!!
        assertEquals(Vehicle.SUPERCAR, report.crowdFavorite)
        assertTrue((report.crowdFavoriteSharePct ?: 0.0) > 75.0)
        assertTrue(report.crowdIrrationalityScore >= 40)
        assertTrue(report.signals.any { it.type == PsychologySignalType.ANCHORING_BAIT_TRAP })
        assertTrue(report.signals.any { it.type == PsychologySignalType.EXTREME_HERD_BUBBLE })
        assertTrue(report.signals.any { it.type == PsychologySignalType.NEGLECTED_ALL_TERRAIN_SLEEPER })
    }

    @Test
    fun detectsLateSmartMoneyInflowAcrossCountdownPoolDynamics() {
        val engine = RaceIQEngine(Random(13))
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.STOCK_CAR, odds = 1.4, poolMillions = 48.0),
            RaceEntry(vehicle = Vehicle.ATV, odds = 3.1, poolMillions = 22.0),
            RaceEntry(vehicle = Vehicle.MOTORCYCLE, odds = 28.0, poolMillions = 2.5)
        )
        // প্রারম্ভিক পুলের তুলনায় শেষ দিকে ATV-তে বড় নতুন প্রবাহ ও অডস সংকোচন
        val dynamics = listOf(
            PoolDynamicsEntry(
                vehicle = Vehicle.STOCK_CAR,
                initialOdds = 1.3,
                currentOdds = 1.4,
                initialPoolMillions = 45.0,
                currentPoolMillions = 48.0,
                oddsCompressionRatio = 1.3 / 1.4,
                inflowSharePct = 14.6
            ),
            PoolDynamicsEntry(
                vehicle = Vehicle.ATV,
                initialOdds = 6.5,
                currentOdds = 3.1,
                initialPoolMillions = 5.0,
                currentPoolMillions = 22.0,
                oddsCompressionRatio = 6.5 / 3.1,
                inflowSharePct = 82.9
            ),
            PoolDynamicsEntry(
                vehicle = Vehicle.MOTORCYCLE,
                initialOdds = 26.0,
                currentOdds = 28.0,
                initialPoolMillions = 2.0,
                currentPoolMillions = 2.5,
                oddsCompressionRatio = 26.0 / 28.0,
                inflowSharePct = 2.5
            )
        )

        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.DESERT,
            knownSlot = TrackSlot.MIDDLE,
            simulations = 1200,
            poolDynamics = dynamics
        )

        val report = result.psychologyReport
        assertNotNull(report)
        report!!
        assertEquals(Vehicle.ATV, report.lateSmartMoneyVehicle)
        assertTrue(report.signals.any {
            it.type == PsychologySignalType.LATE_SMART_MONEY_INFLOW &&
                it.targetVehicle == Vehicle.ATV
        })
    }

    @Test
    fun detectsChalkStreakOverconfidenceWhenRecentHistoryHasConsecutiveFavoriteWins() {
        val engine = RaceIQEngine(Random(21))
        val history = listOf(
            RoundHistoryEntry(
                id = 2L,
                timestampMillis = 2_000L,
                primaryVisibleTrack = TrackType.HIGHWAY,
                hiddenTrack = null,
                predictedWinner = Vehicle.SUPERCAR,
                actualWinner = Vehicle.SUPERCAR,
                verdict = VerdictType.HIGH_CONFIDENCE,
                confidenceMarginPct = 25.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 62.0
            ),
            RoundHistoryEntry(
                id = 1L,
                timestampMillis = 1_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = null,
                predictedWinner = Vehicle.SPORTS_CAR,
                actualWinner = Vehicle.SPORTS_CAR,
                verdict = VerdictType.HIGH_CONFIDENCE,
                confidenceMarginPct = 20.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SPORTS_CAR,
                crowdFavoriteSharePct = 58.0
            )
        )
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 1.6, poolMillions = 36.0),
            RaceEntry(vehicle = Vehicle.ATV, odds = 4.2, poolMillions = 12.0),
            RaceEntry(vehicle = Vehicle.ORV, odds = 3.5, poolMillions = 15.0)
        )
        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 1000,
            history = history
        )

        val report = result.psychologyReport!!
        assertTrue(report.signals.any { it.type == PsychologySignalType.CHALK_STREAK_OVERCONFIDENCE })
    }

    @Test
    fun balancedMarketWithMathAndCrowdAlignedHasNoBaitTrap() {
        val engine = RaceIQEngine(Random(31))
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 2.0, poolMillions = 35.0),
            RaceEntry(vehicle = Vehicle.SPORTS_CAR, odds = 2.8, poolMillions = 25.0),
            RaceEntry(vehicle = Vehicle.CAR, odds = 4.2, poolMillions = 18.0)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 1.0),
            simulations = 800
        )

        val report = result.psychologyReport!!
        assertFalse(report.signals.any { it.type == PsychologySignalType.ANCHORING_BAIT_TRAP })
        assertTrue(report.crowdIrrationalityScore < 30)
    }
}
