package com.raceiq.pro.engine

import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * প্রফেশনাল মন্টে কার্লো + পার্সেন্টেজ-ওয়েটেড + সেলফ-লার্নিং প্রেডিকশন ইঞ্জিন
 */
class RaceIQEngine(
    private val random: Random = Random.Default,
    initialSnapshot: EngineSnapshot = EngineSnapshot()
) {
    private val lock = Any()

    // সেলফ-লার্নিং ট্রানজিশন কাউন্টার: (দৃশ্যমান ট্র্যাক) -> (লুকানো ট্র্যাক -> ফ্রিকোয়েন্সি)
    private val transitionCounts: MutableMap<TrackType, MutableMap<TrackType, Int>> = mutableMapOf()
    private var speedWeight: Double = initialSnapshot.speedWeight.coerceIn(MIN_SPEED_WEIGHT, MAX_SPEED_WEIGHT)
    private var oddsWeight: Double = 1.0 - speedWeight
    private var speedMode: SpeedAggregationMode = initialSnapshot.speedMode
    private var roundsTrained: Int = initialSnapshot.roundsTrained.coerceAtLeast(0)
    private var correctPredictions: Int = initialSnapshot.correctPredictions.coerceAtLeast(0)

    init {
        restore(initialSnapshot)
    }

    fun setSpeedAggregationMode(mode: SpeedAggregationMode) {
        synchronized(lock) {
            speedMode = mode
        }
    }

    fun getSpeedAggregationMode(): SpeedAggregationMode = synchronized(lock) { speedMode }

    fun snapshot(): EngineSnapshot = synchronized(lock) {
        EngineSnapshot(
            transitionCounts = transitionCounts.mapValues { (_, counts) -> counts.toMap() },
            speedWeight = speedWeight,
            oddsWeight = oddsWeight,
            speedMode = speedMode,
            roundsTrained = roundsTrained,
            correctPredictions = correctPredictions
        )
    }

    fun restore(snapshot: EngineSnapshot) {
        synchronized(lock) {
            transitionCounts.clear()
            snapshot.transitionCounts.forEach { (visible, hiddenMap) ->
                if (visible != TrackType.UNKNOWN) {
                    val cleaned = hiddenMap
                        .filterKeys { it != TrackType.UNKNOWN }
                        .filterValues { it > 0 }
                        .toMutableMap()
                    if (cleaned.isNotEmpty()) {
                        transitionCounts[visible] = cleaned
                    }
                }
            }
            speedWeight = snapshot.speedWeight.coerceIn(MIN_SPEED_WEIGHT, MAX_SPEED_WEIGHT)
            oddsWeight = 1.0 - speedWeight
            speedMode = snapshot.speedMode
            roundsTrained = snapshot.roundsTrained.coerceAtLeast(0)
            correctPredictions = snapshot.correctPredictions.coerceAtLeast(0)
        }
    }

    fun reset() {
        synchronized(lock) {
            transitionCounts.clear()
            speedWeight = DEFAULT_SPEED_WEIGHT
            oddsWeight = 1.0 - DEFAULT_SPEED_WEIGHT
            roundsTrained = 0
            correctPredictions = 0
        }
    }

    fun trainRound(
        visibleTrack: TrackType,
        actualHiddenSegments: Map<TrackType, Double>,
        predictedWinner: Vehicle?,
        actualWinner: Vehicle
    ) {
        actualHiddenSegments.forEach { (_, pct) ->
            require(pct.isFinite() && pct >= 0.0 && pct <= 1.001) {
                "Hidden segment fraction must be in 0.0..1.0, got $pct"
            }
        }

        synchronized(lock) {
            if (visibleTrack != TrackType.UNKNOWN) {
                val bucket = transitionCounts.getOrPut(visibleTrack) { mutableMapOf() }
                actualHiddenSegments.forEach { (track, pct) ->
                    if (track != TrackType.UNKNOWN && pct >= 0.05) {
                        val delta = (pct * 100.0).toInt().coerceIn(1, 100)
                        bucket[track] = (bucket[track] ?: 0) + delta
                    }
                }
                val totalBucketWeight = bucket.values.sum()
                if (totalBucketWeight > MAX_BUCKET_WEIGHT) {
                    bucket.keys.toList().forEach { key ->
                        val scaled = ((bucket[key] ?: 0) / 2).coerceAtLeast(1)
                        bucket[key] = scaled
                    }
                }
            }

            roundsTrained += 1
            // অনলাইন ওয়েট অ্যাডজাস্টমেন্ট
            if (predictedWinner != null) {
                if (predictedWinner == actualWinner) {
                    correctPredictions += 1
                    speedWeight = (speedWeight + CORRECT_SPEED_STEP).coerceIn(MIN_SPEED_WEIGHT, MAX_SPEED_WEIGHT)
                } else {
                    speedWeight = (speedWeight - WRONG_SPEED_STEP).coerceIn(MIN_SPEED_WEIGHT, MAX_SPEED_WEIGHT)
                }
                oddsWeight = 1.0 - speedWeight
            }
        }
    }

    fun predict(
        entries: List<RaceEntry>,
        visibleSegments: Map<TrackType, Double>,
        simulations: Int = 1000
    ): PredictionResult {
        require(entries.size == 3) { "Exactly 3 vehicles are required." }
        require(entries.map { it.vehicle }.distinct().size == 3) {
            "All 3 competing vehicles must be distinct."
        }
        require(simulations > 0) { "Simulations count must be positive." }

        visibleSegments.forEach { (track, pct) ->
            require(pct.isFinite() && pct >= 0.0) {
                "Segment percentage for ${track.label} must be finite and non-negative, got $pct"
            }
        }

        val rawKnownTracks = visibleSegments
            .filterKeys { it != TrackType.UNKNOWN }
            .filterValues { it > 0.0 }
        val knownSum = rawKnownTracks.values.sum()
        require(knownSum <= 1.001) {
            "Visible track segments sum to $knownSum, expected <= 1.0"
        }

        val knownTracks = if (knownSum > 1.0) {
            rawKnownTracks.mapValues { (_, pct) -> pct / knownSum }
        } else {
            rawKnownTracks
        }
        val normalizedKnownSum = knownTracks.values.sum().coerceIn(0.0, 1.0)
        val unknownPct = (1.0 - normalizedKnownSum).coerceIn(0.0, 1.0)
        val primaryVisible = knownTracks.maxByOrNull { it.value }?.key

        val state = snapshot()
        val allKnownTypes = TrackType.knownTypes
        val winCounts = entries.associate { it.vehicle to 0 }.toMutableMap()
        val speedSums = entries.associate { it.vehicle to 0.0 }.toMutableMap()

        repeat(simulations) {
            // লুকানো (%) অংশের জন্য হিস্ট্রি-ভিত্তিক স্যাম্পলিং
            val hiddenTrack = if (unknownPct > 0.005) {
                sampleHiddenTrack(primaryVisible, allKnownTypes, state.transitionCounts)
            } else {
                primaryVisible ?: TrackType.HIGHWAY
            }

            var bestVehicle = entries.first().vehicle
            var bestSpeed = -1.0
            var tieCount = 0

            for (entry in entries) {
                val baseSpeed = computeEffectiveSpeed(
                    vehicle = entry.vehicle,
                    knownTracks = knownTracks,
                    unknownPct = unknownPct,
                    hiddenTrack = hiddenTrack,
                    mode = state.speedMode
                )
                // সামান্য ফিজিক্স নয়েজ (রিয়াল-টাইম রেস ভ্যারিয়েন্স)
                val effSpeed = baseSpeed * (0.985 + random.nextDouble() * 0.03)

                speedSums[entry.vehicle] = (speedSums[entry.vehicle] ?: 0.0) + effSpeed
                if (effSpeed > bestSpeed + 1e-9) {
                    bestSpeed = effSpeed
                    bestVehicle = entry.vehicle
                    tieCount = 1
                } else if (abs(effSpeed - bestSpeed) <= 1e-9) {
                    tieCount += 1
                    if (random.nextInt(tieCount) == 0) {
                        bestVehicle = entry.vehicle
                    }
                }
            }
            winCounts[bestVehicle] = (winCounts[bestVehicle] ?: 0) + 1
        }

        val impliedProbsByVehicle = computeImpliedMarketProbs(entries)
        val hasMarketSignals = impliedProbsByVehicle.size == entries.size

        val rawPredictions = entries.map { entry ->
            val avgSpeed = (speedSums[entry.vehicle] ?: 0.0) / simulations
            val mathProb = (winCounts[entry.vehicle] ?: 0).toDouble() / simulations
            val impliedProb = impliedProbsByVehicle[entry.vehicle]
            val blendedProb = if (hasMarketSignals && impliedProb != null) {
                state.speedWeight * mathProb + state.oddsWeight * impliedProb
            } else {
                mathProb
            }
            TempCarScore(
                entry = entry,
                avgSpeed = avgSpeed,
                mathProb = mathProb,
                impliedProb = impliedProb,
                blendedProb = blendedProb
            )
        }

        val blendedTotal = rawPredictions.sumOf { it.blendedProb }.takeIf { it > 0.0 } ?: 1.0
        val ranked = rawPredictions.map { item ->
            val finalPct = (item.blendedProb / blendedTotal) * 100.0
            val mathPct = item.mathProb * 100.0
            val impliedPct = item.impliedProb?.times(100.0)
            val edgePct = impliedPct?.let { mathPct - it }
            CarPrediction(
                vehicle = item.entry.vehicle,
                expectedSpeed = item.avgSpeed,
                winProbabilityPct = finalPct,
                mathWinProbabilityPct = mathPct,
                impliedOddsPct = impliedPct,
                valueEdgePct = edgePct,
                odds = item.entry.odds,
                poolMillions = item.entry.poolMillions
            )
        }.sortedWith(
            compareByDescending<CarPrediction> { it.winProbabilityPct }
                .thenByDescending { it.mathWinProbabilityPct }
                .thenByDescending { it.expectedSpeed }
        )

        val mathRanked = ranked.sortedByDescending { it.mathWinProbabilityPct }
        val mathLeader = mathRanked[0].vehicle
        val mathMargin = abs(mathRanked[0].mathWinProbabilityPct - mathRanked[1].mathWinProbabilityPct)

        val top = ranked[0]
        val second = ranked[1]
        val margin = abs(top.winProbabilityPct - second.winProbabilityPct)

        val crowdFavorite = findCrowdFavorite(entries)

        val (verdict, pick, reason) = when {
            margin < SKIP_MARGIN_THRESHOLD_PCT -> Triple(
                VerdictType.SKIP,
                null,
                "ব্যবধান খুব কম (${formatPct(margin)}%) — ঝুঁকি এড়িয়ে যান"
            )
            crowdFavorite != null && crowdFavorite != mathLeader -> Triple(
                VerdictType.UPSET_ALERT,
                top.vehicle,
                if (top.vehicle == mathLeader) {
                    "ম্যাথ এগিয়ে রাখছে ${mathLeader.label}, কিন্তু ক্রাউড ${crowdFavorite.label}-এ (লিড ${formatPct(margin)}%)"
                } else {
                    "অডসের চাপে ${top.vehicle.label} এগিয়ে, কিন্তু স্পিড ম্যাথে এগিয়ে ${mathLeader.label} (লিড ${formatPct(margin)}%)"
                }
            )
            crowdFavorite != null -> Triple(
                VerdictType.HIGH_CONFIDENCE,
                top.vehicle,
                "স্পিড ম্যাথ ও অডস দুটোই ${top.vehicle.label}-এর পক্ষে (${formatPct(margin)}% লিড)"
            )
            else -> Triple(
                VerdictType.HIGH_CONFIDENCE,
                top.vehicle,
                "স্পিড ম্যাথ অনুযায়ী ${top.vehicle.label} স্পষ্ট এগিয়ে (${formatPct(margin)}% লিড)"
            )
        }

        return PredictionResult(
            verdict = verdict,
            primaryPick = pick,
            mathLeader = mathLeader,
            confidenceMarginPct = margin,
            mathMarginPct = mathMargin,
            unknownTrackPct = unknownPct * 100.0,
            usedSpeedWeight = if (hasMarketSignals) state.speedWeight else 1.0,
            usedOddsWeight = if (hasMarketSignals) state.oddsWeight else 0.0,
            reason = reason,
            rankedCars = ranked
        )
    }

    private fun computeEffectiveSpeed(
        vehicle: Vehicle,
        knownTracks: Map<TrackType, Double>,
        unknownPct: Double,
        hiddenTrack: TrackType,
        mode: SpeedAggregationMode
    ): Double {
        return when (mode) {
            SpeedAggregationMode.HARMONIC_DISTANCE -> {
                var totalWeight = 0.0
                var totalTime = 0.0
                for ((t, pct) in knownTracks) {
                    val spd = SpeedMatrix.getSpeed(t, vehicle).coerceAtLeast(1.0)
                    totalWeight += pct
                    totalTime += pct / spd
                }
                if (unknownPct > 0.005) {
                    val spd = SpeedMatrix.getSpeed(hiddenTrack, vehicle).coerceAtLeast(1.0)
                    totalWeight += unknownPct
                    totalTime += unknownPct / spd
                }
                if (totalTime > 0.0 && totalWeight > 0.0) totalWeight / totalTime else 80.0
            }
            SpeedAggregationMode.ARITHMETIC_WEIGHTED -> {
                var effSpeed = 0.0
                for ((t, pct) in knownTracks) {
                    effSpeed += pct * SpeedMatrix.getSpeed(t, vehicle)
                }
                if (unknownPct > 0.005) {
                    effSpeed += unknownPct * SpeedMatrix.getSpeed(hiddenTrack, vehicle)
                }
                effSpeed
            }
        }
    }

    private fun computeImpliedMarketProbs(entries: List<RaceEntry>): Map<Vehicle, Double> {
        val validOdds = entries.mapNotNull { entry ->
            val o = entry.odds
            if (o != null && o.isFinite() && o > 0.0) entry.vehicle to (1.0 / o) else null
        }
        if (validOdds.size == entries.size) {
            val sum = validOdds.sumOf { it.second }
            if (sum > 0.0) return validOdds.associate { it.first to (it.second / sum) }
        }

        val validPools = entries.mapNotNull { entry ->
            val p = entry.poolMillions
            if (p != null && p.isFinite() && p > 0.0) entry.vehicle to p else null
        }
        if (validPools.size == entries.size) {
            val sum = validPools.sumOf { it.second }
            if (sum > 0.0) return validPools.associate { it.first to (it.second / sum) }
        }
        return emptyMap()
    }

    private fun findCrowdFavorite(entries: List<RaceEntry>): Vehicle? {
        val validOdds = entries.filter { it.odds != null && it.odds.isFinite() && it.odds > 0.0 }
        if (validOdds.isNotEmpty()) {
            val minOdds = validOdds.minOf { it.odds!! }
            val leaders = validOdds.filter { abs(it.odds!! - minOdds) < 1e-6 }
            if (leaders.size == 1) return leaders.first().vehicle
            // অডস সমান হলে পুল দেখে নির্ণয়
            return leaders.maxByOrNull { it.poolMillions ?: 0.0 }?.vehicle
        }
        val validPools = entries.filter { it.poolMillions != null && it.poolMillions.isFinite() && it.poolMillions > 0.0 }
        if (validPools.isNotEmpty()) {
            val maxPool = validPools.maxOf { it.poolMillions!! }
            val leaders = validPools.filter { abs(it.poolMillions!! - maxPool) < 1e-6 }
            if (leaders.size == 1) return leaders.first().vehicle
        }
        return null
    }

    private fun sampleHiddenTrack(
        visible: TrackType?,
        allTypes: List<TrackType>,
        countsSnapshot: Map<TrackType, Map<TrackType, Int>>
    ): TrackType {
        val weights = if (visible != null) countsSnapshot[visible] else null
        if (weights.isNullOrEmpty()) return allTypes[random.nextInt(allTypes.size)]
        val total = weights.values.sum()
        if (total <= 0) return allTypes[random.nextInt(allTypes.size)]
        var pick = random.nextInt(total)
        for ((track, w) in weights) {
            pick -= w
            if (pick < 0) return track
        }
        return allTypes[random.nextInt(allTypes.size)]
    }

    private fun formatPct(value: Double): String = String.format(Locale.US, "%.1f", value)

    private data class TempCarScore(
        val entry: RaceEntry,
        val avgSpeed: Double,
        val mathProb: Double,
        val impliedProb: Double?,
        val blendedProb: Double
    )

    companion object {
        const val DEFAULT_SPEED_WEIGHT = 0.75
        const val MIN_SPEED_WEIGHT = 0.55
        const val MAX_SPEED_WEIGHT = 0.90
        private const val WRONG_SPEED_STEP = 0.01
        private const val CORRECT_SPEED_STEP = 0.005
        private const val SKIP_MARGIN_THRESHOLD_PCT = 10.0
        private const val MAX_BUCKET_WEIGHT = 10_000
    }
}
