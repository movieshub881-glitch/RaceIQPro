package com.raceiq.pro.intelligence

import com.raceiq.pro.engine.BettingPoolSample
import com.raceiq.pro.engine.BettingTimelineReport
import com.raceiq.pro.engine.PoolDynamicsEntry
import com.raceiq.pro.engine.PreviousRoundComparison
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VehicleBettingFlowSummary
import java.util.Locale
import kotlin.math.abs

/**
 * লাইভ ও ম্যানুয়াল বেটিং টাইমলাইন বিশ্লেষক:
 * - প্রথম ১০ সেকেন্ড (0–10s), পরের ১০ সেকেন্ড (10–20s), এবং শেষ মুহূর্ত/সমাপ্তি (20s+)-এর ডায়মন্ড প্রবাহ ও গতি (M/s) মাপে
 * - প্রতিটি গাড়িতে কখন ও কত দ্রুত ডায়মন্ড ঢুকেছে (আর্লি হাইপ বনাম লেট স্মার্ট-মানি স্পাইক) তা বের করে
 * - পূর্বের বেট/রাউন্ডগুলোর মোট ডায়মন্ড, স্পিড ও ফলাফলের সাথে সরাসরি তুলনা করে
 */
object BettingTimelineAnalyzer {

    fun analyze(
        entries: List<RaceEntry>,
        samples: List<BettingPoolSample> = emptyList(),
        poolDynamics: List<PoolDynamicsEntry> = emptyList(),
        history: List<RoundHistoryEntry> = emptyList(),
        knownTrack: TrackType? = null
    ): BettingTimelineReport? {
        val validSamples = samples
            .filter { it.poolsMillions.values.any { p -> p.isFinite() && p >= 0.0 } }
            .sortedBy { it.timestampMillis }

        val vehicles = entries.map { it.vehicle }
        val currentPoolsFromEntries = entries.associate { it.vehicle to (it.poolMillions?.takeIf { p -> p.isFinite() && p >= 0.0 } ?: 0.0) }
        val hasAnyEntryPools = currentPoolsFromEntries.values.any { it > 0.0 }

        if (validSamples.isEmpty() && !hasAnyEntryPools) {
            // পুল ডেটা না থাকলেও ইতিহাস থাকলে পূর্বের বেট তুলনা দেখাতে পারি কি না যাচাই
            val prevOnly = buildPreviousComparison(
                endTotalPoolM = 0.0,
                overallSpeedMPerSec = 0.0,
                hasMultiSecond = false,
                knownTrack = knownTrack,
                history = history
            )
            if (prevOnly == null) return null
            return BettingTimelineReport(
                elapsedSeconds = 0.0,
                countdownSecondsRemaining = null,
                first10sTotalM = 0.0,
                second10sTotalM = 0.0,
                lateEndTotalM = 0.0,
                endTotalPoolM = 0.0,
                first10sShareOfFinalPct = 0.0,
                second10sShareOfFinalPct = 0.0,
                lateEndShareOfFinalPct = 0.0,
                first10sSpeedMPerSec = 0.0,
                second10sSpeedMPerSec = 0.0,
                overallSpeedMPerSec = 0.0,
                peakBurstSpeedMPerSec = 0.0,
                reportedBettors = null,
                velocityTrendLabel = "ডায়মন্ড পুল ডেটা পাওয়া যায়নি",
                dominantFlowVehicle = null,
                smartMoneyFlowVehicle = null,
                earlyTrapVehicle = null,
                howTotalFormedSummary = "লাইভ পুল ডেটা দিলে ০–১০সে., ১০–২০সে. এবং সমাপ্তি ডায়মন্ড গতি বিশ্লেষণ হবে।",
                perVehicleFlows = emptyList(),
                previousComparison = prevOnly,
                sampleCount = 0,
                hasMultiSecondSamples = false
            )
        }

        val effectiveSamples = if (validSamples.isNotEmpty()) {
            validSamples
        } else {
            listOf(
                BettingPoolSample(
                    timestampMillis = 0L,
                    countdownSec = null,
                    poolsMillions = currentPoolsFromEntries,
                    oddsByVehicle = entries.mapNotNull { e -> e.odds?.let { e.vehicle to it } }.toMap()
                )
            )
        }

        val t0 = effectiveSamples.first().timestampMillis
        val tEnd = effectiveSamples.last().timestampMillis
        val rawElapsedSec = ((tEnd - t0) / 1000.0).coerceAtLeast(0.0)
        val hasMultiSecond = effectiveSamples.size >= 2 && rawElapsedSec >= 1.5
        val latestSample = effectiveSamples.last()
        val countdownRem = latestSample.countdownSec
        val reportedBettors = effectiveSamples.lastOrNull { it.totalBettors != null }?.totalBettors

        // পিক-বার্স্ট স্পিড (সর্বোচ্চ সংক্ষিপ্ত ব্যবধানে M/sec)
        var peakBurstSpeed = 0.0
        for (i in 1 until effectiveSamples.size) {
            val prev = effectiveSamples[i - 1]
            val curr = effectiveSamples[i]
            val dt = ((curr.timestampMillis - prev.timestampMillis) / 1000.0)
            if (dt >= 0.4) {
                val prevTotal = vehicles.sumOf { v -> prev.poolsMillions[v] ?: 0.0 }
                val currTotal = vehicles.sumOf { v -> curr.poolsMillions[v] ?: 0.0 }
                val delta = (currTotal - prevTotal).coerceAtLeast(0.0)
                val spd = delta / dt
                if (spd > peakBurstSpeed) peakBurstSpeed = spd
            }
        }

        val endPools: Map<Vehicle, Double> = vehicles.associateWith { v ->
            val fromSample = latestSample.poolsMillions[v]
            val fromEntry = currentPoolsFromEntries[v] ?: 0.0
            when {
                hasMultiSecond && fromSample != null -> fromSample
                fromEntry > 0.0 -> fromEntry
                else -> fromSample ?: 0.0
            }.coerceAtLeast(0.0)
        }
        val endTotalPoolM = endPools.values.sum()

        val first10DurSec = if (hasMultiSecond) rawElapsedSec.coerceAtMost(10.0).coerceAtLeast(0.5) else 1.0
        val second10DurSec = if (hasMultiSecond && rawElapsedSec > 10.0) (rawElapsedSec.coerceAtMost(20.0) - 10.0).coerceAtLeast(0.5) else 0.0
        val lateEndDurSec = if (hasMultiSecond && rawElapsedSec > 20.0) (rawElapsedSec - 20.0).coerceAtLeast(0.5) else 0.0

        val vehicleFlows = vehicles.map { v ->
            val finalVal = endPools[v] ?: 0.0
            val p10 = if (hasMultiSecond) {
                if (rawElapsedSec >= 10.0) {
                    interpolatePoolAt(effectiveSamples, v, t0 + 10_000L).coerceIn(0.0, finalVal)
                } else {
                    finalVal
                }
            } else {
                finalVal
            }
            val p20 = if (hasMultiSecond && rawElapsedSec > 10.0) {
                if (rawElapsedSec >= 20.0) {
                    interpolatePoolAt(effectiveSamples, v, t0 + 20_000L).coerceIn(p10, finalVal)
                } else {
                    finalVal
                }
            } else {
                p10
            }

            val first10Delta = p10
            val second10Delta = (p20 - p10).coerceAtLeast(0.0)
            val lateDelta = (finalVal - p20).coerceAtLeast(0.0)

            val spd10 = first10Delta / first10DurSec
            val spd20 = if (second10DurSec > 0.0) second10Delta / second10DurSec else 0.0
            val overallSpd = if (hasMultiSecond && rawElapsedSec >= 1.0) finalVal / rawElapsedSec else 0.0
            val accel = if (spd10 > 0.01 && second10DurSec > 0.0) {
                (spd20 / spd10).coerceIn(0.0, 9.9)
            } else if (second10Delta > 0.25 && first10Delta <= 0.05) {
                3.0
            } else {
                1.0
            }
            val finalShare = if (endTotalPoolM > 0.0) (finalVal / endTotalPoolM) * 100.0 else 0.0
            val oddsComp = poolDynamics.firstOrNull { it.vehicle == v }?.oddsCompressionRatio ?: 1.0

            val patternLabel = when {
                !hasMultiSecond && finalShare >= 55.0 -> "প্রধান পুল কেন্দ্র (${fmt0(finalShare)}%)"
                !hasMultiSecond -> "একক-ফ্রেম স্ন্যাপশট"
                second10DurSec > 0.0 && (accel >= 1.45 || (lateDelta + second10Delta) >= finalVal * 0.58) && oddsComp >= 1.08 ->
                    "লেট স্মার্ট-মানি ও অডস চাপ (${fmt2(accel)}x)"
                second10DurSec > 0.0 && accel >= 1.40 ->
                    "পরের ১০সে.-এ স্পিড সার্জ (${fmt2(accel)}x)"
                first10Delta >= finalVal * 0.62 && second10DurSec > 0.0 && accel <= 0.65 ->
                    "প্রথম ১০সে.-এ আর্লি হাইপ → পরে ধীর"
                overallSpd >= 0.35 -> "টানা সক্রিয় বেটিং (${fmt2(overallSpd)} M/s)"
                else -> "ধীর / সীমিত প্রবাহ"
            }

            VehicleBettingFlowSummary(
                vehicle = v,
                first10sDiamondsM = first10Delta,
                second10sDiamondsM = second10Delta,
                lateEndDiamondsM = lateDelta,
                finalTotalDiamondsM = finalVal,
                finalSharePct = finalShare,
                first10sSpeedMPerSec = spd10,
                second10sSpeedMPerSec = spd20,
                overallSpeedMPerSec = overallSpd,
                accelerationRatio = accel,
                flowPatternLabel = patternLabel
            )
        }.sortedByDescending { it.finalTotalDiamondsM }

        val first10Total = vehicleFlows.sumOf { it.first10sDiamondsM }
        val second10Total = vehicleFlows.sumOf { it.second10sDiamondsM }
        val lateEndTotal = vehicleFlows.sumOf { it.lateEndDiamondsM }

        val first10SharePct = if (endTotalPoolM > 0.0) (first10Total / endTotalPoolM) * 100.0 else 0.0
        val second10SharePct = if (endTotalPoolM > 0.0) (second10Total / endTotalPoolM) * 100.0 else 0.0
        val lateSharePct = if (endTotalPoolM > 0.0) (lateEndTotal / endTotalPoolM) * 100.0 else 0.0

        val overallSpdTotal = if (hasMultiSecond && rawElapsedSec >= 1.0) endTotalPoolM / rawElapsedSec else 0.0
        val spd10Total = if (hasMultiSecond) first10Total / first10DurSec else 0.0
        val spd20Total = if (second10DurSec > 0.0) second10Total / second10DurSec else 0.0
        if (peakBurstSpeed <= 0.0 && overallSpdTotal > 0.0) {
            peakBurstSpeed = maxOf(spd10Total, spd20Total, overallSpdTotal)
        }

        val velocityTrendLabel = when {
            !hasMultiSecond -> "একক-মুহূর্ত পুল বিশ্লেষণ (লাইভ চললে ১০সে/২০সে গতি মাপা হবে)"
            rawElapsedSec < 10.0 -> "প্রথম ১০ সেকেন্ড চলমান (${fmt1(rawElapsedSec)}s) — গতি ${fmt2(spd10Total)} M/s"
            spd10Total > 0.05 && spd20Total >= spd10Total * 1.30 ->
                "দ্বিতীয় ১০ সেকেন্ডে স্পিড তীব্র বেড়েছে (${fmt2(spd20Total / spd10Total)}x গতি)"
            spd10Total > 0.05 && spd20Total <= spd10Total * 0.65 ->
                "প্রথম ১০ সেকেন্ডেই বড় ভিড়, পরের ১০ সেকেন্ডে গতি কমেছে"
            lateEndDurSec > 1.0 && lateEndTotal >= endTotalPoolM * 0.25 ->
                "শেষ মুহূর্তে (${fmt0(rawElapsedSec)}s) বড় ডায়মন্ড সার্জ"
            else ->
                "প্রথম ও পরের ১০ সেকেন্ডে সুষম বেটিং গতি (${fmt2(overallSpdTotal)} M/s)"
        }

        val dominantVehicle = vehicleFlows.maxByOrNull { it.finalTotalDiamondsM }?.takeIf { it.finalTotalDiamondsM > 0.0 }?.vehicle
        val smartMoneyVehicle = vehicleFlows
            .filter {
                hasMultiSecond &&
                    it.vehicle != dominantVehicle &&
                    (it.second10sDiamondsM + it.lateEndDiamondsM) >= 0.8 &&
                    (it.accelerationRatio >= 1.30 || (poolDynamics.firstOrNull { d -> d.vehicle == it.vehicle }?.oddsCompressionRatio ?: 1.0) >= 1.08)
            }
            .maxByOrNull { it.second10sSpeedMPerSec * it.accelerationRatio }
            ?.vehicle

        val earlyTrapVehicle = vehicleFlows
            .firstOrNull {
                val earlyMajorityShare = if (first10Total > 0.0) (it.first10sDiamondsM / first10Total) >= 0.55 else false
                hasMultiSecond &&
                    (it.finalSharePct >= 48.0 || (it.vehicle == dominantVehicle && earlyMajorityShare)) &&
                    it.first10sDiamondsM >= it.finalTotalDiamondsM * 0.62 &&
                    second10DurSec >= 2.0 &&
                    it.accelerationRatio <= 0.62
            }
            ?.vehicle

        val howTotalFormed = buildString {
            if (!hasMultiSecond) {
                append("বর্তমান মোট ডায়মন্ড ${fmt2(endTotalPoolM)}M")
                dominantVehicle?.let { dom ->
                    val sh = vehicleFlows.first { it.vehicle == dom }.finalSharePct
                    append(" (${dom.label}-এ ${fmt0(sh)}%)।")
                }
                append(" সময়ের ধারাবাহিক প্রবাহ ধরতে ওভারলে বা ম্যানুয়াল ১০সে./২০সে. টাইমলাইন ব্যবহার করুন।")
            } else {
                append("প্রথম ১০সে.: ${fmt2(first10Total)}M (${fmt0(first10SharePct)}%, ${fmt2(spd10Total)} M/s)")
                if (second10DurSec > 0.0) {
                    append(" → পরের ১০সে.: +${fmt2(second10Total)}M (${fmt0(second10SharePct)}%, ${fmt2(spd20Total)} M/s)")
                }
                if (lateEndDurSec > 0.0 && lateEndTotal > 0.01) {
                    append(" → শেষ অংশ (${fmt0(rawElapsedSec)}s): +${fmt2(lateEndTotal)}M (${fmt0(lateSharePct)}%)")
                }
                append(" = মোট ${fmt2(endTotalPoolM)}M (গড় ${fmt2(overallSpdTotal)} M/s, পিক ${fmt2(peakBurstSpeed)} M/s)।")
            }
        }

        val crowdFavForPrev = dominantVehicle
        val prevComp = buildPreviousComparison(
            endTotalPoolM = endTotalPoolM,
            overallSpeedMPerSec = overallSpdTotal,
            hasMultiSecond = hasMultiSecond,
            knownTrack = knownTrack,
            history = history,
            currentCrowdFav = crowdFavForPrev
        )

        return BettingTimelineReport(
            elapsedSeconds = rawElapsedSec,
            countdownSecondsRemaining = countdownRem,
            first10sTotalM = first10Total,
            second10sTotalM = second10Total,
            lateEndTotalM = lateEndTotal,
            endTotalPoolM = endTotalPoolM,
            first10sShareOfFinalPct = first10SharePct,
            second10sShareOfFinalPct = second10SharePct,
            lateEndShareOfFinalPct = lateSharePct,
            first10sSpeedMPerSec = spd10Total,
            second10sSpeedMPerSec = spd20Total,
            overallSpeedMPerSec = overallSpdTotal,
            peakBurstSpeedMPerSec = peakBurstSpeed,
            reportedBettors = reportedBettors,
            velocityTrendLabel = velocityTrendLabel,
            dominantFlowVehicle = dominantVehicle,
            smartMoneyFlowVehicle = smartMoneyVehicle,
            earlyTrapVehicle = earlyTrapVehicle,
            howTotalFormedSummary = howTotalFormed,
            perVehicleFlows = vehicleFlows,
            previousComparison = prevComp,
            sampleCount = effectiveSamples.size,
            hasMultiSecondSamples = hasMultiSecond
        )
    }

    private fun interpolatePoolAt(
        sortedSamples: List<BettingPoolSample>,
        vehicle: Vehicle,
        targetTimeMillis: Long
    ): Double {
        if (sortedSamples.isEmpty()) return 0.0
        if (targetTimeMillis <= sortedSamples.first().timestampMillis) {
            return sortedSamples.first().poolsMillions[vehicle] ?: 0.0
        }
        if (targetTimeMillis >= sortedSamples.last().timestampMillis) {
            return sortedSamples.last().poolsMillions[vehicle] ?: 0.0
        }
        for (i in 1 until sortedSamples.size) {
            val prev = sortedSamples[i - 1]
            val curr = sortedSamples[i]
            if (targetTimeMillis <= curr.timestampMillis) {
                val p0 = prev.poolsMillions[vehicle] ?: 0.0
                val p1 = curr.poolsMillions[vehicle] ?: p0
                val dt = (curr.timestampMillis - prev.timestampMillis).coerceAtLeast(1L)
                val alpha = ((targetTimeMillis - prev.timestampMillis).toDouble() / dt).coerceIn(0.0, 1.0)
                return (p0 + (p1 - p0) * alpha).coerceAtLeast(0.0)
            }
        }
        return sortedSamples.last().poolsMillions[vehicle] ?: 0.0
    }

    private fun buildPreviousComparison(
        endTotalPoolM: Double,
        overallSpeedMPerSec: Double,
        hasMultiSecond: Boolean,
        knownTrack: TrackType?,
        history: List<RoundHistoryEntry>,
        currentCrowdFav: Vehicle? = null
    ): PreviousRoundComparison? {
        if (history.isEmpty()) return null
        val sortedDesc = history.sortedByDescending { it.timestampMillis }
        val last = sortedDesc.first()

        val lastPool = last.totalPoolMillions?.takeIf { it > 0.0 }
        val lastSpeed = last.bettingSpeedMPerSec?.takeIf { it > 0.0 }

        val poolSamples = sortedDesc.mapNotNull { it.totalPoolMillions?.takeIf { p -> p > 0.0 } }
        val avgPool = if (poolSamples.isNotEmpty()) poolSamples.average() else null

        val speedSamples = sortedDesc.mapNotNull { it.bettingSpeedMPerSec?.takeIf { s -> s > 0.0 } }
        val avgSpeed = if (speedSamples.isNotEmpty()) speedSamples.average() else null

        val poolVsLastDelta = if (lastPool != null && lastPool > 0.0 && endTotalPoolM > 0.0) {
            ((endTotalPoolM - lastPool) / lastPool) * 100.0
        } else {
            null
        }
        val poolVsAvgDelta = if (avgPool != null && avgPool > 0.0 && endTotalPoolM > 0.0) {
            ((endTotalPoolM - avgPool) / avgPool) * 100.0
        } else {
            null
        }
        val speedVsLastDelta = if (hasMultiSecond && lastSpeed != null && lastSpeed > 0.0 && overallSpeedMPerSec > 0.0) {
            ((overallSpeedMPerSec - lastSpeed) / lastSpeed) * 100.0
        } else {
            null
        }

        val lastCrowdFavWon = last.crowdFavorite?.let { it == last.actualWinner }
        val sameTrackCrowdRounds = if (knownTrack != null && knownTrack != TrackType.UNKNOWN) {
            sortedDesc.filter { it.primaryVisibleTrack == knownTrack && it.crowdFavorite != null }
        } else {
            emptyList()
        }
        val sameTrackFavWinPct = if (sameTrackCrowdRounds.isNotEmpty()) {
            (sameTrackCrowdRounds.count { it.crowdFavorite == it.actualWinner } * 100.0) / sameTrackCrowdRounds.size
        } else {
            null
        }

        val summary = buildString {
            append("আগের রাউন্ড (${last.primaryVisibleTrack.label}): জয়ী ${last.actualWinner.label}")
            last.crowdFavorite?.let { fav ->
                append(if (fav == last.actualWinner) " [ক্রাউড ফেভ জিতেছে]" else " [ক্রাউড ${fav.label} ট্র্যাপে হেরেছে]")
            }
            if (lastPool != null) {
                append(" • আগের পুল ${fmt1(lastPool)}M")
                poolVsLastDelta?.let { d ->
                    val sign = if (d >= 0.0) "+" else ""
                    append(" (এবার ${sign}${fmt0(d)}%)")
                }
            }
            if (speedVsLastDelta != null) {
                val sign = if (speedVsLastDelta >= 0.0) "+" else ""
                append(", গতি ${sign}${fmt0(speedVsLastDelta)}%")
            }
            if (sameTrackFavWinPct != null && sameTrackCrowdRounds.size >= 2) {
                append(" • ${knownTrack?.label}-এ ক্রাউড জয় ${fmt0(sameTrackFavWinPct)}%")
            }
            if (currentCrowdFav != null && currentCrowdFav == last.crowdFavorite && lastCrowdFavWon == false) {
                append(" — সতর্কতা: আগের বেটেও একই গাড়িতে ভিড় করে হেরেছে")
            }
        }

        return PreviousRoundComparison(
            previousRoundCount = sortedDesc.size,
            lastRoundTrack = last.primaryVisibleTrack,
            lastRoundWinner = last.actualWinner,
            lastRoundCrowdFav = last.crowdFavorite,
            lastRoundTotalPoolM = lastPool,
            lastRoundFirst10sM = last.first10sPoolMillions,
            lastRoundSecond10sM = last.second10sPoolMillions,
            lastRoundSpeedMPerSec = lastSpeed,
            lastRoundCrowdFavWon = lastCrowdFavWon,
            avgPreviousTotalPoolM = avgPool,
            avgPreviousSpeedMPerSec = avgSpeed,
            poolVsLastRoundPctDelta = poolVsLastDelta,
            poolVsAvgPctDelta = poolVsAvgDelta,
            speedVsLastRoundPctDelta = speedVsLastDelta,
            sameTrackCrowdFavWinRatePct = sameTrackFavWinPct,
            comparisonSummary = summary
        )
    }

    private fun fmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
