package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.JudgeAlignment
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SupremeJudgeArbiterTest {

    @Test
    fun unanimousConsensusWhenAllSpecialistsAgreeOnKnownExpressway() {
        val engine = RaceIQEngine(Random(15))
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 1.4, poolMillions = 62.0),
            RaceEntry(vehicle = Vehicle.SPORTS_CAR, odds = 3.2, poolMillions = 24.0),
            RaceEntry(vehicle = Vehicle.ATV, odds = 14.0, poolMillions = 5.0)
        )
        val result = engine.predict(
            entries = entries,
            visibleSegments = mapOf(TrackType.EXPRESSWAY to 1.0),
            simulations = 1200
        )

        val judge = result.supremeJudge
        assertNotNull(judge)
        judge!!
        assertEquals(JudgeAlignment.UNANIMOUS, judge.alignment)
        assertEquals(Vehicle.SUPERCAR, judge.finalPick)
        assertEquals(VerdictType.HIGH_CONFIDENCE, judge.finalVerdict)
        assertEquals(4, judge.specialistVotes.size)
        assertTrue(judge.consensusScorePct >= 95.0)
        assertTrue(judge.finalConfidencePct >= 65.0)
    }

    @Test
    fun trapVetoOverridesCrowdBaitBubbleWhenHistoryAndPsychAlign() {
        val engine = RaceIQEngine(Random(42))
        val history = mutableListOf<RoundHistoryEntry>()
        repeat(4) { i ->
            engine.trainChametRound(
                knownTrack = TrackType.EXPRESSWAY,
                hiddenTrack1 = TrackType.POTHOLES,
                hiddenTrack2 = TrackType.BUMPY,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV
            )
            history += RoundHistoryEntry(
                id = (i + 1).toLong(),
                timestampMillis = 10_000L + i * 2_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.POTHOLES,
                hiddenTrack2 = TrackType.BUMPY,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 20.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 80.0,
                mathLeader = Vehicle.ORV,
                actualWinnerOdds = 10.5,
                hadBaitTrap = true
            )
        }

        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 1.2, poolMillions = 82.0),
            RaceEntry(vehicle = Vehicle.ORV, odds = 10.5, poolMillions = 10.0),
            RaceEntry(vehicle = Vehicle.CAR, odds = 7.0, poolMillions = 8.0)
        )
        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 1500,
            history = history
        )

        val judge = result.supremeJudge!!
        assertEquals(JudgeAlignment.TRAP_VETO, judge.alignment)
        assertEquals(Vehicle.ORV, judge.finalPick)
        assertEquals(VerdictType.UPSET_ALERT, judge.finalVerdict)
        val totalRelWeight = judge.specialistVotes.sumOf { it.reliabilityWeightPct }
        assertEquals(100.0, totalRelWeight, 0.2)
    }

    @Test
    fun tightUnknownRaceWithoutEdgeTriggersHighVarianceSkip() {
        val engine = RaceIQEngine(Random(7))
        // বিচিত্র অজানা রাস্তায় প্রায় সমান ৩টি গাড়ি (অডস ও পুল নেই: ~38% vs ~37% vs ~25%)
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR),
            RaceEntry(vehicle = Vehicle.ORV),
            RaceEntry(vehicle = Vehicle.STOCK_CAR)
        )
        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.DIRT,
            knownSlot = TrackSlot.MIDDLE,
            simulations = 1500
        )

        val judge = result.supremeJudge!!
        assertEquals(VerdictType.SKIP, judge.finalVerdict)
        assertNull(judge.finalPick)
        assertTrue(judge.observationSummary.contains("Dirt"))
    }

    @Test
    fun holisticFiveSpecialistCourtIntegratesBettingTimelineAndPreviousComparison() {
        val engine = RaceIQEngine(Random(29))
        val history = listOf(
            RoundHistoryEntry(
                id = 5L,
                timestampMillis = 50_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.POTHOLES,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 21.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 76.0,
                mathLeader = Vehicle.ORV,
                hadBaitTrap = true,
                totalPoolMillions = 24.0,
                first10sPoolMillions = 15.0,
                second10sPoolMillions = 6.0,
                lateEndPoolMillions = 3.0,
                bettingSpeedMPerSec = 1.1
            )
        )
        val entries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 1.35, poolMillions = 22.0),
            RaceEntry(vehicle = Vehicle.ORV, odds = 3.4, poolMillions = 14.0),
            RaceEntry(vehicle = Vehicle.ATV, odds = 8.0, poolMillions = 4.0)
        )
        val samples = listOf(
            com.raceiq.pro.engine.BettingPoolSample(0L, poolsMillions = mapOf(Vehicle.SUPERCAR to 2.0, Vehicle.ORV to 0.5, Vehicle.ATV to 0.5)),
            com.raceiq.pro.engine.BettingPoolSample(10_000L, poolsMillions = mapOf(Vehicle.SUPERCAR to 18.0, Vehicle.ORV to 2.0, Vehicle.ATV to 1.5)),
            com.raceiq.pro.engine.BettingPoolSample(22_000L, poolsMillions = mapOf(Vehicle.SUPERCAR to 22.0, Vehicle.ORV to 14.0, Vehicle.ATV to 4.0))
        )

        val result = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 1200,
            history = history,
            bettingSamples = samples
        )

        val timeline = result.bettingTimeline
        val judge = result.supremeJudge!!
        assertNotNull(timeline)
        assertTrue(timeline!!.hasMultiSecondSamples)
        assertEquals(5, judge.specialistVotes.size)
        assertEquals(100.0, judge.specialistVotes.sumOf { it.reliabilityWeightPct }, 0.25)
        assertTrue(judge.observationSummary.contains("বেটিং প্রবাহ"))
        assertTrue(judge.observationSummary.contains("আগের রাউন্ড"))
        assertTrue(judge.deepReasoningSummary.contains("বেটিং স্পিড ও ডায়মন্ড"))
    }
}
