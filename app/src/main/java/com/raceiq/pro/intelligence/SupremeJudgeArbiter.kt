package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.BettingTimelineReport
import com.raceiq.pro.engine.CarPrediction
import com.raceiq.pro.engine.DiscoveredTechnique
import com.raceiq.pro.engine.JudgeAlignment
import com.raceiq.pro.engine.PsychologyReport
import com.raceiq.pro.engine.PsychologySignalType
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpecialistVote
import com.raceiq.pro.engine.SupremeJudgeVerdict
import com.raceiq.pro.engine.TechniqueStatus
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import java.util.Locale
import kotlin.math.abs

/**
 * সর্বোচ্চ বিচারক (Supreme Judge Meta-Arbiter):
 * ৫টি স্বাধীন স্পেশালিস্ট মডেল (ফিজিক্স/মন্টে-কার্লো, মার্কেট EV, হিউম্যান সাইকোলজি,
 * অটোনোমাস ইমপিরিক্যাল প্যাটার্ন, এবং বেটিং স্পিড ও ডায়মন্ড ফ্লো / পূর্বের তুলনা)-কে
 * পর্যবেক্ষণ, পরীক্ষণ ও ক্রস-এক্সামিনেশন করে চূড়ান্ত সিদ্ধান্ত (Final Verdict) দেয়।
 */
object SupremeJudgeArbiter {

    fun adjudicate(
        entries: List<RaceEntry>,
        rankedCars: List<CarPrediction>,
        knownTrack: TrackType?,
        unknownTrackPct: Double,
        crowdFavorite: Vehicle?,
        bestValueCar: CarPrediction?,
        psychologyReport: PsychologyReport,
        techniques: List<DiscoveredTechnique>,
        history: List<RoundHistoryEntry>,
        bettingTimeline: BettingTimelineReport? = null
    ): SupremeJudgeVerdict {
        val mathRanked = rankedCars.sortedByDescending { it.mathWinProbabilityPct }
        val mathLeader = mathRanked.first()
        val mathSecond = mathRanked.getOrNull(1)
        val mathLeadGap = mathSecond?.let { mathLeader.mathWinProbabilityPct - it.mathWinProbabilityPct } ?: 100.0

        // ১. ইতিহাস থেকে স্পেশালিস্টদের অনলাইন নির্ভরযোগ্যতা (Dynamic Reliability Calibration)
        val physTrials = history.count { it.mathLeader != null }
        val physHits = history.count { it.mathLeader != null && it.actualWinner == it.mathLeader }
        val physAcc = if (physTrials >= 3) physHits.toDouble() / physTrials else 0.56

        val mktTrials = history.count { it.crowdFavorite != null }
        val mktHits = history.count { it.crowdFavorite != null && it.actualWinner == it.crowdFavorite }
        val mktAcc = if (mktTrials >= 3) mktHits.toDouble() / mktTrials else 0.38

        val trapTrials = history.count { it.hadBaitTrap && it.crowdFavorite != null }
        val trapFadeHits = history.count { it.hadBaitTrap && it.crowdFavorite != null && it.actualWinner != it.crowdFavorite }
        val psychAcc = if (trapTrials >= 2) trapFadeHits.toDouble() / trapTrials else 0.58

        val activeApplicable = techniques.filter { it.status == TechniqueStatus.ACTIVE && it.appliesToCurrentRace }
        val testingApplicable = techniques.filter { it.status == TechniqueStatus.TESTING && it.appliesToCurrentRace }
        val patternAcc = if (activeApplicable.isNotEmpty()) {
            (activeApplicable.maxOf { it.winRatePct } / 100.0).coerceIn(0.45, 0.85)
        } else {
            0.48
        }

        val flowTimeline = bettingTimeline?.takeIf {
            it.hasMultiSecondSamples || it.previousComparison != null
        }

        val baitPenaltyOnCrowd = if (psychologyReport.crowdIrrationalityScore >= 40) 0.60 else 1.0
        val wPhysicsRaw = (0.34 + (physAcc - 0.50) * 0.25).coerceIn(0.24, 0.46)
        val wMarketRaw = ((0.20 + (mktAcc - 0.40) * 0.20) * baitPenaltyOnCrowd).coerceIn(0.10, 0.30)
        val wPsychRaw = (0.24 + (psychAcc - 0.50) * 0.22 + if (psychologyReport.signals.isNotEmpty()) 0.05 else 0.0)
            .coerceIn(0.18, 0.38)
        val wPatternRaw = (0.20 + (patternAcc - 0.45) * 0.24 + activeApplicable.size * 0.03)
            .coerceIn(0.14, 0.34)
        val wFlowRaw = if (flowTimeline != null) {
            val flowBoost = if (flowTimeline.smartMoneyFlowVehicle != null || flowTimeline.earlyTrapVehicle != null) 0.06 else 0.0
            (0.20 + flowBoost).coerceIn(0.15, 0.28)
        } else {
            0.0
        }
        val wSum = (wPhysicsRaw + wMarketRaw + wPsychRaw + wPatternRaw + wFlowRaw).coerceAtLeast(1e-6)

        val wPhysics = (wPhysicsRaw / wSum) * 100.0
        val wMarket = (wMarketRaw / wSum) * 100.0
        val wPsych = (wPsychRaw / wSum) * 100.0
        val wPattern = (wPatternRaw / wSum) * 100.0
        val wFlow = (wFlowRaw / wSum) * 100.0

        // ২. ৪টি স্পেশালিস্ট মডেলের স্বাধীন ভোট সংগ্রহ
        val votePhysics = SpecialistVote(
            modelName = "ফিজিক্স ও ট্র্যাক ইঞ্জিন",
            favoredVehicle = mathLeader.vehicle,
            confidencePct = mathLeader.mathWinProbabilityPct,
            reliabilityWeightPct = wPhysics,
            rationale = "${mathLeader.vehicle.label} গড় ${fmt0(mathLeader.expectedSpeed)} কিমি/ঘঃ ও ${fmt1(mathLeader.mathWinProbabilityPct)}% ম্যাথ সম্ভাবনা নিয়ে #১ (গ্যাপ ${fmt1(mathLeadGap)}%)।"
        )

        val marketChoiceCar = when {
            bestValueCar != null && (bestValueCar.expectedValue ?: 0.0) >= 1.15 -> bestValueCar
            crowdFavorite != null -> rankedCars.firstOrNull { it.vehicle == crowdFavorite } ?: rankedCars.first()
            else -> bestValueCar ?: rankedCars.first()
        }
        val marketChoiceConf = when {
            bestValueCar != null && bestValueCar.vehicle == marketChoiceCar.vehicle ->
                ((bestValueCar.expectedValue ?: 1.1) * 42.0).coerceIn(38.0, 78.0)
            else -> (marketChoiceCar.impliedOddsPct ?: marketChoiceCar.winProbabilityPct).coerceIn(30.0, 82.0)
        }
        val voteMarket = SpecialistVote(
            modelName = "মার্কেট অডস ও EV ক্রিটিক",
            favoredVehicle = marketChoiceCar.vehicle,
            confidencePct = marketChoiceConf,
            reliabilityWeightPct = wMarket,
            rationale = if (bestValueCar != null && bestValueCar.vehicle == marketChoiceCar.vehicle) {
                "${bestValueCar.vehicle.label}-এ সেরা পজিটিভ EV (${fmt2(bestValueCar.expectedValue ?: 1.0)}x) ও মিসপ্রাইসিং ভ্যালু রয়েছে।"
            } else {
                "মার্কেট অডস ও পুল ${marketChoiceCar.vehicle.label}-কে এগিয়ে রাখছে (${fmt1(marketChoiceCar.impliedOddsPct ?: 0.0)}%)।"
            }
        )

        val crowdConfirmedByKnownMath = unknownTrackPct < 10.0 &&
            crowdFavorite != null &&
            mathLeader.vehicle == crowdFavorite &&
            mathLeader.mathWinProbabilityPct >= 78.0

        val hasAnchoringTrap = !crowdConfirmedByKnownMath &&
            psychologyReport.signals.any { it.type == PsychologySignalType.ANCHORING_BAIT_TRAP }
        val hasHerdBubble = !crowdConfirmedByKnownMath &&
            psychologyReport.signals.any { it.type == PsychologySignalType.EXTREME_HERD_BUBBLE }
        val psychTarget: Vehicle? = if (crowdConfirmedByKnownMath) {
            mathLeader.vehicle
        } else {
            psychologyReport.lateSmartMoneyVehicle
                ?: psychologyReport.signals.firstOrNull { it.targetVehicle != null }?.targetVehicle
                ?: psychologyReport.contrarianTarget
                ?: mathLeader.vehicle
        }
        val psychConf = if (crowdConfirmedByKnownMath) {
            mathLeader.mathWinProbabilityPct.coerceIn(65.0, 92.0)
        } else {
            (45.0 + psychologyReport.crowdIrrationalityScore * 0.42).coerceIn(40.0, 88.0)
        }
        val votePsych = SpecialistVote(
            modelName = "ক্রাউড সাইকোলজি বিশ্লেষক",
            favoredVehicle = psychTarget,
            confidencePct = psychConf,
            reliabilityWeightPct = wPsych,
            rationale = if (crowdConfirmedByKnownMath) {
                "দৃশ্যমান ট্র্যাক প্রায় সম্পূর্ণ নিশ্চিত হওয়ায় ${mathLeader.vehicle.label}-এর পক্ষে ক্রাউডের অবস্থান ফিজিক্স-সমর্থিত।"
            } else {
                psychologyReport.tacticalSummary
            }
        )

        val patternScoreMap = entries.associate { it.vehicle to 0.0 }.toMutableMap()
        activeApplicable.forEach { tech ->
            tech.favoredVehicle?.let { patternScoreMap[it] = (patternScoreMap[it] ?: 0.0) + 2.5 + tech.empiricalLiftPct / 20.0 }
            tech.penalizedVehicle?.let { patternScoreMap[it] = (patternScoreMap[it] ?: 0.0) - 1.5 }
        }
        testingApplicable.forEach { tech ->
            tech.favoredVehicle?.let { patternScoreMap[it] = (patternScoreMap[it] ?: 0.0) + 1.0 }
            tech.penalizedVehicle?.let { patternScoreMap[it] = (patternScoreMap[it] ?: 0.0) - 0.6 }
        }
        val patternTopEntry = patternScoreMap.entries.maxByOrNull { it.value }
        val patternTarget = if (patternTopEntry != null && patternTopEntry.value > 0.25) {
            patternTopEntry.key
        } else {
            mathLeader.vehicle
        }
        val patternConf = if (activeApplicable.isNotEmpty()) {
            activeApplicable.maxOf { it.winRatePct }.coerceIn(48.0, 86.0)
        } else {
            rankedCars.first().winProbabilityPct.coerceIn(36.0, 68.0)
        }
        val votePattern = SpecialistVote(
            modelName = "প্যাটার্ন ও ইমপিরিক্যাল অডিটর",
            favoredVehicle = patternTarget,
            confidencePct = patternConf,
            reliabilityWeightPct = wPattern,
            rationale = when {
                activeApplicable.isNotEmpty() ->
                    "সক্রিয় প্রমাণিত রুল [${activeApplicable.first().title}] ${patternTarget.label}-কে সমর্থন করছে (${fmt0(patternConf)}%)।"
                testingApplicable.isNotEmpty() ->
                    "পরীক্ষাধীন রুল [${testingApplicable.first().title}] ${patternTarget.label}-এর দিকে ইঙ্গিত দিচ্ছে।"
                else ->
                    "এখনো পর্যাপ্ত ঐতিহাসিক বিরোধিতা না থাকায় ফিজিক্স লিডার ${patternTarget.label}-কে সমর্থন।"
            }
        )

        val voteFlow = if (flowTimeline != null) {
            val prevComp = flowTimeline.previousComparison
            val flowTarget: Vehicle?
            val flowConf: Double
            val flowRationale: String
            when {
                flowTimeline.smartMoneyFlowVehicle != null -> {
                    flowTarget = flowTimeline.smartMoneyFlowVehicle
                    flowConf = 74.0
                    val vf = flowTimeline.perVehicleFlows.firstOrNull { it.vehicle == flowTarget }
                    val accelTxt = vf?.let { "${fmt2(it.accelerationRatio)}x গতি বৃদ্ধি" } ?: "স্পিড সার্জ"
                    flowRationale = "প্রথম ১০সে. (${fmt1(flowTimeline.first10sTotalM)}M)-এর পর দ্বিতীয় ১০সে. (${fmt1(flowTimeline.second10sTotalM)}M)-এ ${flowTarget.label}-এ $accelTxt ও স্মার্ট-মানি প্রবাহ।"
                }
                flowTimeline.earlyTrapVehicle != null && unknownTrackPct >= 40.0 -> {
                    val alt = rankedCars.firstOrNull { it.vehicle != flowTimeline.earlyTrapVehicle }?.vehicle
                    flowTarget = alt ?: mathLeader.vehicle
                    flowConf = 68.0
                    flowRationale = "প্রথম ১০সে.-এ ${flowTimeline.earlyTrapVehicle.label}-এ অতি-দ্রুত ভিড় জমে পরে গতি পড়ে গেছে; ${flowTarget.label} তুলনামূলক নিরাপদ।"
                }
                prevComp?.lastRoundCrowdFavWon == false && prevComp.lastRoundCrowdFav == crowdFavorite && crowdFavorite != mathLeader.vehicle -> {
                    flowTarget = mathLeader.vehicle
                    flowConf = 70.0
                    flowRationale = "পূর্বের রাউন্ডেও ক্রাউড ফেভ ${crowdFavorite?.label} ট্র্যাপে হেরেছে — এবার মোট ${fmt1(flowTimeline.endTotalPoolM)}M পুলের বিপরীতে ${mathLeader.vehicle.label} এগিয়ে।"
                }
                crowdConfirmedByKnownMath -> {
                    flowTarget = mathLeader.vehicle
                    flowConf = mathLeader.mathWinProbabilityPct.coerceIn(65.0, 90.0)
                    flowRationale = "বেটিং স্পিড ${fmt2(flowTimeline.overallSpeedMPerSec)} M/s ও ডায়মন্ড প্রবাহ জানা ট্র্যাকের লিডার ${mathLeader.vehicle.label}-কে সমর্থন করছে।"
                }
                else -> {
                    flowTarget = bestValueCar?.vehicle ?: mathLeader.vehicle
                    flowConf = rankedCars.first().winProbabilityPct.coerceIn(45.0, 76.0)
                    flowRationale = "${flowTimeline.howTotalFormedSummary} ${prevComp?.comparisonSummary.orEmpty()}".trim()
                }
            }
            SpecialistVote(
                modelName = "বেটিং স্পিড ও পূর্বের তুলনা",
                favoredVehicle = flowTarget,
                confidencePct = flowConf,
                reliabilityWeightPct = wFlow,
                rationale = flowRationale
            )
        } else {
            null
        }

        val votes = listOfNotNull(votePhysics, voteMarket, votePsych, votePattern, voteFlow)

        // ৩. সমন্বিত কোর্ট স্কোরিং (Cross-Examination Matrix)
        val courtScores = entries.associate { it.vehicle to 0.0 }.toMutableMap()
        rankedCars.forEach { car ->
            courtScores[car.vehicle] = car.winProbabilityPct * 0.58 + car.mathWinProbabilityPct * 0.22
        }
        votes.forEach { vote ->
            val target = vote.favoredVehicle ?: return@forEach
            val bonus = (vote.reliabilityWeightPct / 100.0) * (vote.confidencePct * 0.45)
            courtScores[target] = (courtScores[target] ?: 0.0) + bonus
        }
        if ((hasAnchoringTrap || hasHerdBubble) && crowdFavorite != null && psychologyReport.crowdIrrationalityScore >= 42) {
            // ট্র্যাপের ফাঁদে পড়া ক্রাউড ফেভারিটের উপর বিচারিক জরিমানা
            courtScores[crowdFavorite] = (courtScores[crowdFavorite] ?: 0.0) - (psychologyReport.crowdIrrationalityScore * 0.14)
        }

        val sortedCourt = entries.map { entry ->
            entry.vehicle to (courtScores[entry.vehicle] ?: 0.0).coerceAtLeast(1.0)
        }.sortedByDescending { it.second }

        val scoreSum = sortedCourt.sumOf { it.second }.takeIf { it > 0.0 } ?: 100.0
        val normCourt = sortedCourt.map { it.first to (it.second / scoreSum) * 100.0 }

        val judgeTop = normCourt[0]
        val judgeSecond = normCourt[1]
        val judgeLeadGap = judgeTop.second - judgeSecond.second

        val votesOnTop = votes.count { it.favoredVehicle == judgeTop.first }
        val consensusScore = ((votes.filter { it.favoredVehicle == judgeTop.first }.sumOf { it.reliabilityWeightPct })
            .coerceIn(0.0, 100.0))

        val isTrapVeto = (hasAnchoringTrap || hasHerdBubble) &&
            crowdFavorite != null &&
            judgeTop.first != crowdFavorite &&
            (rankedCars.first().vehicle == crowdFavorite || psychologyReport.crowdIrrationalityScore >= 38)

        val lacksIndependentEdge = (bestValueCar == null || (bestValueCar.expectedValue ?: 0.0) < 1.15) &&
            activeApplicable.isEmpty() &&
            psychologyReport.lateSmartMoneyVehicle == null &&
            bettingTimeline?.smartMoneyFlowVehicle == null &&
            !hasAnchoringTrap

        val isHighVarianceSkip = unknownTrackPct >= 45.0 && (
            (mathLeadGap < 10.0 && lacksIndependentEdge) ||
                (judgeLeadGap < 6.5 &&
                    unknownTrackPct >= 60.0 &&
                    votes.mapNotNull { it.favoredVehicle }.distinct().size >= 3 &&
                    (bestValueCar == null || (bestValueCar.expectedValue ?: 0.0) < 1.18))
            )

        val alignment: JudgeAlignment
        val finalVerdict: VerdictType
        val finalPick: Vehicle?
        val stakeAdvice: String

        when {
            isHighVarianceSkip -> {
                alignment = JudgeAlignment.HIGH_VARIANCE_SKIP
                finalVerdict = VerdictType.SKIP
                finalPick = null
                stakeAdvice = "নো-বেট / স্কিপ (০ ইউনিট — মূলধন রক্ষা)"
            }
            isTrapVeto -> {
                alignment = JudgeAlignment.TRAP_VETO
                finalVerdict = VerdictType.UPSET_ALERT
                finalPick = judgeTop.first
                stakeAdvice = if (judgeTop.second >= 48.0) {
                    "ট্র্যাপ রিভার্সাল পিক (০.৬৫x ট্যাকটিক্যাল স্টেক)"
                } else {
                    "আপসেট ভ্যালু স্টেক (০.৫x স্টেক)"
                }
            }
            votesOnTop == votes.size && judgeLeadGap >= 10.0 -> {
                alignment = JudgeAlignment.UNANIMOUS
                finalVerdict = VerdictType.HIGH_CONFIDENCE
                finalPick = judgeTop.first
                stakeAdvice = if (judgeTop.second >= 56.0) {
                    "সর্বসম্মত কনফিডেন্স (১.০x স্ট্যান্ডার্ড স্টেক)"
                } else {
                    "নিরাপদ কনফিডেন্স (০.৭৫x স্টেক)"
                }
            }
            judgeLeadGap < 5.5 -> {
                alignment = JudgeAlignment.HIGH_VARIANCE_SKIP
                finalVerdict = VerdictType.SKIP
                finalPick = null
                stakeAdvice = "ব্যবধান অতি নগণ্য — ঝুঁকি না নিয়ে SKIP করুন"
            }
            crowdFavorite != null && judgeTop.first != crowdFavorite -> {
                alignment = JudgeAlignment.CONFLICT_RESOLVED
                finalVerdict = VerdictType.UPSET_ALERT
                finalPick = judgeTop.first
                stakeAdvice = "ম্যাথ ও প্যাটার্ন ভ্যালু (০.৫x–০.৭৫x স্টেক)"
            }
            else -> {
                alignment = JudgeAlignment.CONFLICT_RESOLVED
                finalVerdict = VerdictType.HIGH_CONFIDENCE
                finalPick = judgeTop.first
                stakeAdvice = "সমন্বিত কনফিডেন্স (০.৭৫x–১.০x স্টেক)"
            }
        }

        val finalConfidence = when {
            finalVerdict == VerdictType.SKIP -> (42.0 + judgeLeadGap * 2.0).coerceIn(30.0, 54.0)
            else -> (judgeTop.second + consensusScore * 0.24 + judgeLeadGap * 0.55).coerceIn(50.0, 94.0)
        }

        val trackLabel = knownTrack?.takeIf { it != TrackType.UNKNOWN }?.label ?: "মিশ্র"
        val obsSummary = buildString {
            append("দৃশ্যমান ট্র্যাক $trackLabel (${fmt0(100.0 - unknownTrackPct)}% জানা, ${fmt0(unknownTrackPct)}% অজানা); ")
            if (crowdFavorite != null) {
                val share = psychologyReport.crowdFavoriteSharePct?.let { "${fmt0(it)}% পুল" } ?: "সর্বোচ্চ বেট"
                append("ক্রাউড ফেভারিট ${crowdFavorite.label} ($share), ইর‍্যাশনালিটি ${psychologyReport.crowdIrrationalityScore}/100।")
            } else {
                append("পুল বা অডস ডেটা সীমিত থাকায় ফিজিক্স স্পিড ম্যাথই প্রধান ভরসা।")
            }
            if (bettingTimeline != null) {
                if (bettingTimeline.hasMultiSecondSamples) {
                    append(" বেটিং প্রবাহ: ১ম ১০সে. ${fmt1(bettingTimeline.first10sTotalM)}M (${fmt2(bettingTimeline.first10sSpeedMPerSec)} M/s) → ২য় ১০সে. +${fmt1(bettingTimeline.second10sTotalM)}M (${fmt2(bettingTimeline.second10sSpeedMPerSec)} M/s) → মোট ${fmt1(bettingTimeline.endTotalPoolM)}M।")
                } else if (bettingTimeline.endTotalPoolM > 0.0) {
                    append(" মোট ডায়মন্ড পুল ${fmt1(bettingTimeline.endTotalPoolM)}M।")
                }
                bettingTimeline.previousComparison?.let { prev ->
                    append(" ${prev.comparisonSummary}")
                }
            }
        }

        val crossSummary = votes.joinToString(" | ") { v ->
            val shortName = v.modelName.substringBefore(" ")
            "$shortName→${v.favoredVehicle?.label ?: "-"}(${fmt0(v.confidencePct)}%)"
        } + " • কনসেনসাস ${fmt0(consensusScore)}%"

        val flowTailReason = if (bettingTimeline != null && bettingTimeline.hasMultiSecondSamples) {
            " বেটিং স্পিড ও ডায়মন্ড: ${bettingTimeline.velocityTrendLabel} (শেষ মোট ${fmt1(bettingTimeline.endTotalPoolM)}M)।"
        } else {
            bettingTimeline?.previousComparison?.comparisonSummary?.let { " তুলনা: $it।" }.orEmpty()
        }

        val deepSummary = when (alignment) {
            JudgeAlignment.TRAP_VETO ->
                "ক্রাউড ভিজ্যুয়াল ট্র্যাপে (${crowdFavorite?.label}) আটকা পড়েছে; ফিজিক্স, সাইকোলজি ও বেটিং ফ্লো বিচারে ${judgeTop.first.label} (${fmt1(judgeTop.second)}% কোর্ট স্কোর) প্রকৃত জয়ী প্রার্থী।$flowTailReason"
            JudgeAlignment.HIGH_VARIANCE_SKIP ->
                "অজানা ট্র্যাক (${fmt0(unknownTrackPct)}%) ও স্পেশালিস্টদের মতভেদের কারণে জয়ের মার্জিন মাত্র ${fmt1(judgeLeadGap)}% — তাই অযথা ঝুঁকি এড়িয়ে স্কিপ করাই বুদ্ধিমানের।$flowTailReason"
            JudgeAlignment.UNANIMOUS ->
                "${votes.size}টি স্পেশালিস্ট মডেলই ${judgeTop.first.label}-এর পক্ষে একমত (লিড +${fmt1(judgeLeadGap)}%); ফিজিক্স, EV, বেটিং ফ্লো ও প্যাটার্ন সবই সামঞ্জস্যপূর্ণ।$flowTailReason"
            JudgeAlignment.CONFLICT_RESOLVED ->
                "আংশিক মতভেদ বিশ্লেষণ ও ইমপিরিক্যাল নির্ভরযোগ্যতা ওয়েট (${fmt0(wPhysics)}% ফিজিক্স / ${fmt0(wPsych)}% সাইকোলজি) প্রয়োগ করে ${judgeTop.first.label}-কে চূড়ান্ত এগিয়ে রাখা হয়েছে।$flowTailReason"
        }

        return SupremeJudgeVerdict(
            finalPick = finalPick,
            backupPick = judgeSecond.first,
            finalVerdict = finalVerdict,
            alignment = alignment,
            finalConfidencePct = finalConfidence,
            stakeAdvice = stakeAdvice,
            observationSummary = obsSummary,
            crossExaminationSummary = crossSummary,
            deepReasoningSummary = deepSummary,
            specialistVotes = votes,
            consensusScorePct = consensusScore,
            llmAudit = null
        )
    }

    private fun fmt0(v: Double): String = String.format(Locale.US, "%.0f", abs(v))
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
