package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.CarPrediction
import com.raceiq.pro.engine.PoolDynamicsEntry
import com.raceiq.pro.engine.PsychologyReport
import com.raceiq.pro.engine.PsychologySignal
import com.raceiq.pro.engine.PsychologySignalType
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import java.util.Locale
import kotlin.math.abs

/**
 * হিউম্যান ক্রাউড সাইকোলজি ও গেম মার্কেট বায়াস বিশ্লেষক:
 * ১) দৃশ্যমান ট্র্যাক দেখে মানুষের অতি-উৎসাহ (Anchoring / Bait Trap)
 * ২) এক গাড়িতে অতিরিক্ত ডায়মন্ড বাবল (Extreme Herding)
 * ৩) অল-টেরেইন গ্রাইন্ডারদের প্রতি অবহেলা (Contrarian Sleeper Value)
 * ৪) বেটিং সময়ে শেষ মুহূর্তের স্মার্ট-মানি ও FOMO প্রবাহ (Pool Drift Dynamics)
 * ৫) পূর্ববর্তী রেসের ধারার কারণে মনস্তাত্ত্বিক চক্র (Chalk Streak / Upset Regime)
 */
object GamePsychologyAnalyzer {

    private val ALL_TERRAIN_GRINDERS = setOf(
        Vehicle.ATV,
        Vehicle.STOCK_CAR,
        Vehicle.MONSTER_TRUCK,
        Vehicle.ORV
    )

    fun analyze(
        entries: List<RaceEntry>,
        baseRankedCars: List<CarPrediction>,
        knownTrack: TrackType?,
        unknownTrackPct: Double,
        poolDynamics: List<PoolDynamicsEntry> = emptyList(),
        history: List<RoundHistoryEntry> = emptyList()
    ): PsychologyReport {
        val signals = mutableListOf<PsychologySignal>()
        val rankedByMath = baseRankedCars.sortedByDescending { it.mathWinProbabilityPct }
        val mathLeader = rankedByMath.firstOrNull()?.vehicle

        val poolTotal = entries.mapNotNull { it.poolMillions?.takeIf { p -> p.isFinite() && p > 0.0 } }
            .takeIf { it.size == entries.size }
            ?.sum()

        val crowdShares: Map<Vehicle, Double> = entries.associate { entry ->
            val share = when {
                poolTotal != null && poolTotal > 0.0 && entry.poolMillions != null ->
                    (entry.poolMillions / poolTotal) * 100.0
                else -> baseRankedCars.firstOrNull { it.vehicle == entry.vehicle }?.impliedOddsPct ?: 0.0
            }
            entry.vehicle to share
        }

        val crowdFavEntry = crowdShares.entries
            .filter { it.value > 0.0 }
            .maxByOrNull { it.value }
        val crowdFav = crowdFavEntry?.key
        val crowdFavShare = crowdFavEntry?.value

        // ১. দৃশ্যমান ট্র্যাক অ্যাঙ্করিং / বেইট ট্র্যাপ (Anchoring Bait Trap)
        var trapBiasScore = 0.0
        var contrarianCandidate: Vehicle? = null
        if (crowdFav != null && crowdFavShare != null) {
            val favCarPred = baseRankedCars.firstOrNull { it.vehicle == crowdFav }
            val favMathPct = favCarPred?.mathWinProbabilityPct ?: 33.3
            val favImplied = favCarPred?.impliedOddsPct ?: crowdFavShare
            val hypeGap = favImplied - favMathPct
            val favOdds = favCarPred?.odds

            val isVisualExtremeAnchor = unknownTrackPct >= 45.0 && (
                hypeGap >= 13.0 ||
                    ((knownTrack == TrackType.EXPRESSWAY || knownTrack == TrackType.HIGHWAY) &&
                        (crowdFav == Vehicle.SUPERCAR || crowdFav == Vehicle.SPORTS_CAR) &&
                        (crowdFavShare >= 55.0 || (favOdds != null && favOdds <= 1.6)) &&
                        favMathPct < 58.0) ||
                    (knownTrack == TrackType.DESERT &&
                        crowdFav == Vehicle.STOCK_CAR &&
                        crowdFavShare >= 55.0 &&
                        favMathPct < 58.0)
                )

            if (isVisualExtremeAnchor) {
                val trackLabel = knownTrack?.takeIf { it != TrackType.UNKNOWN }?.label ?: "দৃশ্যমান ট্র্যাক"
                val sev = (hypeGap * 1.6 + (crowdFavShare - 45.0) * 0.7).coerceIn(22.0, 60.0)
                trapBiasScore += sev
                contrarianCandidate = rankedByMath.firstOrNull { it.vehicle != crowdFav }?.vehicle
                signals += PsychologySignal(
                    type = PsychologySignalType.ANCHORING_BAIT_TRAP,
                    title = "দৃশ্যমান ট্র্যাক ট্র্যাপ ($trackLabel)",
                    reasoning = "দর্শকরা শুধু $trackLabel দেখে ${crowdFav.label}-এ ${fmt0(crowdFavShare)}% ডায়মন্ড ঢেলেছে, কিন্তু ${fmt0(unknownTrackPct)}% অজানা রাস্তায় আসল ম্যাথ মাত্র ${fmt1(favMathPct)}%।",
                    targetVehicle = contrarianCandidate ?: mathLeader,
                    biasSeverityPct = sev,
                    probabilityNudgePct = 4.0
                )
            }

            // ২. অতি-ভিড় হার্ডিং বাবল (Extreme Herding)
            if (crowdFavShare >= 66.0 || (favOdds != null && favOdds <= 1.38)) {
                val herdSev = ((crowdFavShare - 55.0) * 1.2).coerceIn(18.0, 45.0)
                trapBiasScore += herdSev * 0.65
                signals += PsychologySignal(
                    type = PsychologySignalType.EXTREME_HERD_BUBBLE,
                    title = "অতি-ভিড় হার্ডিং বাবল (${crowdFav.label})",
                    reasoning = "${fmt0(crowdFavShare)}% পুল এক গাড়িতে জমা হওয়ায় রিটার্ন খুব কম (${favOdds?.let { fmt1(it) + "x" } ?: "নিম্ন অডস"}); সামান্য খারাপ হিডেন ট্র্যাকেই বড় আপসেট হতে পারে।",
                    targetVehicle = contrarianCandidate ?: rankedByMath.firstOrNull { it.vehicle != crowdFav }?.vehicle,
                    biasSeverityPct = herdSev,
                    probabilityNudgePct = 2.5
                )
            }
        }

        // ৩. অবহেলিত অল-টেরেইন গ্রাইন্ডার (Neglected Sleeper Value)
        val bestSleeper = baseRankedCars
            .filter { car ->
                val odds = car.odds
                car.vehicle in ALL_TERRAIN_GRINDERS &&
                    odds != null &&
                    odds >= car.vehicle.baseOdds * 1.35 &&
                    car.mathWinProbabilityPct >= 18.0
            }
            .maxByOrNull { it.expectedValue ?: (it.mathWinProbabilityPct / 100.0 * (it.odds ?: 1.0)) }

        if (bestSleeper != null && bestSleeper.odds != null) {
            val neglectRatio = bestSleeper.odds / bestSleeper.vehicle.baseOdds
            val sleeperSev = ((neglectRatio - 1.25) * 32.0).coerceIn(15.0, 40.0)
            trapBiasScore += sleeperSev * 0.45
            if (contrarianCandidate == null) {
                contrarianCandidate = bestSleeper.vehicle
            }
            val evTxt = bestSleeper.expectedValue?.let { " (EV ${fmt2(it)}x)" }.orEmpty()
            signals += PsychologySignal(
                type = PsychologySignalType.NEGLECTED_ALL_TERRAIN_SLEEPER,
                title = "অবহেলিত স্লিপার: ${bestSleeper.vehicle.label}",
                reasoning = "ক্রাউড উপেক্ষা করায় ${bestSleeper.vehicle.label}-এর অডস বেস ${fmt1(bestSleeper.vehicle.baseOdds)}x থেকে বেড়ে ${fmt1(bestSleeper.odds)}x হয়েছে$evTxt।",
                targetVehicle = bestSleeper.vehicle,
                biasSeverityPct = sleeperSev,
                probabilityNudgePct = 3.5
            )
        }

        // ৪. বেটিং চলাকালীন শেষ মুহূর্তের স্মার্ট-মানি ও FOMO প্রবাহ
        var lateSmartVehicle: Vehicle? = null
        if (poolDynamics.size == entries.size) {
            val smartCandidates = poolDynamics.mapNotNull { dyn ->
                val currentShare = crowdShares[dyn.vehicle] ?: 0.0
                val inflow = dyn.inflowSharePct ?: 0.0
                val comp = dyn.oddsCompressionRatio ?: 1.0
                val poolGrow = (dyn.currentPoolMillions ?: 0.0) - (dyn.initialPoolMillions ?: 0.0)
                val isSharp = dyn.vehicle != crowdFav && (
                    (inflow >= currentShare + 12.0 && poolGrow >= 0.4) ||
                        comp >= 1.12
                    )
                if (isSharp) Triple(dyn.vehicle, inflow - currentShare, comp) else null
            }
            val topSharp = smartCandidates.maxByOrNull { it.second + (it.third - 1.0) * 50.0 }
            if (topSharp != null) {
                lateSmartVehicle = topSharp.first
                val inflowDelta = topSharp.second.coerceAtLeast(10.0)
                signals += PsychologySignal(
                    type = PsychologySignalType.LATE_SMART_MONEY_INFLOW,
                    title = "স্মার্ট-মানি শিফট (${lateSmartVehicle.label})",
                    reasoning = "রাউন্ড চলাকালীন হঠাৎ ${lateSmartVehicle.label}-এ নতুন ডায়মন্ড প্রবাহ বা অডস সংকোচন দেখা গেছে।",
                    targetVehicle = lateSmartVehicle,
                    biasSeverityPct = inflowDelta.coerceIn(14.0, 35.0),
                    probabilityNudgePct = 4.0
                )
            } else if (crowdFav != null) {
                val favDyn = poolDynamics.firstOrNull { it.vehicle == crowdFav }
                val favInflow = favDyn?.inflowSharePct ?: 0.0
                val favMath = baseRankedCars.firstOrNull { it.vehicle == crowdFav }?.mathWinProbabilityPct ?: 33.3
                if (favInflow >= 72.0 && favInflow - favMath >= 16.0) {
                    trapBiasScore += 18.0
                    signals += PsychologySignal(
                        type = PsychologySignalType.LATE_RETAIL_FOMO_SPIKE,
                        title = "শেষ মুহূর্তের FOMO ভিড়",
                        reasoning = "শেষ দিকে আসা নতুন ডায়মন্ডের ${fmt0(favInflow)}% কেবল ${crowdFav.label}-এ ঢুকেছে — প্যানিক ফলোয়ার বাবল।",
                        targetVehicle = contrarianCandidate ?: rankedByMath.firstOrNull { it.vehicle != crowdFav }?.vehicle,
                        biasSeverityPct = 20.0,
                        probabilityNudgePct = 2.5
                    )
                }
            }
        }

        // ৫. সাম্প্রতিক মনস্তাত্ত্বিক ধারাবাহিকতা (Chalk Streak vs Upset Variance Regime)
        val chronological = history.sortedBy { it.timestampMillis }
        val recent = chronological.takeLast(5)
        if (recent.size >= 2) {
            val tailFavWins = recent.asReversed().takeWhile { entry ->
                entry.crowdFavorite != null && entry.actualWinner == entry.crowdFavorite
            }.size
            val tailUpsets = recent.asReversed().takeWhile { entry ->
                (entry.crowdFavorite != null && entry.actualWinner != entry.crowdFavorite) ||
                    ((entry.actualWinnerOdds ?: 0.0) >= 3.2)
            }.size

            if (tailFavWins >= 2) {
                trapBiasScore += 12.0
                signals += PsychologySignal(
                    type = PsychologySignalType.CHALK_STREAK_OVERCONFIDENCE,
                    title = "টানা $tailFavWins ফেভারিট জয়ের পর অতি-আত্মবিশ্বাস",
                    reasoning = "ধারাবাহিক ফেভারিট জয়ের পর দর্শকরা পরের রাউন্ডে আরও অন্ধভাবে ফেভারিটে বেট বাড়ায়; আপসেট রিভার্শন ঝুঁকি থাকে।",
                    targetVehicle = contrarianCandidate ?: rankedByMath.firstOrNull { it.vehicle != crowdFav }?.vehicle,
                    biasSeverityPct = 15.0,
                    probabilityNudgePct = 2.0
                )
            } else if (tailUpsets >= 2) {
                signals += PsychologySignal(
                    type = PsychologySignalType.UPSET_VARIANCE_REGIME,
                    title = "আপসেট অস্থিরতা ধারা ($tailUpsets রাউন্ড)",
                    reasoning = "সাম্প্রতিক রাউন্ডগুলোতে উচ্চ-অডস আপসেট বেশি হচ্ছে — তাই হিডেন ট্র্যাকের ম্যাথ ও EV গুরুত্ব দিন।",
                    targetVehicle = contrarianCandidate ?: bestSleeper?.vehicle,
                    biasSeverityPct = 16.0,
                    probabilityNudgePct = 1.5
                )
            }
        }

        val irrationality = trapBiasScore.toInt().coerceIn(0, 100)
        val regimeLabel = when {
            signals.any { it.type == PsychologySignalType.ANCHORING_BAIT_TRAP } -> "ট্র্যাপ মার্কেট (অ্যাঙ্করিং বায়াস)"
            signals.any { it.type == PsychologySignalType.LATE_SMART_MONEY_INFLOW } -> "স্মার্ট-মানি প্রবাহ"
            irrationality >= 45 -> "অতি-ভিড় অস্থির মার্কেট"
            signals.any { it.type == PsychologySignalType.UPSET_VARIANCE_REGIME } -> "আপসেট প্রবণ পরিবেশ"
            crowdFav != null && crowdFav == mathLeader -> "স্বাভাবিক (ম্যাথ ও ক্রাউড একমুখী)"
            else -> "মিশ্র মার্কেট"
        }

        val tacticalSummary = signals.firstOrNull()?.reasoning ?: run {
            if (crowdFav != null && crowdFav == mathLeader) {
                "ক্রাউড ও স্পিড ম্যাথ উভয়েই ${crowdFav.label}-কে সমর্থন করছে — বড় কোনো সাইকোলজি ট্র্যাপ নেই।"
            } else {
                "মার্কেটে স্বাভাবিক ভারসাম্য রয়েছে; স্পিড ম্যাথ ও লাইভ রোড অনুযায়ী সিদ্ধান্ত নিন।"
            }
        }

        return PsychologyReport(
            regimeLabel = regimeLabel,
            crowdIrrationalityScore = irrationality,
            crowdFavorite = crowdFav,
            crowdFavoriteSharePct = crowdFavShare,
            contrarianTarget = contrarianCandidate,
            lateSmartMoneyVehicle = lateSmartVehicle,
            signals = signals,
            tacticalSummary = tacticalSummary
        )
    }

    private fun fmt0(value: Double): String = String.format(Locale.US, "%.0f", abs(value))
    private fun fmt1(value: Double): String = String.format(Locale.US, "%.1f", value)
    private fun fmt2(value: Double): String = String.format(Locale.US, "%.2f", value)
}
