package com.raceiq.pro.engine

import com.raceiq.pro.intelligence.BettingTimelineAnalyzer
import com.raceiq.pro.intelligence.GamePsychologyAnalyzer
import com.raceiq.pro.intelligence.StrategyPatternMiner
import com.raceiq.pro.intelligence.SupremeJudgeArbiter
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * প্রফেশনাল Chamet Race ৩-স্লট মন্টে কার্লো + পার্সেন্টেজ-ওয়েটেড + সেলফ-লার্নিং প্রেডিকশন ইঞ্জিন
 */
class RaceIQEngine(
    private val random: Random = Random.Default,
    initialSnapshot: EngineSnapshot = EngineSnapshot()
) {
    private val lock = Any()

    // সেলফ-লার্নিং ট্রানজিশন কাউন্টার: (দৃশ্যমান ট্র্যাক) -> (লুকানো ট্র্যাক -> ফ্রিকোয়েন্সি)
    private val transitionCounts: MutableMap<TrackType, MutableMap<TrackType, Int>> = mutableMapOf()
    private val slotTrackCounts: MutableMap<TrackSlot, MutableMap<TrackType, Int>> = mutableMapOf()
    private val slotPctSums: MutableMap<TrackSlot, Double> = mutableMapOf()
    private val slotPctCounts: MutableMap<TrackSlot, Int> = mutableMapOf()
    private val trackPctSums: MutableMap<TrackType, Double> = mutableMapOf()
    private val trackPctCounts: MutableMap<TrackType, Int> = mutableMapOf()
    private val nextRaceTransitions: MutableMap<TrackType, MutableMap<TrackType, Int>> = mutableMapOf()
    private var lastObservedDominantTrack: TrackType? = initialSnapshot.lastObservedDominantTrack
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
            correctPredictions = correctPredictions,
            slotTrackCounts = slotTrackCounts.mapValues { (_, counts) -> counts.toMap() },
            slotPctSums = slotPctSums.toMap(),
            slotPctCounts = slotPctCounts.toMap(),
            trackPctSums = trackPctSums.toMap(),
            trackPctCounts = trackPctCounts.toMap(),
            nextRaceTransitions = nextRaceTransitions.mapValues { (_, counts) -> counts.toMap() },
            lastObservedDominantTrack = lastObservedDominantTrack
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
            slotTrackCounts.clear()
            snapshot.slotTrackCounts.forEach { (slot, map) ->
                val cleaned = map.filterKeys { it != TrackType.UNKNOWN }.filterValues { it > 0 }.toMutableMap()
                if (cleaned.isNotEmpty()) slotTrackCounts[slot] = cleaned
            }
            slotPctSums.clear()
            slotPctCounts.clear()
            snapshot.slotPctSums.forEach { (slot, sum) ->
                val cnt = snapshot.slotPctCounts[slot] ?: 0
                if (sum >= 0.0 && cnt > 0) {
                    slotPctSums[slot] = sum
                    slotPctCounts[slot] = cnt
                }
            }
            trackPctSums.clear()
            trackPctCounts.clear()
            snapshot.trackPctSums.forEach { (track, sum) ->
                val cnt = snapshot.trackPctCounts[track] ?: 0
                if (track != TrackType.UNKNOWN && sum >= 0.0 && cnt > 0) {
                    trackPctSums[track] = sum
                    trackPctCounts[track] = cnt
                }
            }
            nextRaceTransitions.clear()
            snapshot.nextRaceTransitions.forEach { (prevTrack, map) ->
                if (prevTrack != TrackType.UNKNOWN) {
                    val cleaned = map.filterKeys { it != TrackType.UNKNOWN }.filterValues { it > 0 }.toMutableMap()
                    if (cleaned.isNotEmpty()) nextRaceTransitions[prevTrack] = cleaned
                }
            }
            lastObservedDominantTrack = snapshot.lastObservedDominantTrack?.takeIf { it != TrackType.UNKNOWN }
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
            slotTrackCounts.clear()
            slotPctSums.clear()
            slotPctCounts.clear()
            trackPctSums.clear()
            trackPctCounts.clear()
            nextRaceTransitions.clear()
            lastObservedDominantTrack = null
            speedWeight = DEFAULT_SPEED_WEIGHT
            oddsWeight = 1.0 - DEFAULT_SPEED_WEIGHT
            roundsTrained = 0
            correctPredictions = 0
        }
    }

    /**
     * Chamet Race ৩-স্লট রাউন্ড শেষে ২টি লুকানো ট্র্যাক ও জয়ী গাড়ি থেকে ইঞ্জিনকে শেখায়
     */
    fun trainChametRound(
        knownTrack: TrackType,
        hiddenTrack1: TrackType?,
        hiddenTrack2: TrackType?,
        predictedWinner: Vehicle?,
        actualWinner: Vehicle
    ) {
        val hiddenMap = mutableMapOf<TrackType, Double>()
        val validHidden = listOfNotNull(hiddenTrack1, hiddenTrack2).filter { it != TrackType.UNKNOWN }
        if (validHidden.size == 2) {
            hiddenMap[validHidden[0]] = (hiddenMap[validHidden[0]] ?: 0.0) + 0.40
            hiddenMap[validHidden[1]] = (hiddenMap[validHidden[1]] ?: 0.0) + 0.40
        } else if (validHidden.size == 1) {
            hiddenMap[validHidden[0]] = 0.80
        }
        trainRound(
            visibleTrack = knownTrack,
            actualHiddenSegments = hiddenMap,
            predictedWinner = predictedWinner,
            actualWinner = actualWinner
        )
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

    /**
     * চলমান রেসে ট্রানজিশন ডাবল-কাউন্ট না করে শুধুমাত্র বিজয়ী ও অ্যাকিউরেসি আপডেট করে।
     */
    fun trainOutcomeOnly(
        predictedWinner: Vehicle?,
        actualWinner: Vehicle
    ) {
        synchronized(lock) {
            roundsTrained += 1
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

    /**
     * চলমান রেসে বাস্তব ৩-সেগমেন্ট রোড টাইপ ও প্রকৃত % থেকে স্লট প্রোফাইল ও পরবর্তী রেসের পূর্বাভাস শেখে।
     */
    fun observeOngoingRoadLayout(
        knownTrack: TrackType?,
        knownSlot: TrackSlot?,
        observedSegments: List<AnalyzedRoadSegment>
    ) {
        val valid = observedSegments.filter { it.trackType != TrackType.UNKNOWN && it.percentage > 0.0 }
        if (valid.isEmpty()) return
        val totalPct = valid.sumOf { it.percentage }.takeIf { it > 0.0 } ?: return
        val normalized = valid.map { it.copy(percentage = (it.percentage / totalPct) * 100.0) }

        val slotMapped: List<Pair<TrackSlot, AnalyzedRoadSegment>> = when {
            normalized.size >= 3 -> listOf(
                TrackSlot.LEFT to normalized[0],
                TrackSlot.MIDDLE to normalized[1],
                TrackSlot.RIGHT to normalized[2]
            )
            normalized.size == 2 -> {
                val first = normalized[0]
                val second = normalized[1]
                if (first.percentage >= 50.0) {
                    val half = first.percentage / 2.0
                    listOf(
                        TrackSlot.LEFT to first.copy(percentage = half),
                        TrackSlot.MIDDLE to first.copy(percentage = half),
                        TrackSlot.RIGHT to second
                    )
                } else {
                    val half = second.percentage / 2.0
                    listOf(
                        TrackSlot.LEFT to first,
                        TrackSlot.MIDDLE to second.copy(percentage = half),
                        TrackSlot.RIGHT to second.copy(percentage = half)
                    )
                }
            }
            else -> {
                val single = normalized.first()
                val third = single.percentage / 3.0
                TrackSlot.entries.map { it to single.copy(percentage = third) }
            }
        }

        synchronized(lock) {
            slotMapped.forEach { (slot, seg) ->
                val weight = seg.percentage.toInt().coerceIn(1, 100)
                val sBucket = slotTrackCounts.getOrPut(slot) { mutableMapOf() }
                sBucket[seg.trackType] = (sBucket[seg.trackType] ?: 0) + weight
                trimBucketIfNeeded(sBucket)

                slotPctSums[slot] = (slotPctSums[slot] ?: 0.0) + seg.percentage
                slotPctCounts[slot] = (slotPctCounts[slot] ?: 0) + 1
            }

            normalized.forEach { seg ->
                trackPctSums[seg.trackType] = (trackPctSums[seg.trackType] ?: 0.0) + seg.percentage
                trackPctCounts[seg.trackType] = (trackPctCounts[seg.trackType] ?: 0) + 1
            }

            val anchorTrack = knownTrack?.takeIf { it != TrackType.UNKNOWN }
            if (anchorTrack != null) {
                val hiddenPairs = slotMapped.filterNot { (slot, seg) ->
                    knownSlot != null && slot == knownSlot && seg.trackType == anchorTrack
                }
                val sourcePairs = if (hiddenPairs.isEmpty()) slotMapped else hiddenPairs
                val tBucket = transitionCounts.getOrPut(anchorTrack) { mutableMapOf() }
                sourcePairs.forEach { (_, seg) ->
                    val delta = seg.percentage.toInt().coerceIn(1, 100)
                    tBucket[seg.trackType] = (tBucket[seg.trackType] ?: 0) + delta
                }
                trimBucketIfNeeded(tBucket)
            }

            val prevDominant = lastObservedDominantTrack
            if (prevDominant != null && prevDominant != TrackType.UNKNOWN) {
                val nBucket = nextRaceTransitions.getOrPut(prevDominant) { mutableMapOf() }
                normalized.forEach { seg ->
                    val delta = seg.percentage.toInt().coerceIn(1, 100)
                    nBucket[seg.trackType] = (nBucket[seg.trackType] ?: 0) + delta
                }
                trimBucketIfNeeded(nBucket)
            }

            lastObservedDominantTrack = normalized
                .groupBy { it.trackType }
                .mapValues { (_, list) -> list.sumOf { it.percentage } }
                .maxByOrNull { it.value }
                ?.key
        }
    }

    /**
     * দৃশ্যমান রোড (থাকলে) ও সংগৃহীত ঐতিহাসিক ডেটা ব্যবহার করে আসন্ন ??? স্লট এবং পরবর্তী রেসের
     * রোড টাইপ ও প্রতিটি সেগমেন্টের সম্ভাব্য % পূর্বাভাস দেয়।
     */
    fun predictUpcomingRoads(
        knownTrack: TrackType? = null,
        knownSlot: TrackSlot? = null
    ): UpcomingRoadPrediction {
        val state = snapshot()
        val allTypes = TrackType.knownTypes
        val anchorKnown = knownTrack?.takeIf { it != TrackType.UNKNOWN }
        val prevDom = state.lastObservedDominantTrack?.takeIf { it != TrackType.UNKNOWN }

        val condMap = anchorKnown?.let { state.transitionCounts[it] }.orEmpty()
        val condTotal = condMap.values.sum().toDouble()
        val nextMap = prevDom?.let { state.nextRaceTransitions[it] }.orEmpty()
        val nextTotal = nextMap.values.sum().toDouble()

        val rawSlots = TrackSlot.entries.map { slot ->
            if (anchorKnown != null && knownSlot != null && slot == knownSlot) {
                val exp = estimateExpectedSlotTrackPct(anchorKnown, slot, state)
                val spread = if ((state.slotPctCounts[slot] ?: 0) >= 4) 8.0 else 12.0
                SlotRoadPrediction(
                    slot = slot,
                    isKnown = true,
                    primaryTrack = anchorKnown,
                    expectedPct = exp,
                    pctRangeMin = (exp - spread).coerceAtLeast(10.0),
                    pctRangeMax = (exp + spread).coerceAtMost(75.0),
                    candidates = listOf(
                        RoadTypeCandidate(
                            trackType = anchorKnown,
                            probabilityPct = 100.0,
                            expectedPctIfSelected = exp
                        )
                    )
                )
            } else {
                val slotMap = state.slotTrackCounts[slot].orEmpty()
                val slotTotal = slotMap.values.sum().toDouble()
                val scored = allTypes.map { t ->
                    val priorW = 1.0
                    val condW = if (condTotal > 0.0) ((condMap[t] ?: 0) / condTotal) * 6.0 else 0.0
                    val slotW = if (slotTotal > 0.0) ((slotMap[t] ?: 0) / slotTotal) * 4.0 else 0.0
                    val nextW = if (nextTotal > 0.0) ((nextMap[t] ?: 0) / nextTotal) * 3.0 else 0.0
                    t to (priorW + condW + slotW + nextW)
                }
                val scoreSum = scored.sumOf { it.second }.takeIf { it > 0.0 } ?: 1.0
                val candidates = scored.map { (t, w) ->
                    RoadTypeCandidate(
                        trackType = t,
                        probabilityPct = (w / scoreSum) * 100.0,
                        expectedPctIfSelected = estimateExpectedSlotTrackTrackPctRounded(t, slot, state)
                    )
                }.sortedByDescending { it.probabilityPct }.take(3)

                val topTrack = candidates.first().trackType
                val exp = estimateExpectedSlotTrackPct(topTrack, slot, state)
                val spread = if ((state.slotPctCounts[slot] ?: 0) >= 4) 9.0 else 14.0
                SlotRoadPrediction(
                    slot = slot,
                    isKnown = false,
                    primaryTrack = topTrack,
                    expectedPct = exp,
                    pctRangeMin = (exp - spread).coerceAtLeast(10.0),
                    pctRangeMax = (exp + spread).coerceAtMost(75.0),
                    candidates = candidates
                )
            }
        }

        // ৩টি স্লটের প্রত্যাশিত % নরমালাইজ করে ঠিক ১০০.০% করা
        val sumExp = rawSlots.sumOf { it.expectedPct }.takeIf { it > 0.0 } ?: 100.0
        val normalizedSlots = rawSlots.map { s ->
            val normExp = (s.expectedPct / sumExp) * 100.0
            val halfSpan = (s.pctRangeMax - s.pctRangeMin) / 2.0
            s.copy(
                expectedPct = normExp,
                pctRangeMin = (normExp - halfSpan).coerceIn(8.0, 80.0),
                pctRangeMax = (normExp + halfSpan).coerceIn(12.0, 85.0)
            )
        }

        val mix = linkedMapOf<TrackType, Double>()
        normalizedSlots.forEach { s ->
            mix[s.primaryTrack] = (mix[s.primaryTrack] ?: 0.0) + s.expectedPct
        }

        val learnedRounds = maxOf(state.roundsTrained, state.slotPctCounts.values.maxOrNull() ?: 0)
        val confidence = (42.0 + learnedRounds * 3.0 + if (anchorKnown != null) 16.0 else 0.0)
            .coerceIn(40.0, 94.0)

        val summary = normalizedSlots.joinToString(" • ") { s ->
            val slotTag = when (s.slot) {
                TrackSlot.LEFT -> "বাম"
                TrackSlot.MIDDLE -> "মাঝ"
                TrackSlot.RIGHT -> "ডান"
            }
            val pctInt = s.expectedPct.toInt()
            if (s.isKnown) {
                "$slotTag: ${s.primaryTrack.label} ${pctInt}%✓"
            } else {
                "$slotTag: ~${s.primaryTrack.label} ${pctInt}%"
            }
        }

        return UpcomingRoadPrediction(
            basedOnRounds = learnedRounds,
            knownTrack = anchorKnown,
            knownSlot = knownSlot,
            slotPredictions = normalizedSlots,
            dominantPredictedMix = mix,
            summary = summary,
            confidencePct = confidence
        )
    }

    private fun estimateExpectedSlotTrackTrackPctRounded(
        track: TrackType,
        slot: TrackSlot,
        state: EngineSnapshot
    ): Double = estimateExpectedSlotTrackPct(track, slot, state)

    private fun estimateExpectedSlotTrackPct(
        track: TrackType,
        slot: TrackSlot,
        state: EngineSnapshot
    ): Double {
        val defaultSlotPct = when (slot) {
            TrackSlot.LEFT -> 33.0
            TrackSlot.MIDDLE -> 26.0
            TrackSlot.RIGHT -> 41.0
        }
        val slotCnt = state.slotPctCounts[slot] ?: 0
        val slotAvg = if (slotCnt > 0) (state.slotPctSums[slot] ?: 0.0) / slotCnt else defaultSlotPct

        val trackCnt = state.trackPctCounts[track] ?: 0
        val trackAvg = if (trackCnt > 0) (state.trackPctSums[track] ?: 0.0) / trackCnt else defaultSlotPct

        return when {
            slotCnt > 0 && trackCnt > 0 -> (0.55 * slotAvg + 0.45 * trackAvg).coerceIn(10.0, 75.0)
            slotCnt > 0 -> (0.65 * slotAvg + 0.35 * defaultSlotPct).coerceIn(10.0, 75.0)
            trackCnt > 0 -> (0.60 * trackAvg + 0.40 * defaultSlotPct).coerceIn(10.0, 75.0)
            else -> defaultSlotPct
        }
    }

    private fun trimBucketIfNeeded(bucket: MutableMap<TrackType, Int>) {
        val totalBucketWeight = bucket.values.sum()
        if (totalBucketWeight > MAX_BUCKET_WEIGHT) {
            bucket.keys.toList().forEach { key ->
                bucket[key] = ((bucket[key] ?: 0) / 2).coerceAtLeast(1)
            }
        }
    }

    fun mineDiscoveredTechniques(history: List<RoundHistoryEntry>): List<DiscoveredTechnique> {
        val dummyReport = PsychologyReport(
            regimeLabel = "হিস্ট্রি বিশ্লেষণ",
            crowdIrrationalityScore = 0,
            tacticalSummary = ""
        )
        return StrategyPatternMiner.evaluate(
            history = history,
            snapshot = snapshot(),
            entries = emptyList(),
            baseRankedCars = emptyList(),
            knownTrack = null,
            unknownTrackPct = 0.0,
            psychologyReport = dummyReport
        )
    }

    /**
     * Chamet Race-এর বাস্তব ৩-স্লট ট্র্যাক মডেল অনুযায়ী প্রেডিকশন:
     * ১টি দৃশ্যমান স্লট + ২টি স্বাধীন ??? স্লট (লাইভ রোড % শেখা থাকলে স্লট গড় % সমন্বয় করে)
     */
    fun predictChamet3Slot(
        entries: List<RaceEntry>,
        knownTrack: TrackType,
        simulations: Int = 3000,
        minKnownFraction: Double = CHAMET_MIN_KNOWN_FRACTION,
        maxKnownFraction: Double = CHAMET_MAX_KNOWN_FRACTION,
        knownSlot: TrackSlot? = null,
        history: List<RoundHistoryEntry> = emptyList(),
        poolDynamics: List<PoolDynamicsEntry> = emptyList(),
        bettingSamples: List<BettingPoolSample> = emptyList()
    ): PredictionResult {
        validateEntriesAndSimulations(entries, simulations)
        require(minKnownFraction > 0.0 && maxKnownFraction <= 0.90 && minKnownFraction <= maxKnownFraction) {
            "Invalid known fraction range: $minKnownFraction..$maxKnownFraction"
        }

        val state = snapshot()
        val effectiveMinKnown: Double
        val effectiveMaxKnown: Double
        if (knownSlot != null && (state.slotPctCounts[knownSlot] ?: 0) >= 2 && knownTrack != TrackType.UNKNOWN) {
            val learnedFrac = (estimateExpectedSlotTrackPct(knownTrack, knownSlot, state) / 100.0)
                .coerceIn(0.10, 0.70)
            effectiveMinKnown = (learnedFrac - 0.10).coerceIn(0.08, 0.60)
            effectiveMaxKnown = (learnedFrac + 0.10).coerceIn(effectiveMinKnown + 0.04, 0.78)
        } else {
            effectiveMinKnown = minKnownFraction
            effectiveMaxKnown = maxKnownFraction
        }

        val allKnownTypes = TrackType.knownTypes
        val winCounts = entries.associate { it.vehicle to 0 }.toMutableMap()
        val speedSums = entries.associate { it.vehicle to 0.0 }.toMutableMap()

        var knownSumAcc = 0.0
        repeat(simulations) {
            val wKnown = if (knownTrack == TrackType.UNKNOWN) {
                0.0
            } else {
                effectiveMinKnown + random.nextDouble() * (effectiveMaxKnown - effectiveMinKnown)
            }
            knownSumAcc += wKnown
            val remaining = (1.0 - wKnown).coerceAtLeast(0.0)
            val splitRatio = 0.20 + random.nextDouble() * 0.60
            val wHidden1 = remaining * splitRatio
            val wHidden2 = remaining * (1.0 - splitRatio)

            val h1 = sampleHiddenTrack(
                visible = if (knownTrack == TrackType.UNKNOWN) null else knownTrack,
                allTypes = allKnownTypes,
                countsSnapshot = state.transitionCounts
            )
            val h2 = sampleHiddenTrack(
                visible = if (knownTrack == TrackType.UNKNOWN) null else knownTrack,
                allTypes = allKnownTypes,
                countsSnapshot = state.transitionCounts
            )

            val segments = buildList {
                if (wKnown > 0.0 && knownTrack != TrackType.UNKNOWN) add(knownTrack to wKnown)
                add(h1 to wHidden1)
                add(h2 to wHidden2)
            }

            runSingleTrial(
                entries = entries,
                segments = segments,
                mode = state.speedMode,
                winCounts = winCounts,
                speedSums = speedSums
            )
        }

        val avgUnknownPct = (1.0 - (knownSumAcc / simulations)) * 100.0
        return buildPredictionResult(
            entries = entries,
            simulations = simulations,
            unknownPctDisplay = avgUnknownPct,
            state = state,
            winCounts = winCounts,
            speedSums = speedSums,
            knownTrack = knownTrack,
            history = history,
            poolDynamics = poolDynamics,
            bettingSamples = bettingSamples
        )
    }

    fun predict(
        entries: List<RaceEntry>,
        visibleSegments: Map<TrackType, Double>,
        simulations: Int = 1000,
        history: List<RoundHistoryEntry> = emptyList(),
        poolDynamics: List<PoolDynamicsEntry> = emptyList(),
        bettingSamples: List<BettingPoolSample> = emptyList()
    ): PredictionResult {
        validateEntriesAndSimulations(entries, simulations)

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
            val segments = buildList {
                knownTracks.forEach { (track, pct) -> add(track to pct) }
                if (unknownPct > 0.005) {
                    if (knownTracks.size <= 1 && unknownPct >= 0.50) {
                        // বড় অজানা অংশ থাকলে ২টি স্বাধীন লুকানো সেগমেন্টে ভাগ করে সিমুলেট
                        val split = 0.25 + random.nextDouble() * 0.50
                        val h1 = sampleHiddenTrack(primaryVisible, allKnownTypes, state.transitionCounts)
                        val h2 = sampleHiddenTrack(primaryVisible, allKnownTypes, state.transitionCounts)
                        add(h1 to (unknownPct * split))
                        add(h2 to (unknownPct * (1.0 - split)))
                    } else {
                        val hiddenTrack = sampleHiddenTrack(primaryVisible, allKnownTypes, state.transitionCounts)
                        add(hiddenTrack to unknownPct)
                    }
                }
            }

            runSingleTrial(
                entries = entries,
                segments = segments,
                mode = state.speedMode,
                winCounts = winCounts,
                speedSums = speedSums
            )
        }

        return buildPredictionResult(
            entries = entries,
            simulations = simulations,
            unknownPctDisplay = unknownPct * 100.0,
            state = state,
            winCounts = winCounts,
            speedSums = speedSums,
            knownTrack = primaryVisible,
            history = history,
            poolDynamics = poolDynamics,
            bettingSamples = bettingSamples
        )
    }

    private fun validateEntriesAndSimulations(entries: List<RaceEntry>, simulations: Int) {
        require(entries.size == 3) { "Exactly 3 vehicles are required." }
        require(entries.map { it.vehicle }.distinct().size == 3) {
            "All 3 competing vehicles must be distinct."
        }
        require(simulations > 0) { "Simulations count must be positive." }
    }

    private fun runSingleTrial(
        entries: List<RaceEntry>,
        segments: List<Pair<TrackType, Double>>,
        mode: SpeedAggregationMode,
        winCounts: MutableMap<Vehicle, Int>,
        speedSums: MutableMap<Vehicle, Double>
    ) {
        var bestVehicle = entries.first().vehicle
        var bestSpeed = -1.0
        var tieCount = 0

        for (entry in entries) {
            val baseSpeed = computeEffectiveSpeed(
                vehicle = entry.vehicle,
                segments = segments,
                mode = mode
            )
            // রিয়াল-টাইম রেস ভ্যারিয়েন্স (+/- ২.৫%)
            val effSpeed = baseSpeed * (0.975 + random.nextDouble() * 0.05)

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

    private fun buildPredictionResult(
        entries: List<RaceEntry>,
        simulations: Int,
        unknownPctDisplay: Double,
        state: EngineSnapshot,
        winCounts: Map<Vehicle, Int>,
        speedSums: Map<Vehicle, Double>,
        knownTrack: TrackType? = null,
        history: List<RoundHistoryEntry> = emptyList(),
        poolDynamics: List<PoolDynamicsEntry> = emptyList(),
        bettingSamples: List<BettingPoolSample> = emptyList()
    ): PredictionResult {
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
        val baseRanked = rawPredictions.map { item ->
            val finalPct = (item.blendedProb / blendedTotal) * 100.0
            val mathPct = item.mathProb * 100.0
            val impliedPct = item.impliedProb?.times(100.0)
            val edgePct = impliedPct?.let { mathPct - it }
            val liveOdds = item.entry.odds?.takeIf { it.isFinite() && it > 0.0 }
            val ev = liveOdds?.let { item.mathProb * it }
            CarPrediction(
                vehicle = item.entry.vehicle,
                expectedSpeed = item.avgSpeed,
                winProbabilityPct = finalPct,
                mathWinProbabilityPct = mathPct,
                impliedOddsPct = impliedPct,
                valueEdgePct = edgePct,
                expectedValue = ev,
                odds = item.entry.odds,
                poolMillions = item.entry.poolMillions
            )
        }.sortedWith(
            compareByDescending<CarPrediction> { it.winProbabilityPct }
                .thenByDescending { it.mathWinProbabilityPct }
                .thenByDescending { it.expectedSpeed }
        )

        val psychologyReport = GamePsychologyAnalyzer.analyze(
            entries = entries,
            baseRankedCars = baseRanked,
            knownTrack = knownTrack,
            unknownTrackPct = unknownPctDisplay,
            poolDynamics = poolDynamics,
            history = history
        )
        val techniques = StrategyPatternMiner.evaluate(
            history = history,
            snapshot = state,
            entries = entries,
            baseRankedCars = baseRanked,
            knownTrack = knownTrack,
            unknownTrackPct = unknownPctDisplay,
            psychologyReport = psychologyReport,
            poolDynamics = poolDynamics
        )

        // শুধুমাত্র যাচাইকৃত ACTIVE টেকনিক (এবং প্রমাণিত স্মার্ট-মানি শিফট) সীমিত (±৭.৫%) সমন্বয় প্রয়োগ করে
        val nudges = entries.associate { it.vehicle to 0.0 }.toMutableMap()
        techniques.filter { it.status == TechniqueStatus.ACTIVE && it.appliesToCurrentRace }.forEach { tech ->
            tech.favoredVehicle?.let { v ->
                nudges[v] = (nudges[v] ?: 0.0) + tech.probabilityNudgePct
            }
            tech.penalizedVehicle?.let { v ->
                nudges[v] = (nudges[v] ?: 0.0) - (tech.probabilityNudgePct * 0.65)
            }
        }
        if (poolDynamics.isNotEmpty()) {
            psychologyReport.lateSmartMoneyVehicle?.let { v ->
                nudges[v] = (nudges[v] ?: 0.0) + 1.5
            }
        }

        val hasActiveNudge = nudges.values.any { abs(it) > 1e-6 }
        val ranked = if (!hasActiveNudge) {
            baseRanked
        } else {
            val shifted = baseRanked.map { car ->
                val rawShift = (nudges[car.vehicle] ?: 0.0).coerceIn(-7.5, 7.5)
                car to (car.winProbabilityPct + rawShift).coerceAtLeast(1.0)
            }
            val totalShifted = shifted.sumOf { it.second }.takeIf { it > 0.0 } ?: 100.0
            shifted.map { (car, adjusted) ->
                car.copy(winProbabilityPct = (adjusted / totalShifted) * 100.0)
            }.sortedWith(
                compareByDescending<CarPrediction> { it.winProbabilityPct }
                    .thenByDescending { it.mathWinProbabilityPct }
                    .thenByDescending { it.expectedSpeed }
            )
        }

        val mathRanked = ranked.sortedByDescending { it.mathWinProbabilityPct }
        val mathLeader = mathRanked[0].vehicle
        val mathMargin = abs(mathRanked[0].mathWinProbabilityPct - mathRanked[1].mathWinProbabilityPct)

        val top = ranked[0]
        val second = ranked[1]
        val margin = abs(top.winProbabilityPct - second.winProbabilityPct)

        val crowdFavorite = findCrowdFavorite(entries)
        val bestValueCar = ranked
            .filter {
                (it.expectedValue ?: 0.0) >= POSITIVE_EV_THRESHOLD &&
                    it.mathWinProbabilityPct >= MIN_VALUE_BET_WIN_PCT
            }
            .maxByOrNull { it.expectedValue ?: 0.0 }

        val activeRuleTag = techniques
            .firstOrNull { it.status == TechniqueStatus.ACTIVE && it.appliesToCurrentRace && it.favoredVehicle != null }
            ?.let { " [${it.title}]" }
            .orEmpty()

        val (verdict, pick, reason) = when {
            margin < SKIP_MARGIN_THRESHOLD_PCT -> Triple(
                VerdictType.SKIP,
                null,
                if (bestValueCar != null) {
                    "ব্যবধান খুব কম (${formatPct(margin)}%) — সরাসরি পিক ঝুঁকিপূর্ণ; তবে ${bestValueCar.vehicle.label}-এ ভ্যালু রয়েছে (EV ${format2(bestValueCar.expectedValue!!)}x)$activeRuleTag"
                } else {
                    "ব্যবধান খুব কম (${formatPct(margin)}%) — ঝুঁকি এড়িয়ে যান$activeRuleTag"
                }
            )
            crowdFavorite != null && crowdFavorite != mathLeader -> Triple(
                VerdictType.UPSET_ALERT,
                top.vehicle,
                if (top.vehicle == mathLeader) {
                    "ম্যাথ এগিয়ে রাখছে ${mathLeader.label}, কিন্তু ক্রাউড ${crowdFavorite.label}-এ (লিড ${formatPct(margin)}%)$activeRuleTag"
                } else {
                    "অডসের চাপে ${top.vehicle.label} এগিয়ে, কিন্তু স্পিড ম্যাথে এগিয়ে ${mathLeader.label} (লিড ${formatPct(margin)}%)$activeRuleTag"
                }
            )
            crowdFavorite != null -> Triple(
                VerdictType.HIGH_CONFIDENCE,
                top.vehicle,
                "স্পিড ম্যাথ ও অডস দুটোই ${top.vehicle.label}-এর পক্ষে (${formatPct(margin)}% লিড)$activeRuleTag"
            )
            else -> Triple(
                VerdictType.HIGH_CONFIDENCE,
                top.vehicle,
                "স্পিড ম্যাথ অনুযায়ী ${top.vehicle.label} স্পষ্ট এগিয়ে (${formatPct(margin)}% লিড)$activeRuleTag"
            )
        }

        val bettingTimeline = BettingTimelineAnalyzer.analyze(
            entries = entries,
            samples = bettingSamples,
            poolDynamics = poolDynamics,
            history = history,
            knownTrack = knownTrack
        )

        val supremeJudge = SupremeJudgeArbiter.adjudicate(
            entries = entries,
            rankedCars = ranked,
            knownTrack = knownTrack,
            unknownTrackPct = unknownPctDisplay,
            crowdFavorite = crowdFavorite,
            bestValueCar = bestValueCar,
            psychologyReport = psychologyReport,
            techniques = techniques,
            history = history,
            bettingTimeline = bettingTimeline
        )

        return PredictionResult(
            verdict = verdict,
            primaryPick = pick,
            mathLeader = mathLeader,
            confidenceMarginPct = margin,
            mathMarginPct = mathMargin,
            unknownTrackPct = unknownPctDisplay,
            usedSpeedWeight = if (hasMarketSignals) state.speedWeight else 1.0,
            usedOddsWeight = if (hasMarketSignals) state.oddsWeight else 0.0,
            valueBetVehicle = bestValueCar?.vehicle,
            valueBetEv = bestValueCar?.expectedValue,
            reason = reason,
            rankedCars = ranked,
            psychologyReport = psychologyReport,
            activeTechniques = techniques,
            bettingTimeline = bettingTimeline,
            supremeJudge = supremeJudge
        )
    }

    private fun computeEffectiveSpeed(
        vehicle: Vehicle,
        segments: List<Pair<TrackType, Double>>,
        mode: SpeedAggregationMode
    ): Double {
        return when (mode) {
            SpeedAggregationMode.HARMONIC_DISTANCE -> {
                var totalWeight = 0.0
                var totalTime = 0.0
                for ((t, pct) in segments) {
                    if (pct <= 0.0) continue
                    val spd = SpeedMatrix.getSpeed(t, vehicle).coerceAtLeast(1.0)
                    totalWeight += pct
                    totalTime += pct / spd
                }
                if (totalTime > 0.0 && totalWeight > 0.0) totalWeight / totalTime else 80.0
            }
            SpeedAggregationMode.ARITHMETIC_WEIGHTED -> {
                var effSpeed = 0.0
                for ((t, pct) in segments) {
                    effSpeed += pct * SpeedMatrix.getSpeed(t, vehicle)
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
    private fun format2(value: Double): String = String.format(Locale.US, "%.2f", value)

    private data class TempCarScore(
        val entry: RaceEntry,
        val avgSpeed: Double,
        val mathProb: Double,
        val impliedProb: Double?,
        val blendedProb: Double
    )

    companion object {
        const val DEFAULT_SPEED_WEIGHT = 0.85
        const val MIN_SPEED_WEIGHT = 0.60
        const val MAX_SPEED_WEIGHT = 0.95
        const val CHAMET_MIN_KNOWN_FRACTION = 0.10
        const val CHAMET_MAX_KNOWN_FRACTION = 0.30
        const val POSITIVE_EV_THRESHOLD = 1.05
        const val MIN_VALUE_BET_WIN_PCT = 10.0
        private const val WRONG_SPEED_STEP = 0.01
        private const val CORRECT_SPEED_STEP = 0.005
        private const val SKIP_MARGIN_THRESHOLD_PCT = 10.0
        private const val MAX_BUCKET_WEIGHT = 10_000
    }
}
