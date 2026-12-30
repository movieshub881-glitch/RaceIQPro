package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TechniqueStatus
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StrategyPatternMinerTest {

    @Test
    fun promotesAntiBaitAndMathRulesToActiveAndShiftsLiveProbability() {
        val trainedSeed = Random(77)
        val engineWithHistory = RaceIQEngine(trainedSeed)
        val history = mutableListOf<RoundHistoryEntry>()

        // ৪টি রাউন্ডে দেখা গেছে Expressway দেখালেও অজানা স্লটে Potholes/Bumpy এসে ORV জিতেছে
        repeat(4) { idx ->
            engineWithHistory.trainChametRound(
                knownTrack = TrackType.EXPRESSWAY,
                hiddenTrack1 = TrackType.POTHOLES,
                hiddenTrack2 = TrackType.BUMPY,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV
            )
            history += RoundHistoryEntry(
                id = (idx + 1).toLong(),
                timestampMillis = 10_000L + idx * 1_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.POTHOLES,
                hiddenTrack2 = TrackType.BUMPY,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 22.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 76.0,
                mathLeader = Vehicle.ORV,
                actualWinnerOdds = 8.5,
                hadBaitTrap = true
            )
        }

        val discovered = engineWithHistory.mineDiscoveredTechniques(history)
        val antiBait = discovered.firstOrNull { it.id == "RULE_ANTI_BAIT_FADE" }
        val mathRule = discovered.firstOrNull { it.id == "RULE_PURE_MATH_OVER_CROWD" }
        val roughPattern = discovered.firstOrNull { it.id == "DYN_ROUGH_AFTER_EXPRESSWAY" }

        assertNotNull(antiBait)
        assertNotNull(mathRule)
        assertNotNull(roughPattern)
        assertEquals(TechniqueStatus.ACTIVE, antiBait!!.status)
        assertEquals(TechniqueStatus.ACTIVE, mathRule!!.status)
        assertEquals(TechniqueStatus.ACTIVE, roughPattern!!.status)
        assertTrue(antiBait.empiricalLiftPct > 0.0)

        // ক্লোজড-লুপ ফিডব্যাক: একই স্ন্যাপশটে history ছাড়া বনাম ACTIVE টেকনিক সহ প্রেডিকশন
        val baselineEngine = RaceIQEngine(Random(99), engineWithHistory.snapshot())
        val learnedEngine = RaceIQEngine(Random(99), engineWithHistory.snapshot())

        val raceEntries = listOf(
            RaceEntry(vehicle = Vehicle.SUPERCAR, odds = 1.25, poolMillions = 78.0),
            RaceEntry(vehicle = Vehicle.ORV, odds = 8.5, poolMillions = 10.0),
            RaceEntry(vehicle = Vehicle.CAR, odds = 5.5, poolMillions = 12.0)
        )

        val baselineRes = baselineEngine.predictChamet3Slot(
            entries = raceEntries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 1500,
            history = emptyList()
        )
        val learnedRes = learnedEngine.predictChamet3Slot(
            entries = raceEntries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 1500,
            history = history
        )

        val baseOrvProb = baselineRes.rankedCars.first { it.vehicle == Vehicle.ORV }.winProbabilityPct
        val learnedOrvProb = learnedRes.rankedCars.first { it.vehicle == Vehicle.ORV }.winProbabilityPct
        val baseSuperProb = baselineRes.rankedCars.first { it.vehicle == Vehicle.SUPERCAR }.winProbabilityPct
        val learnedSuperProb = learnedRes.rankedCars.first { it.vehicle == Vehicle.SUPERCAR }.winProbabilityPct

        assertTrue(
            "Expected ACTIVE techniques to boost ORV ($learnedOrvProb vs $baseOrvProb)",
            learnedOrvProb > baseOrvProb + 1.0
        )
        assertTrue(
            "Expected ACTIVE anti-bait rule to penalize trapped crowd favorite ($learnedSuperProb vs $baseSuperProb)",
            learnedSuperProb < baseSuperProb - 1.0
        )
        assertTrue(learnedRes.activeTechniques.any {
            it.id == "RULE_ANTI_BAIT_FADE" && it.appliesToCurrentRace && it.status == TechniqueStatus.ACTIVE
        })
    }

    @Test
    fun discoversUnderdogLobbyEdgeWhenNonFavoriteRepeatedlyWins() {
        val engine = RaceIQEngine(Random(5))
        val history = (1..3).map { i ->
            RoundHistoryEntry(
                id = i.toLong(),
                timestampMillis = i * 5_000L,
                primaryVisibleTrack = TrackType.DIRT,
                hiddenTrack = null,
                predictedWinner = Vehicle.MONSTER_TRUCK,
                actualWinner = Vehicle.MONSTER_TRUCK,
                verdict = VerdictType.UPSET_ALERT,
                confidenceMarginPct = 15.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                crowdFavoriteSharePct = 68.0,
                actualWinnerOdds = 7.4
            )
        }

        val techniques = engine.mineDiscoveredTechniques(history)
        val underdogRule = techniques.firstOrNull { it.id == "DYN_LOBBY_EDGE_MONSTER_TRUCK" }

        assertNotNull(underdogRule)
        assertEquals(TechniqueStatus.ACTIVE, underdogRule!!.status)
        assertEquals(3, underdogRule.evidenceHits)
        assertEquals(3, underdogRule.evidenceTrials)
    }

    @Test
    fun discoversLongestSlotGeometryFromOngoingRaceObservations() {
        val engine = RaceIQEngine(Random(12))
        repeat(3) {
            engine.observeOngoingRoadLayout(
                knownTrack = TrackType.EXPRESSWAY,
                knownSlot = TrackSlot.LEFT,
                observedSegments = listOf(
                    AnalyzedRoadSegment(0, TrackType.EXPRESSWAY, 30.0),
                    AnalyzedRoadSegment(1, TrackType.DIRT, 24.0),
                    AnalyzedRoadSegment(2, TrackType.POTHOLES, 46.0)
                )
            )
        }

        val techniques = engine.mineDiscoveredTechniques(emptyList())
        val slotRule = techniques.firstOrNull { it.id == "DYN_LONGEST_SLOT_RIGHT" }

        assertNotNull(slotRule)
        assertEquals(TechniqueStatus.ACTIVE, slotRule!!.status)
        assertTrue(slotRule.appliesToCurrentRace)
    }

    @Test
    fun promotesPostChalkStreakReversionAfterRepeatedUpsets() {
        val engine = RaceIQEngine(Random(19))
        // [FavWin, FavWin, Upset, FavWin, FavWin, Upset] -> স্ট্রিক-ব্রেক ২/২ (১০০%)
        val patternWinners = listOf(
            Vehicle.SUPERCAR to Vehicle.SUPERCAR,
            Vehicle.SUPERCAR to Vehicle.SUPERCAR,
            Vehicle.SUPERCAR to Vehicle.ATV,
            Vehicle.STOCK_CAR to Vehicle.STOCK_CAR,
            Vehicle.STOCK_CAR to Vehicle.STOCK_CAR,
            Vehicle.STOCK_CAR to Vehicle.MONSTER_TRUCK
        )
        val history = patternWinners.mapIndexed { idx, (fav, win) ->
            RoundHistoryEntry(
                id = (idx + 1).toLong(),
                timestampMillis = 1_000L + idx * 2_000L,
                primaryVisibleTrack = TrackType.HIGHWAY,
                hiddenTrack = null,
                predictedWinner = win,
                actualWinner = win,
                verdict = VerdictType.HIGH_CONFIDENCE,
                confidenceMarginPct = 18.0,
                wasCorrect = true,
                crowdFavorite = fav,
                crowdFavoriteSharePct = 60.0
            )
        }

        val techniques = engine.mineDiscoveredTechniques(history)
        val streakRule = techniques.firstOrNull { it.id == "RULE_POST_CHALK_REVERSION" }

        assertNotNull(streakRule)
        assertEquals(2, streakRule!!.evidenceHits)
        assertEquals(2, streakRule.evidenceTrials)
        assertEquals(TechniqueStatus.ACTIVE, streakRule.status)
    }
}
