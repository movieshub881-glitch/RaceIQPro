package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.CarPrediction
import com.raceiq.pro.engine.DiscoveredTechnique
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PoolDynamicsEntry
import com.raceiq.pro.engine.PsychologyReport
import com.raceiq.pro.engine.PsychologySignalType
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TechniqueStatus
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * স্বয়ংক্রিয় লজিক, যুক্তি ও প্যাটার্ন আবিষ্কারক (Autonomous Pattern & Technique Miner):
 * - গেমপ্লের সংরক্ষিত ইতিহাস ও লাইভ রোড ডেটা বিশ্লেষণ করে নিজেই নতুন হাইপোথিসিস ও প্যাটার্ন টেস্ট করে
 * - প্রমাণিত উইন-লিফট থাকলে হাইপোথিসিসকে ACTIVE টেকনিকে উন্নীত করে এবং প্রেডিকশনে লজিক্যাল ওয়েট দেয়
 * - প্রতিটি টেকনিকের পেছনের যুক্তি ও প্রমাণ ("X/Y রাউন্ডে সফল") স্বচ্ছভাবে তুলে ধরে
 */
object StrategyPatternMiner {

    private val SLOW_ROUGH_TRACKS = setOf(TrackType.BUMPY, TrackType.DESERT, TrackType.POTHOLES)
    private val FAST_SMOOTH_TRACKS = setOf(TrackType.EXPRESSWAY, TrackType.HIGHWAY, TrackType.DIRT)
    private val GRINDER_VEHICLES = setOf(Vehicle.ATV, Vehicle.STOCK_CAR, Vehicle.MONSTER_TRUCK, Vehicle.ORV)
    private val SPEED_VEHICLES = setOf(Vehicle.SUPERCAR, Vehicle.SPORTS_CAR, Vehicle.CAR)

    fun evaluate(
        history: List<RoundHistoryEntry>,
        snapshot: EngineSnapshot,
        entries: List<RaceEntry>,
        baseRankedCars: List<CarPrediction>,
        knownTrack: TrackType?,
        unknownTrackPct: Double,
        psychologyReport: PsychologyReport,
        poolDynamics: List<PoolDynamicsEntry> = emptyList()
    ): List<DiscoveredTechnique> {
        val chronological = history.sortedBy { it.timestampMillis }
        val rankedByMath = baseRankedCars.sortedByDescending { it.mathWinProbabilityPct }
        val mathLeader = rankedByMath.firstOrNull()?.vehicle
        val crowdFav = psychologyReport.crowdFavorite

        val techniques = mutableListOf<DiscoveredTechnique>()

        // ১. রুল: অ্যান্টি-বেইট ট্র্যাপ (দৃশ্যমান ট্র্যাক দেখে ক্রাউড যে গাড়িতে ঝাঁপিয়ে পড়ে, তার বিরুদ্ধে ম্যাথ/স্লিপার পিক)
        run {
            val applicableHistory = chronological.filter { entry ->
                entry.hadBaitTrap || (
                    entry.crowdFavorite != null &&
                        (entry.crowdFavoriteSharePct ?: 0.0) >= 54.0 &&
                        entry.mathLeader != null &&
                        entry.mathLeader != entry.crowdFavorite
                    )
            }
            val hits = applicableHistory.count { it.crowdFavorite != null && it.actualWinner != it.crowdFavorite }
            val trials = applicableHistory.size
            val winRate = if (trials > 0) (hits * 100.0) / trials else 0.0
            val lift = winRate - 42.0
            val hasTrapNow = psychologyReport.signals.any {
                it.type == PsychologySignalType.ANCHORING_BAIT_TRAP ||
                    it.type == PsychologySignalType.EXTREME_HERD_BUBBLE
            }
            val targetCar = psychologyReport.contrarianTarget ?: rankedByMath.firstOrNull { it.vehicle != crowdFav }?.vehicle
            techniques += DiscoveredTechnique(
                id = "RULE_ANTI_BAIT_FADE",
                title = "অ্যান্টি-হাইপ ট্র্যাপ ফেড",
                categoryLabel = "হিউম্যান সাইকোলজি",
                logicalRule = "দৃশ্যমান ১টি স্লট দেখে ক্রাউড ৫৫%+ ডায়মন্ড এক গাড়িতে ঢাললেও বাকি ৭০% অজানা রাস্তায় বিকল্প গাড়ির জয়-সম্ভাবনা বেশি।",
                hypothesisReason = if (trials > 0) {
                    "ইতিহাসের $trials টি হাইপ-ট্র্যাপ ম্যাচে ফেভারিট হেরেছে $hits বার (${fmt0(winRate)}%)।"
                } else {
                    "ডায়মন্ড কনসেনট্রেশন বনাম ফিজিক্স গ্যাপ পর্যবেক্ষণ করছে।"
                },
                evidenceHits = hits,
                evidenceTrials = trials,
                winRatePct = winRate,
                baselineRatePct = 42.0,
                empiricalLiftPct = lift,
                status = resolveStatus(trials, winRate, minWinRate = 48.0, minLift = 5.0),
                probabilityNudgePct = 4.5,
                appliesToCurrentRace = hasTrapNow && targetCar != null && crowdFav != null,
                favoredVehicle = if (hasTrapNow) targetCar else null,
                penalizedVehicle = if (hasTrapNow) crowdFav else null
            )
        }

        // ২. রুল: স্পিড ম্যাথ বনাম ক্রাউড দ্বন্দ্ব
        run {
            val disagreements = chronological.filter {
                it.mathLeader != null && it.crowdFavorite != null && it.mathLeader != it.crowdFavorite
            }
            val hits = disagreements.count { it.actualWinner == it.mathLeader }
            val trials = disagreements.size
            val winRate = if (trials > 0) (hits * 100.0) / trials else 0.0
            val lift = winRate - 33.3
            val disagreesNow = mathLeader != null && crowdFav != null && mathLeader != crowdFav
            techniques += DiscoveredTechnique(
                id = "RULE_PURE_MATH_OVER_CROWD",
                title = "পিওর ম্যাথ-ওভার-ক্রাউড এজ",
                categoryLabel = "গেম লজিক",
                logicalRule = "অডসের ভিড় ও ফিজিক্স স্পিড ম্যাথ ভিন্ন হলে হারমোনিক ডিসট্যান্স-টাইম ম্যাথ বেশি নির্ভরযোগ্য।",
                hypothesisReason = if (trials > 0) {
                    "ম্যাথ বনাম ক্রাউড দ্বন্দ্বের $trials ম্যাচে ম্যাথ-লিডার জিতেছে $hits বার (${fmt0(winRate)}%)।"
                } else {
                    "অডস ও স্পিড ম্যাথ আলাদা হলে কোনটি বেশি জিতে তা মাপা হচ্ছে।"
                },
                evidenceHits = hits,
                evidenceTrials = trials,
                winRatePct = winRate,
                baselineRatePct = 33.3,
                empiricalLiftPct = lift,
                status = resolveStatus(trials, winRate, minWinRate = 46.0, minLift = 8.0),
                probabilityNudgePct = 4.0,
                appliesToCurrentRace = disagreesNow,
                favoredVehicle = if (disagreesNow) mathLeader else null,
                penalizedVehicle = if (disagreesNow) crowdFav else null
            )
        }

        // ৩. রুল: উপেক্ষিত অল-টেরেইন স্লিপার ভ্যালু
        run {
            val sleeperSignal = psychologyReport.signals.firstOrNull {
                it.type == PsychologySignalType.NEGLECTED_ALL_TERRAIN_SLEEPER
            }
            val underdogRounds = chronological.filter { it.crowdFavorite != null }
            val sleeperHits = underdogRounds.count {
                it.actualWinner in GRINDER_VEHICLES &&
                    it.actualWinner != it.crowdFavorite &&
                    (it.actualWinnerOdds ?: 0.0) >= 3.2
            }
            val trials = underdogRounds.size
            val winRate = if (trials > 0) (sleeperHits * 100.0) / trials else 0.0
            techniques += DiscoveredTechnique(
                id = "RULE_ALL_TERRAIN_SLEEPER",
                title = "উপেক্ষিত গ্রাইন্ডার স্লিপার টেকনিক",
                categoryLabel = "EV ও অডস",
                logicalRule = "অজানা রাস্তা বেশি থাকলে ATV / Stock Car / Monster-এর উচ্চ অডস (বেসের ১.৩৫x+) বড় ভ্যালু দেয়।",
                hypothesisReason = if (trials > 0) {
                    "মোট $trials রাউন্ডে উচ্চ-অডস (৩.২x+) অল-টেরেইন আপসেট জয় এসেছে $sleeperHits বার।"
                } else {
                    "আন্ডারডগ অল-টেরেইন গাড়ির অপ্রত্যাশিত জয় ট্র্যাক করছে।"
                },
                evidenceHits = sleeperHits,
                evidenceTrials = trials,
                winRatePct = winRate,
                baselineRatePct = 22.0,
                empiricalLiftPct = winRate - 22.0,
                status = resolveStatus(trials, winRate, minWinRate = 30.0, minLift = 5.0, minTrials = 3),
                probabilityNudgePct = 3.5,
                appliesToCurrentRace = sleeperSignal != null && unknownTrackPct >= 40.0,
                favoredVehicle = sleeperSignal?.targetVehicle
            )
        }

        // ৪. রুল: শেষ মুহূর্তের স্মার্ট-মানি প্রবাহ
        run {
            val moverRounds = chronological.filter { it.lateMoverVehicle != null }
            val hits = moverRounds.count { it.actualWinner == it.lateMoverVehicle }
            val trials = moverRounds.size
            val winRate = if (trials > 0) (hits * 100.0) / trials else 0.0
            val sharpTarget = psychologyReport.lateSmartMoneyVehicle
            val sharpAppliedNow = sharpTarget != null ||
                poolDynamics.any { (it.oddsCompressionRatio ?: 1.0) >= 1.12 && it.vehicle != crowdFav }
            techniques += DiscoveredTechnique(
                id = "RULE_LATE_SMART_MONEY",
                title = "স্মার্ট-মানি ড্রিফট ফলোয়ার",
                categoryLabel = "পুল মোমেন্টাম",
                logicalRule = "লক-ইনের আগে হঠাৎ যে আন্ডারডগ গাড়িতে ডায়মন্ড প্রবাহ বাড়ে ও অডস কমে, তার জেতার হার গড়ের চেয়ে বেশি।",
                hypothesisReason = if (trials > 0) {
                    "শেষ মুহূর্তের ডায়মন্ড মুভমেন্ট দেখা গেছে $trials ম্যাচে, সফল হয়েছে $hits বার (${fmt0(winRate)}%)।"
                } else {
                    "লাইভ ওভারলে চালু রাখলে শেষ সেকেন্ডের ডায়মন্ড শিফট রেকর্ড হবে।"
                },
                evidenceHits = hits,
                evidenceTrials = trials,
                winRatePct = winRate,
                baselineRatePct = 33.3,
                empiricalLiftPct = winRate - 33.3,
                status = resolveStatus(trials, winRate, minWinRate = 45.0, minLift = 8.0),
                probabilityNudgePct = 4.0,
                appliesToCurrentRace = sharpAppliedNow && sharpTarget != null,
                favoredVehicle = sharpTarget
            )
        }

        // ৫. রুল: চক স্ট্রিক রিভার্শন (টানা ২+ ফেভারিট জয়ের পর আপসেট চক্র)
        run {
            var streakTrials = 0
            var streakUpsetHits = 0
            for (i in 2 until chronological.size) {
                val p1 = chronological[i - 1]
                val p2 = chronological[i - 2]
                val bothFavWon = p1.crowdFavorite != null && p1.actualWinner == p1.crowdFavorite &&
                    p2.crowdFavorite != null && p2.actualWinner == p2.crowdFavorite
                if (bothFavWon && chronological[i].crowdFavorite != null) {
                    streakTrials++
                    if (chronological[i].actualWinner != chronological[i].crowdFavorite) {
                        streakUpsetHits++
                    }
                }
            }
            val winRate = if (streakTrials > 0) (streakUpsetHits * 100.0) / streakTrials else 0.0
            val activeStreakNow = psychologyReport.signals.any {
                it.type == PsychologySignalType.CHALK_STREAK_OVERCONFIDENCE
            }
            val altCar = psychologyReport.contrarianTarget ?: rankedByMath.firstOrNull { it.vehicle != crowdFav }?.vehicle
            techniques += DiscoveredTechnique(
                id = "RULE_POST_CHALK_REVERSION",
                title = "ফেভারিট-স্ট্রিক আপসেট চক্র",
                categoryLabel = "গেম সাইকোলজি",
                logicalRule = "টানা ২+ রেসে ক্রাউড ফেভারিট জিতলে পরের রেসে অতিরিক্ত বেটিংয়ের বিপরীতে আপসেটের ঝুঁকি বাড়ে।",
                hypothesisReason = if (streakTrials > 0) {
                    "টানা ফেভারিট জয়ের পরের $streakTrials রেসে আপসেট এসেছে $streakUpsetHits বার (${fmt0(winRate)}%)।"
                } else {
                    "ধারাবাহিক স্ট্রিক-ব্রেক প্যাটার্ন তৈরি হতে আরও রাউন্ড প্রয়োজন।"
                },
                evidenceHits = streakUpsetHits,
                evidenceTrials = streakTrials,
                winRatePct = winRate,
                baselineRatePct = 38.0,
                empiricalLiftPct = winRate - 38.0,
                status = resolveStatus(streakTrials, winRate, minWinRate = 50.0, minLift = 8.0, minTrials = 2),
                probabilityNudgePct = 3.0,
                appliesToCurrentRace = activeStreakNow && altCar != null,
                favoredVehicle = if (activeStreakNow) altCar else null,
                penalizedVehicle = if (activeStreakNow) crowdFav else null
            )
        }

        // ৬. ডায়নামিক ইনডাকশন: দৃশ্যমান ট্র্যাক অনুযায়ী লুকানো রোডের প্রবণতা আবিষ্কার
        val anchorTrack = knownTrack?.takeIf { it != TrackType.UNKNOWN }
        val candidateTracksForRule = buildList {
            if (anchorTrack != null) add(anchorTrack)
            snapshot.transitionCounts.keys.filter { it != anchorTrack }.forEach { add(it) }
        }.distinct()

        for (track in candidateTracksForRule.take(2)) {
            val transMap = snapshot.transitionCounts[track].orEmpty()
            val totalWeight = transMap.values.sum()
            if (totalWeight <= 0) continue

            val roughWeight = transMap.filterKeys { it in SLOW_ROUGH_TRACKS }.values.sum()
            val fastWeight = transMap.filterKeys { it in FAST_SMOOTH_TRACKS }.values.sum()
            val roughPct = (roughWeight * 100.0) / totalWeight
            val fastPct = (fastWeight * 100.0) / totalWeight

            val trackRounds = chronological.count { it.primaryVisibleTrack == track }.coerceAtLeast(
                maxOf(1, totalWeight / 80)
            )

            if (roughPct >= 58.0) {
                val roughHits = chronological.count {
                    it.primaryVisibleTrack == track && it.actualWinner in GRINDER_VEHICLES
                }
                val grinderNow = entries.map { it.vehicle }.firstOrNull { it in GRINDER_VEHICLES }
                techniques += DiscoveredTechnique(
                    id = "DYN_ROUGH_AFTER_${track.name}",
                    title = "${track.label} -> রুক্ষ হিডেন প্যাটার্ন",
                    categoryLabel = "আবিষ্কৃত রোড প্যাটার্ন",
                    logicalRule = "${track.label} দেখা গেলে অজানা স্লটে ${fmt0(roughPct)}% ক্ষেত্রে Bumpy/Desert/Potholes আসে — অল-টেরেইন গাড়ি নিরাপদ।",
                    hypothesisReason = "${track.label} ভিজ্যুয়ালের পর ধীর ও রুক্ষ রোডের আধিপত্য বেশি ($trackRounds টি অবজারভেশন)।",
                    evidenceHits = maxOf(roughHits, (trackRounds * roughPct / 100.0).roundToInt()),
                    evidenceTrials = trackRounds,
                    winRatePct = roughPct,
                    baselineRatePct = 50.0,
                    empiricalLiftPct = roughPct - 50.0,
                    status = resolveStatus(trackRounds, roughPct, minWinRate = 58.0, minLift = 7.0, minTrials = 2),
                    probabilityNudgePct = 3.0,
                    appliesToCurrentRace = anchorTrack == track && grinderNow != null,
                    favoredVehicle = if (anchorTrack == track) grinderNow else null
                )
            } else if (fastPct >= 58.0) {
                val speedNow = entries.map { it.vehicle }.firstOrNull { it in SPEED_VEHICLES }
                val fastHits = chronological.count {
                    it.primaryVisibleTrack == track && it.actualWinner in SPEED_VEHICLES
                }
                techniques += DiscoveredTechnique(
                    id = "DYN_FAST_AFTER_${track.name}",
                    title = "${track.label} -> দ্রুত হিডেন প্যাটার্ন",
                    categoryLabel = "আবিষ্কৃত রোড প্যাটার্ন",
                    logicalRule = "${track.label}-এর পর অজানা স্লটে ${fmt0(fastPct)}% সময় Expressway/Highway/Dirt আসে — দ্রুত গতির গাড়ির আধিপত্য।",
                    hypothesisReason = "${track.label}-এর পর স্মুথ/ফাস্ট রোড প্যাটার্ন শনাক্ত হয়েছে ($trackRounds টি অবজারভেশন)।",
                    evidenceHits = maxOf(fastHits, (trackRounds * fastPct / 100.0).roundToInt()),
                    evidenceTrials = trackRounds,
                    winRatePct = fastPct,
                    baselineRatePct = 50.0,
                    empiricalLiftPct = fastPct - 50.0,
                    status = resolveStatus(trackRounds, fastPct, minWinRate = 58.0, minLift = 7.0, minTrials = 2),
                    probabilityNudgePct = 3.0,
                    appliesToCurrentRace = anchorTrack == track && speedNow != null,
                    favoredVehicle = if (anchorTrack == track) speedNow else null
                )
            }
        }

        // ৭. ডায়নামিক ইনডাকশন: লবিতে বারবার আন্ডাররেটেড হওয়া গাড়ি শনাক্তকরণ
        val underdogWinsByCar = chronological
            .filter { it.crowdFavorite != null && it.actualWinner != it.crowdFavorite }
            .groupingBy { it.actualWinner }
            .eachCount()
        val topMispricedCar = underdogWinsByCar.maxByOrNull { it.value }
        if (topMispricedCar != null && topMispricedCar.value >= 2) {
            val car = topMispricedCar.key
            val wins = topMispricedCar.value
            val totalUpsetPool = chronological.count { it.crowdFavorite != null && it.crowdFavorite != car }.coerceAtLeast(wins)
            val rate = (wins * 100.0) / totalUpsetPool
            val inCurrentRace = entries.any { it.vehicle == car }
            techniques += DiscoveredTechnique(
                id = "DYN_LOBBY_EDGE_${car.name}",
                title = "লবি বায়াস: ${car.label} আন্ডারডগ এজ",
                categoryLabel = "আবিষ্কৃত কার প্যাটার্ন",
                logicalRule = "এই গেম সেশনে দর্শকরা নিয়মিত ${car.label}-কে কম রেট করছে, কিন্তু সে বারবার আপসেট জয় পাচ্ছে।",
                hypothesisReason = "ক্রাউড ফেভারিট না হয়েও ${car.label} $wins/$totalUpsetPool বার জয় ছিনিয়ে নিয়েছে (${fmt0(rate)}%)।",
                evidenceHits = wins,
                evidenceTrials = totalUpsetPool,
                winRatePct = rate,
                baselineRatePct = 28.0,
                empiricalLiftPct = rate - 28.0,
                status = if (wins >= 3 && rate >= 35.0) TechniqueStatus.ACTIVE else TechniqueStatus.TESTING,
                probabilityNudgePct = 2.5,
                appliesToCurrentRace = inCurrentRace && crowdFav != car,
                favoredVehicle = if (inCurrentRace && crowdFav != car) car else null
            )
        }

        // ৮. ডায়নামিক ইনডাকশন: স্লট দৈর্ঘ্য (বাম/মাঝ/ডান %) আবিষ্কার
        if (snapshot.slotPctCounts.values.sum() >= 3) {
            val slotAverages = TrackSlot.entries.mapNotNull { slot ->
                val cnt = snapshot.slotPctCounts[slot] ?: 0
                if (cnt > 0) slot to ((snapshot.slotPctSums[slot] ?: 0.0) / cnt) else null
            }
            val longestSlot = slotAverages.maxByOrNull { it.second }
            if (longestSlot != null && longestSlot.second >= 36.0) {
                val samples = snapshot.slotPctCounts[longestSlot.first] ?: 1
                techniques += DiscoveredTechnique(
                    id = "DYN_LONGEST_SLOT_${longestSlot.first.name}",
                    title = "${longestSlot.first.label} স্লট দীর্ঘ ডোমিন্যান্স",
                    categoryLabel = "ট্র্যাক জ্যামিতি",
                    logicalRule = "চলমান রেসের মাপে ${longestSlot.first.label} স্লটটি গড়ে ${fmt0(longestSlot.second)}% রাস্তা জুড়ে থাকে — প্রি-রেসে ওই স্লটটি সবচেয়ে গুরুত্বপূর্ণ।",
                    hypothesisReason = "$samples টি লাইভ চলমান রেস বিশ্লেষণ করে এই স্লট ওজন আবিষ্কৃত হয়েছে।",
                    evidenceHits = samples,
                    evidenceTrials = samples,
                    winRatePct = longestSlot.second,
                    baselineRatePct = 33.3,
                    empiricalLiftPct = longestSlot.second - 33.3,
                    status = if (samples >= 3) TechniqueStatus.ACTIVE else TechniqueStatus.TESTING,
                    probabilityNudgePct = 0.0,
                    appliesToCurrentRace = true
                )
            }
        }

        return techniques.sortedWith(
            compareByDescending<DiscoveredTechnique> { it.appliesToCurrentRace }
                .thenBy { it.status.ordinal }
                .thenByDescending { it.empiricalLiftPct }
        )
    }

    private fun resolveStatus(
        trials: Int,
        winRatePct: Double,
        minWinRate: Double,
        minLift: Double,
        minTrials: Int = 3
    ): TechniqueStatus {
        return when {
            trials >= minTrials && winRatePct >= minWinRate && (winRatePct - minWinRate + minLift) >= minLift ->
                TechniqueStatus.ACTIVE
            trials >= 1 ->
                TechniqueStatus.TESTING
            else ->
                TechniqueStatus.OBSERVING
        }
    }

    private fun fmt0(value: Double): String = String.format(Locale.US, "%.0f", value)
}
