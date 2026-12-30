package com.raceiq.pro.service

import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.BettingPoolSample
import com.raceiq.pro.engine.DiscoveredTechnique
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PoolDynamicsEntry
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.PsychologySignalType
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoadAnalysisMode
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.UpcomingRoadPrediction
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType
import com.raceiq.pro.ocr.ParsedScreenshotResult
import com.raceiq.pro.ocr.ParsedVehicleCard
import java.util.Locale

data class SessionUpdate(
    val overlayState: LiveOverlayState,
    val updatedSnapshot: EngineSnapshot? = null,
    val newHistoryEntry: RoundHistoryEntry? = null
)

/**
 * ভাসমান ওভারলে সেশনের সম্পূর্ণ স্টেট-মেশিন (পিওর Kotlin):
 * - প্রি-রেস ও চলমান রেস উভয় অবস্থায় ৬টি রোডের ধরন ও সঠিক % বিশ্লেষণ করে
 * - প্রথম ১০ সেকেন্ড (0-10s), পরের ১০ সেকেন্ড (10-20s) ও শেষ সময়ে বেটিং স্পিড ও ডায়মন্ড প্রবাহ রেকর্ড করে
 * - সংরক্ষিত ইতিহাস ও পূর্বের বেটের তুলনা থেকে সমন্বিত সর্বোচ্চ বিচারক প্রেডিকশন দেয়
 * - বিজয়ী শনাক্ত হলেই অটোমেটিক লগ + সেলফ-লার্নিং সম্পন্ন করে (ডুপ্লিকেট ছাড়াই)
 */
class RaceAutoSessionCoordinator(
    private val engine: RaceIQEngine,
    initialHistory: List<RoundHistoryEntry> = emptyList()
) {
    private val recordedHistory: MutableList<RoundHistoryEntry> = initialHistory.toMutableList()

    private var knownTrack: TrackType? = null
    private var knownSlot: TrackSlot = TrackSlot.MIDDLE
    private var initialRoundCards: List<ParsedVehicleCard> = emptyList()
    private var cards: List<ParsedVehicleCard> = emptyList()
    private val roundPoolTimeline: MutableList<BettingPoolSample> = mutableListOf()
    private var lastCountdownRemaining: Int? = null
    private var latestReportedBettors: Int? = null
    private var prediction: PredictionResult? = null
    private var detectedWinner: Vehicle? = null
    private var lastPredictionFingerprint: String? = null
    private var lastExactOngoingFingerprint: String? = null

    private var roadAnalysisMode: RoadAnalysisMode = RoadAnalysisMode.NONE
    private var ongoingSegments: List<AnalyzedRoadSegment> = emptyList()
    private var roadLayoutLearnedForCurrentRound: Boolean = false
    private var lastLearnedOngoingSignature: String? = null
    private var upcomingRoadPrediction: UpcomingRoadPrediction = engine.predictUpcomingRoads(null, null)
    private var discoveredTechniques: List<DiscoveredTechnique> = engine.mineDiscoveredTechniques(recordedHistory)

    private var outcomeLoggedForCurrentRound: Boolean = false
    private var lastLoggedAtMillis: Long = 0L
    private var lastLoggedLineupSignature: String? = null
    private var lastFrameHadOutcomeBanner: Boolean = false
    private var lastLoggedMessage: String? = null

    private var syncSequence: Long = 0L

    fun syncHistory(externalHistory: List<RoundHistoryEntry>) {
        recordedHistory.clear()
        recordedHistory.addAll(externalHistory)
        discoveredTechniques = prediction?.activeTechniques?.takeIf { it.isNotEmpty() }
            ?: engine.mineDiscoveredTechniques(recordedHistory)
    }

    fun onScanResult(
        parsed: ParsedScreenshotResult,
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean = true,
        hasProjection: Boolean = true,
        isAutoCaptureEnabled: Boolean = true
    ): SessionUpdate {
        val parsedDistinctCars = parsed.cards.mapNotNull { it.vehicle }.distinct()
        val hasCompleteThreeCars = parsed.cards.size == 3 && parsedDistinctCars.size == 3
        val candidateTrack = parsed.knownTrack?.takeIf { it != TrackType.UNKNOWN }
            ?: parsed.roadAnalysis.visualKnownTrack
            ?: knownTrack
        val isOutcomeFrame = parsed.detectedWinner != null || parsed.hasOutcomeBanner
        val road = parsed.roadAnalysis

        // নতুন রাউন্ড শুরু হলে লক ও প্রারম্ভিক পুল বেসলাইন ও টাইমলাইন রিসেট
        if (outcomeLoggedForCurrentRound && !isOutcomeFrame) {
            val cooldownPassed = nowMillis - lastLoggedAtMillis >= NEW_ROUND_COOLDOWN_MS
            val incomingSegSig = if (road.mode == RoadAnalysisMode.ONGOING_RACE && road.segments.isNotEmpty()) {
                ongoingSignature(road.segments)
            } else {
                null
            }
            val newOngoingDetected = incomingSegSig != null && incomingSegSig != lastLearnedOngoingSignature && cooldownPassed
            val lineupReady = candidateTrack != null && hasCompleteThreeCars
            val lineupChanged = lineupReady && lineupSignature(candidateTrack, parsed.cards) != lastLoggedLineupSignature

            if (newOngoingDetected || lineupChanged || (lineupReady && lastFrameHadOutcomeBanner && cooldownPassed)) {
                resetForNewRound()
            }
        }

        var didRaceDataChange = false
        var updatedSnapshot: EngineSnapshot? = null
        var newHistoryEntry: RoundHistoryEntry? = null

        // ১. দৃশ্যমান প্রি-রেস ট্র্যাক ও স্লট আপডেট
        if (!outcomeLoggedForCurrentRound) {
            val incomingTrack = parsed.knownTrack?.takeIf { it != TrackType.UNKNOWN }
                ?: road.visualKnownTrack
            if (incomingTrack != null && incomingTrack != knownTrack) {
                knownTrack = incomingTrack
                prediction = null
                lastPredictionFingerprint = null
                didRaceDataChange = true
            }
            val incomingSlot = parsed.knownSlot ?: road.visualKnownSlot
            if (incomingSlot != null && incomingSlot != knownSlot) {
                knownSlot = incomingSlot
                didRaceDataChange = true
            }
            parsed.countdownSecondsRemaining?.let { rem ->
                if (lastCountdownRemaining != rem) {
                    lastCountdownRemaining = rem
                }
            }
            parsed.reportedBettors?.let { bettors ->
                latestReportedBettors = bettors
            }
        } else if (knownTrack == null) {
            knownTrack = parsed.knownTrack?.takeIf { it != TrackType.UNKNOWN } ?: road.visualKnownTrack
        }

        // ২. ৩টি গাড়ির কার্ড, অডস ও পুল + প্রারম্ভিক বেসলাইন ও টাইম-সিরিজ ট্র্যাকিং
        if (!outcomeLoggedForCurrentRound) {
            if (hasCompleteThreeCars) {
                val mergedCards = mergeMissingOddsFromExisting(parsed.cards, cards)
                if (initialRoundCards.size != 3 || !sameVehicles(initialRoundCards, mergedCards)) {
                    initialRoundCards = mergedCards
                    roundPoolTimeline.clear()
                }
                if (mergedCards != cards) {
                    cards = mergedCards
                    didRaceDataChange = true
                }
                recordPoolTimelineSample(
                    nowMillis = nowMillis,
                    activeCards = mergedCards,
                    countdownSec = parsed.countdownSecondsRemaining,
                    totalBettors = latestReportedBettors
                )
            } else if (cards.size == 3 && parsed.cards.isNotEmpty()) {
                val updated = updateMatchingVehicleOdds(cards, parsed.cards)
                if (updated != cards) {
                    cards = updated
                    didRaceDataChange = true
                }
                recordPoolTimelineSample(
                    nowMillis = nowMillis,
                    activeCards = cards,
                    countdownSec = parsed.countdownSecondsRemaining,
                    totalBettors = latestReportedBettors
                )
            } else if (cards.isEmpty() && parsed.cards.isNotEmpty()) {
                cards = parsed.cards
            }
        } else if (cards.isEmpty() && hasCompleteThreeCars) {
            cards = parsed.cards
        }

        val poolDynamics = buildPoolDynamics()
        val timelineSnapshot = roundPoolTimeline.toList()

        // ৩. চলমান রেস বা প্রি-রেস রোড বিশ্লেষণ + বেটিং স্পিড/সাইকোলজি/প্যাটার্ন প্রেডিকশন
        if (road.mode == RoadAnalysisMode.ONGOING_RACE && road.segments.isNotEmpty()) {
            val newSegSig = ongoingSignature(road.segments)
            if (roadAnalysisMode != RoadAnalysisMode.ONGOING_RACE || newSegSig != ongoingSignature(ongoingSegments)) {
                roadAnalysisMode = RoadAnalysisMode.ONGOING_RACE
                ongoingSegments = road.segments
                didRaceDataChange = true
            }

            if (!roadLayoutLearnedForCurrentRound && newSegSig != lastLearnedOngoingSignature) {
                engine.observeOngoingRoadLayout(
                    knownTrack = knownTrack,
                    knownSlot = knownSlot,
                    observedSegments = road.segments
                )
                roadLayoutLearnedForCurrentRound = true
                lastLearnedOngoingSignature = newSegSig
                updatedSnapshot = engine.snapshot()
                didRaceDataChange = true
            }

            val totalsFractions = normalizedFractions(road.totalsByTrack)
            if (!outcomeLoggedForCurrentRound &&
                totalsFractions.isNotEmpty() &&
                cards.size == 3 &&
                cards.all { it.vehicle != null }
            ) {
                val exactFp = buildExactFingerprint(totalsFractions, cards)
                if (prediction == null || exactFp != lastExactOngoingFingerprint) {
                    val entries = cards.map { card ->
                        RaceEntry(
                            vehicle = card.vehicle!!,
                            odds = card.liveOdds,
                            poolMillions = card.poolMillions
                        )
                    }
                    val res = engine.predict(
                        entries = entries,
                        visibleSegments = totalsFractions,
                        simulations = 3000,
                        history = recordedHistory,
                        poolDynamics = poolDynamics,
                        bettingSamples = timelineSnapshot
                    )
                    prediction = res
                    discoveredTechniques = res.activeTechniques
                    lastExactOngoingFingerprint = exactFp
                    didRaceDataChange = true
                }
            }

            upcomingRoadPrediction = engine.predictUpcomingRoads(knownTrack = null, knownSlot = null)
        } else {
            if (road.mode == RoadAnalysisMode.PRE_RACE_PREVIEW && ongoingSegments.isEmpty()) {
                roadAnalysisMode = RoadAnalysisMode.PRE_RACE_PREVIEW
            } else if (roadAnalysisMode == RoadAnalysisMode.NONE && knownTrack != null) {
                roadAnalysisMode = RoadAnalysisMode.PRE_RACE_PREVIEW
            }

            val activeTrack = knownTrack
            if (!outcomeLoggedForCurrentRound &&
                activeTrack != null &&
                activeTrack != TrackType.UNKNOWN &&
                cards.size == 3 &&
                cards.all { it.vehicle != null }
            ) {
                val fingerprint = buildPredictionFingerprint(activeTrack, knownSlot, cards)
                if (prediction == null || fingerprint != lastPredictionFingerprint) {
                    val entries = cards.map { card ->
                        RaceEntry(
                            vehicle = card.vehicle!!,
                            odds = card.liveOdds,
                            poolMillions = card.poolMillions
                        )
                    }
                    val res = engine.predictChamet3Slot(
                        entries = entries,
                        knownTrack = activeTrack,
                        knownSlot = knownSlot,
                        history = recordedHistory,
                        poolDynamics = poolDynamics,
                        bettingSamples = timelineSnapshot
                    )
                    prediction = res
                    discoveredTechniques = res.activeTechniques
                    lastPredictionFingerprint = fingerprint
                    didRaceDataChange = true
                }
            }

            upcomingRoadPrediction = engine.predictUpcomingRoads(
                knownTrack = if (outcomeLoggedForCurrentRound) null else knownTrack,
                knownSlot = if (outcomeLoggedForCurrentRound) null else knownSlot
            )
        }

        // ৪. বিজয়ী শনাক্ত হলে অটো-লগ ও সাইকোলজি/প্যাটার্ন ট্রেইনিং
        val winner = parsed.detectedWinner
        val effectiveTrackForLog = knownTrack?.takeIf { it != TrackType.UNKNOWN }
            ?: ongoingSegments.maxByOrNull { it.percentage }?.trackType

        if (winner != null && effectiveTrackForLog != null && effectiveTrackForLog != TrackType.UNKNOWN) {
            val validWinnerInRace = cards.isEmpty() || cards.any { it.vehicle == winner }
            if (validWinnerInRace && !outcomeLoggedForCurrentRound) {
                val activePrediction = prediction ?: if (cards.size == 3 && cards.all { it.vehicle != null }) {
                    val entries = cards.map { RaceEntry(it.vehicle!!, it.liveOdds, it.poolMillions) }
                    val exactFractions = normalizedFractions(road.totalsByTrack)
                    if (exactFractions.isNotEmpty()) {
                        engine.predict(entries = entries, visibleSegments = exactFractions, simulations = 3000, history = recordedHistory, poolDynamics = poolDynamics, bettingSamples = timelineSnapshot)
                    } else {
                        engine.predictChamet3Slot(entries = entries, knownTrack = effectiveTrackForLog, knownSlot = knownSlot, history = recordedHistory, poolDynamics = poolDynamics, bettingSamples = timelineSnapshot)
                    }.also { prediction = it }
                } else {
                    null
                }

                if (ongoingSegments.isNotEmpty()) {
                    if (!roadLayoutLearnedForCurrentRound) {
                        engine.observeOngoingRoadLayout(effectiveTrackForLog, knownSlot, ongoingSegments)
                        roadLayoutLearnedForCurrentRound = true
                        lastLearnedOngoingSignature = ongoingSignature(ongoingSegments)
                    }
                    engine.trainOutcomeOnly(
                        predictedWinner = activePrediction?.primaryPick,
                        actualWinner = winner
                    )
                } else {
                    engine.trainChametRound(
                        knownTrack = effectiveTrackForLog,
                        hiddenTrack1 = null,
                        hiddenTrack2 = null,
                        predictedWinner = activePrediction?.primaryPick,
                        actualWinner = winner
                    )
                }

                val entry = buildRichHistoryEntry(
                    nowMillis = nowMillis,
                    effectiveTrack = effectiveTrackForLog,
                    winner = winner,
                    activePrediction = activePrediction
                )
                recordedHistory.add(0, entry)
                discoveredTechniques = engine.mineDiscoveredTechniques(recordedHistory)

                val snapshotAfter = engine.snapshot()
                outcomeLoggedForCurrentRound = true
                lastLoggedAtMillis = nowMillis
                lastLoggedLineupSignature = if (cards.size == 3 && cards.all { it.vehicle != null }) {
                    lineupSignature(effectiveTrackForLog, cards)
                } else {
                    null
                }
                detectedWinner = winner
                val hitLabel = if (entry.wasCorrect) "সঠিক পিক!" else "অটো লার্ন"
                lastLoggedMessage = "অটো সেভ ($hitLabel): ${winner.label} জিতেছে"
                upcomingRoadPrediction = engine.predictUpcomingRoads(knownTrack = null, knownSlot = null)
                updatedSnapshot = snapshotAfter
                newHistoryEntry = entry
                didRaceDataChange = true
            }
        }

        lastFrameHadOutcomeBanner = isOutcomeFrame

        if (didRaceDataChange) {
            syncSequence += 1L
        }

        val status = buildStatusMessage(
            parsed = parsed,
            hasValidLineup = effectiveTrackForLog != null && cards.size == 3 && cards.all { it.vehicle != null }
        )

        return SessionUpdate(
            overlayState = buildOverlayState(
                nowMillis = nowMillis,
                isOverlayRunning = isOverlayRunning,
                hasProjection = hasProjection,
                isAutoCaptureEnabled = isAutoCaptureEnabled,
                statusMessage = status,
                rawOcrText = parsed.rawText
            ),
            updatedSnapshot = updatedSnapshot,
            newHistoryEntry = newHistoryEntry
        )
    }

    fun cycleTrack(
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean = true,
        hasProjection: Boolean = true,
        isAutoCaptureEnabled: Boolean = true
    ): SessionUpdate {
        val types = TrackType.knownTypes
        val nextIndex = knownTrack?.let { current ->
            val idx = types.indexOf(current)
            if (idx >= 0) (idx + 1) % types.size else 0
        } ?: 0
        knownTrack = types[nextIndex]
        ongoingSegments = emptyList()
        roadAnalysisMode = RoadAnalysisMode.PRE_RACE_PREVIEW
        outcomeLoggedForCurrentRound = false
        roadLayoutLearnedForCurrentRound = false
        detectedWinner = null
        lastLoggedMessage = null
        lastPredictionFingerprint = null
        lastExactOngoingFingerprint = null
        recomputePredictionIfReady()
        upcomingRoadPrediction = engine.predictUpcomingRoads(knownTrack, knownSlot)
        syncSequence += 1L

        return SessionUpdate(
            overlayState = buildOverlayState(
                nowMillis = nowMillis,
                isOverlayRunning = isOverlayRunning,
                hasProjection = hasProjection,
                isAutoCaptureEnabled = isAutoCaptureEnabled,
                statusMessage = "ম্যানুয়াল ট্র্যাক: ${knownTrack?.label}",
                rawOcrText = ""
            )
        )
    }

    fun cycleSlot(
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean = true,
        hasProjection: Boolean = true,
        isAutoCaptureEnabled: Boolean = true
    ): SessionUpdate {
        val slots = TrackSlot.entries
        val nextIndex = (slots.indexOf(knownSlot) + 1) % slots.size
        knownSlot = slots[nextIndex]
        lastPredictionFingerprint = null
        recomputePredictionIfReady()
        upcomingRoadPrediction = engine.predictUpcomingRoads(knownTrack, knownSlot)
        syncSequence += 1L

        return SessionUpdate(
            overlayState = buildOverlayState(
                nowMillis = nowMillis,
                isOverlayRunning = isOverlayRunning,
                hasProjection = hasProjection,
                isAutoCaptureEnabled = isAutoCaptureEnabled,
                statusMessage = "স্লট: ${knownSlot.label}",
                rawOcrText = ""
            )
        )
    }

    fun cycleVehicle(
        slotIndex: Int,
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean = true,
        hasProjection: Boolean = true,
        isAutoCaptureEnabled: Boolean = true
    ): SessionUpdate {
        ensureThreeEditableCards()
        if (slotIndex !in 0..2) {
            return SessionUpdate(
                overlayState = buildOverlayState(
                    nowMillis = nowMillis,
                    isOverlayRunning = isOverlayRunning,
                    hasProjection = hasProjection,
                    isAutoCaptureEnabled = isAutoCaptureEnabled,
                    statusMessage = "স্লট সিলেক্ট করা যায়নি",
                    rawOcrText = ""
                )
            )
        }

        val currentCars = cards.mapNotNull { it.vehicle }
        val otherCars = cards.filterIndexed { idx, _ -> idx != slotIndex }.mapNotNull { it.vehicle }.toSet()
        val allVehicles = Vehicle.entries
        val currentVehicle = cards.getOrNull(slotIndex)?.vehicle
        val startIdx = currentVehicle?.let { allVehicles.indexOf(it) } ?: -1

        var chosen: Vehicle = allVehicles.first { it !in otherCars }
        for (offset in 1..allVehicles.size) {
            val candidate = allVehicles[(startIdx + offset + allVehicles.size) % allVehicles.size]
            if (candidate !in otherCars) {
                chosen = candidate
                break
            }
        }

        val oldCard = cards[slotIndex]
        val mutable = cards.toMutableList()
        mutable[slotIndex] = oldCard.copy(
            vehicle = chosen,
            baseOdds = chosen.baseOdds
        )
        cards = mutable
        if (currentCars.isNotEmpty()) {
            outcomeLoggedForCurrentRound = false
            detectedWinner = null
            lastLoggedMessage = null
        }
        lastPredictionFingerprint = null
        lastExactOngoingFingerprint = null
        recomputePredictionIfReady()
        syncSequence += 1L

        return SessionUpdate(
            overlayState = buildOverlayState(
                nowMillis = nowMillis,
                isOverlayRunning = isOverlayRunning,
                hasProjection = hasProjection,
                isAutoCaptureEnabled = isAutoCaptureEnabled,
                statusMessage = "গাড়ি #${slotIndex + 1}: ${chosen.label}",
                rawOcrText = ""
            )
        )
    }

    fun logQuickWinner(
        winner: Vehicle,
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean = true,
        hasProjection: Boolean = true,
        isAutoCaptureEnabled: Boolean = true
    ): SessionUpdate {
        val activeTrack = knownTrack ?: ongoingSegments.maxByOrNull { it.percentage }?.trackType ?: TrackType.EXPRESSWAY
        if (knownTrack == null) {
            knownTrack = activeTrack
        }
        if (prediction == null) {
            recomputePredictionIfReady()
        }

        if (outcomeLoggedForCurrentRound) {
            return SessionUpdate(
                overlayState = buildOverlayState(
                    nowMillis = nowMillis,
                    isOverlayRunning = isOverlayRunning,
                    hasProjection = hasProjection,
                    isAutoCaptureEnabled = isAutoCaptureEnabled,
                    statusMessage = lastLoggedMessage ?: "${winner.label} ইতিমধ্যে সেভ করা হয়েছে",
                    rawOcrText = ""
                )
            )
        }

        val activePrediction = prediction
        if (ongoingSegments.isNotEmpty()) {
            if (!roadLayoutLearnedForCurrentRound) {
                engine.observeOngoingRoadLayout(activeTrack, knownSlot, ongoingSegments)
                roadLayoutLearnedForCurrentRound = true
                lastLearnedOngoingSignature = ongoingSignature(ongoingSegments)
            }
            engine.trainOutcomeOnly(
                predictedWinner = activePrediction?.primaryPick,
                actualWinner = winner
            )
        } else {
            engine.trainChametRound(
                knownTrack = activeTrack,
                hiddenTrack1 = null,
                hiddenTrack2 = null,
                predictedWinner = activePrediction?.primaryPick,
                actualWinner = winner
            )
        }
        val entry = buildRichHistoryEntry(
            nowMillis = nowMillis,
            effectiveTrack = activeTrack,
            winner = winner,
            activePrediction = activePrediction
        )
        recordedHistory.add(0, entry)
        discoveredTechniques = engine.mineDiscoveredTechniques(recordedHistory)

        val snapshotAfter = engine.snapshot()
        outcomeLoggedForCurrentRound = true
        lastLoggedAtMillis = nowMillis
        lastLoggedLineupSignature = if (cards.size == 3 && cards.all { it.vehicle != null }) {
            lineupSignature(activeTrack, cards)
        } else {
            null
        }
        detectedWinner = winner
        lastLoggedMessage = "১-ট্যাপ সেভ: ${winner.label} জিতেছে"
        upcomingRoadPrediction = engine.predictUpcomingRoads(knownTrack = null, knownSlot = null)
        syncSequence += 1L

        return SessionUpdate(
            overlayState = buildOverlayState(
                nowMillis = nowMillis,
                isOverlayRunning = isOverlayRunning,
                hasProjection = hasProjection,
                isAutoCaptureEnabled = isAutoCaptureEnabled,
                statusMessage = lastLoggedMessage!!,
                rawOcrText = ""
            ),
            updatedSnapshot = snapshotAfter,
            newHistoryEntry = entry
        )
    }

    fun currentState(
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean,
        hasProjection: Boolean,
        isAutoCaptureEnabled: Boolean,
        isScanning: Boolean = false,
        statusOverride: String? = null
    ): LiveOverlayState {
        upcomingRoadPrediction = engine.predictUpcomingRoads(
            knownTrack = if (outcomeLoggedForCurrentRound) null else knownTrack,
            knownSlot = if (outcomeLoggedForCurrentRound) null else knownSlot
        )
        return buildOverlayState(
            nowMillis = nowMillis,
            isOverlayRunning = isOverlayRunning,
            hasProjection = hasProjection,
            isAutoCaptureEnabled = isAutoCaptureEnabled,
            isScanning = isScanning,
            statusMessage = statusOverride ?: defaultStatusMessage(hasProjection),
            rawOcrText = ""
        )
    }

    private fun buildRichHistoryEntry(
        nowMillis: Long,
        effectiveTrack: TrackType,
        winner: Vehicle,
        activePrediction: PredictionResult?
    ): RoundHistoryEntry {
        val segTracks = ongoingSegments.filter { it.trackType != TrackType.UNKNOWN }
        val psych = activePrediction?.psychologyReport
        val timeline = activePrediction?.bettingTimeline
        val fallbackTotal = cards.mapNotNull { it.poolMillions }.takeIf { it.isNotEmpty() }?.sum()
        return RoundHistoryEntry(
            id = nowMillis,
            timestampMillis = nowMillis,
            primaryVisibleTrack = effectiveTrack,
            hiddenTrack = segTracks.getOrNull(0)?.trackType,
            hiddenTrack2 = segTracks.getOrNull(1)?.trackType,
            predictedWinner = activePrediction?.primaryPick,
            actualWinner = winner,
            verdict = activePrediction?.verdict ?: VerdictType.SKIP,
            confidenceMarginPct = activePrediction?.confidenceMarginPct ?: 0.0,
            wasCorrect = activePrediction?.primaryPick != null && activePrediction.primaryPick == winner,
            observedSegments = ongoingSegments,
            crowdFavorite = psych?.crowdFavorite,
            crowdFavoriteSharePct = psych?.crowdFavoriteSharePct,
            mathLeader = activePrediction?.mathLeader,
            actualWinnerOdds = cards.firstOrNull { it.vehicle == winner }?.liveOdds,
            lateMoverVehicle = psych?.lateSmartMoneyVehicle,
            hadBaitTrap = psych?.signals?.any { it.type == PsychologySignalType.ANCHORING_BAIT_TRAP } == true,
            totalPoolMillions = timeline?.endTotalPoolM?.takeIf { it > 0.0 } ?: fallbackTotal,
            first10sPoolMillions = timeline?.takeIf { it.hasMultiSecondSamples }?.first10sTotalM,
            second10sPoolMillions = timeline?.takeIf { it.hasMultiSecondSamples }?.second10sTotalM,
            lateEndPoolMillions = timeline?.takeIf { it.hasMultiSecondSamples }?.lateEndTotalM,
            bettingSpeedMPerSec = timeline?.takeIf { it.hasMultiSecondSamples }?.overallSpeedMPerSec
        )
    }

    private fun recordPoolTimelineSample(
        nowMillis: Long,
        activeCards: List<ParsedVehicleCard>,
        countdownSec: Int?,
        totalBettors: Int?
    ) {
        val poolsMap = activeCards.mapNotNull { c ->
            val v = c.vehicle ?: return@mapNotNull null
            val p = c.poolMillions?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
            v to p
        }.toMap()
        if (poolsMap.isEmpty()) return

        val oddsMap = activeCards.mapNotNull { c ->
            val v = c.vehicle ?: return@mapNotNull null
            val o = c.liveOdds?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
            v to o
        }.toMap()

        val last = roundPoolTimeline.lastOrNull()
        val sample = BettingPoolSample(
            timestampMillis = nowMillis,
            countdownSec = countdownSec,
            poolsMillions = poolsMap,
            oddsByVehicle = oddsMap,
            totalBettors = totalBettors
        )
        if (last == null) {
            roundPoolTimeline += sample
        } else {
            val dt = nowMillis - last.timestampMillis
            val poolChanged = last.poolsMillions != poolsMap
            if (dt >= 500L || poolChanged) {
                roundPoolTimeline += sample
                if (roundPoolTimeline.size > MAX_TIMELINE_SAMPLES) {
                    roundPoolTimeline.removeAt(1)
                }
            }
        }
    }

    private fun currentTimelinePhaseBucket(): Int {
        if (roundPoolTimeline.size < 2) return 0
        val elapsedSec = ((roundPoolTimeline.last().timestampMillis - roundPoolTimeline.first().timestampMillis) / 1000.0)
            .coerceAtLeast(0.0)
        return when {
            elapsedSec >= 20.0 -> 2
            elapsedSec >= 10.0 -> 1
            else -> 0
        }
    }

    private fun buildPoolDynamics(): List<PoolDynamicsEntry> {
        if (cards.size != 3 || cards.any { it.vehicle == null }) return emptyList()
        val hasInit = initialRoundCards.size == 3 && sameVehicles(initialRoundCards, cards)
        val totalDeltaPool = if (hasInit) {
            cards.sumOf { curr ->
                val init = initialRoundCards.firstOrNull { it.vehicle == curr.vehicle }
                if (init?.poolMillions != null && curr.poolMillions != null) {
                    (curr.poolMillions - init.poolMillions).coerceAtLeast(0.0)
                } else {
                    0.0
                }
            }
        } else {
            0.0
        }

        return cards.mapNotNull { curr ->
            val car = curr.vehicle ?: return@mapNotNull null
            val init = if (hasInit) initialRoundCards.firstOrNull { it.vehicle == car } else null
            val compRatio = if (init?.liveOdds != null && curr.liveOdds != null && curr.liveOdds > 0.0) {
                init.liveOdds / curr.liveOdds
            } else {
                null
            }
            val inflowShare = if (totalDeltaPool > 0.0 && init?.poolMillions != null && curr.poolMillions != null) {
                ((curr.poolMillions - init.poolMillions).coerceAtLeast(0.0) / totalDeltaPool) * 100.0
            } else {
                null
            }
            PoolDynamicsEntry(
                vehicle = car,
                initialOdds = init?.liveOdds,
                currentOdds = curr.liveOdds,
                initialPoolMillions = init?.poolMillions,
                currentPoolMillions = curr.poolMillions,
                oddsCompressionRatio = compRatio,
                inflowSharePct = inflowShare
            )
        }
    }

    private fun sameVehicles(a: List<ParsedVehicleCard>, b: List<ParsedVehicleCard>): Boolean {
        val va = a.mapNotNull { it.vehicle }.toSet()
        val vb = b.mapNotNull { it.vehicle }.toSet()
        return va.size == 3 && va == vb
    }

    private fun resetForNewRound() {
        outcomeLoggedForCurrentRound = false
        roadLayoutLearnedForCurrentRound = false
        detectedWinner = null
        prediction = null
        initialRoundCards = emptyList()
        roundPoolTimeline.clear()
        lastCountdownRemaining = null
        latestReportedBettors = null
        lastPredictionFingerprint = null
        lastExactOngoingFingerprint = null
        lastLoggedMessage = null
        ongoingSegments = emptyList()
        roadAnalysisMode = RoadAnalysisMode.NONE
    }

    private fun ensureThreeEditableCards() {
        if (cards.size == 3 && cards.all { it.vehicle != null }) return
        val defaults = listOf(Vehicle.SUPERCAR, Vehicle.SUV, Vehicle.MONSTER_TRUCK)
        val merged = mutableListOf<ParsedVehicleCard>()
        val used = mutableSetOf<Vehicle>()
        for (i in 0..2) {
            val existing = cards.getOrNull(i)
            val chosen = existing?.vehicle?.takeIf { it !in used }
                ?: (listOf(defaults[i]) + Vehicle.entries).first { it !in used }
            used += chosen
            merged += ParsedVehicleCard(
                slotIndex = i,
                vehicle = chosen,
                liveOdds = existing?.liveOdds,
                baseOdds = chosen.baseOdds,
                poolMillions = existing?.poolMillions
            )
        }
        cards = merged
        if (knownTrack == null) {
            knownTrack = TrackType.EXPRESSWAY
        }
    }

    private fun recomputePredictionIfReady() {
        if (cards.size != 3 || cards.any { it.vehicle == null }) return
        val entries = cards.map {
            RaceEntry(
                vehicle = it.vehicle!!,
                odds = it.liveOdds,
                poolMillions = it.poolMillions
            )
        }
        val poolDyn = buildPoolDynamics()
        val timelineSnap = roundPoolTimeline.toList()
        if (ongoingSegments.isNotEmpty()) {
            val fractions = normalizedFractions(
                ongoingSegments.groupBy { it.trackType }.mapValues { (_, list) -> list.sumOf { s -> s.percentage } }
            )
            if (fractions.isNotEmpty()) {
                val res = engine.predict(
                    entries = entries,
                    visibleSegments = fractions,
                    simulations = 3000,
                    history = recordedHistory,
                    poolDynamics = poolDyn,
                    bettingSamples = timelineSnap
                )
                prediction = res
                discoveredTechniques = res.activeTechniques
                lastExactOngoingFingerprint = buildExactFingerprint(fractions, cards)
                return
            }
        }
        val activeTrack = knownTrack ?: return
        if (activeTrack == TrackType.UNKNOWN) return
        val res = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = activeTrack,
            knownSlot = knownSlot,
            history = recordedHistory,
            poolDynamics = poolDyn,
            bettingSamples = timelineSnap
        )
        prediction = res
        discoveredTechniques = res.activeTechniques
        lastPredictionFingerprint = buildPredictionFingerprint(activeTrack, knownSlot, cards)
    }

    private fun buildOverlayState(
        nowMillis: Long,
        isOverlayRunning: Boolean,
        hasProjection: Boolean,
        isAutoCaptureEnabled: Boolean,
        isScanning: Boolean = false,
        statusMessage: String,
        rawOcrText: String
    ): LiveOverlayState {
        val snap = engine.snapshot()
        val acc = if (snap.roundsTrained > 0) {
            ((snap.correctPredictions.toDouble() / snap.roundsTrained) * 100).toInt()
        } else {
            null
        }
        return LiveOverlayState(
            isOverlayRunning = isOverlayRunning,
            hasProjection = hasProjection,
            isAutoCaptureEnabled = isAutoCaptureEnabled,
            isScanning = isScanning,
            statusMessage = statusMessage,
            knownTrack = knownTrack,
            knownSlot = knownSlot,
            cards = cards,
            detectedWinner = detectedWinner,
            prediction = prediction,
            roadAnalysisMode = roadAnalysisMode,
            ongoingSegments = ongoingSegments,
            upcomingRoadPrediction = upcomingRoadPrediction,
            discoveredTechniques = discoveredTechniques,
            bettingTimeline = prediction?.bettingTimeline,
            bettingSamples = roundPoolTimeline.toList(),
            countdownSecondsRemaining = lastCountdownRemaining,
            roundsTrained = snap.roundsTrained,
            correctPredictions = snap.correctPredictions,
            accuracyPct = acc,
            isOutcomeLogged = outcomeLoggedForCurrentRound,
            lastLoggedMessage = lastLoggedMessage,
            rawOcrText = rawOcrText,
            syncSequence = syncSequence,
            lastUpdatedMillis = nowMillis
        )
    }

    private fun buildStatusMessage(parsed: ParsedScreenshotResult, hasValidLineup: Boolean): String {
        if (outcomeLoggedForCurrentRound && lastLoggedMessage != null) {
            return lastLoggedMessage!!
        }
        if (ongoingSegments.isNotEmpty() && hasValidLineup) {
            val pickText = prediction?.primaryPick?.label ?: prediction?.mathLeader?.label ?: "?"
            val roadTxt = ongoingSegments.joinToString("+") { "${shortTrack(it.trackType)}${it.percentage.toInt()}%" }
            return "লাইভ ($roadTxt) • পিক: $pickText"
        }
        if (hasValidLineup) {
            val pickText = prediction?.primaryPick?.let { "পিক: ${it.label}" }
                ?: prediction?.let { "সতর্ক: ${it.mathLeader.label}" }
                ?: "বিশ্লেষণ চলছে"
            val trackLabel = knownTrack?.label ?: "?"
            val timerTag = lastCountdownRemaining?.let { " • ⏱${it}s" }.orEmpty()
            return "$trackLabel (${knownSlot.label})$timerTag • $pickText"
        }
        val missing = buildList {
            if (knownTrack == null && parsed.knownTrack == null && ongoingSegments.isEmpty()) add("ট্র্যাক")
            if (cards.count { it.vehicle != null } < 3) add("৩ গাড়ি")
        }
        return if (missing.isNotEmpty()) {
            "স্ক্যান: ${missing.joinToString(" ও ")} খোঁজা হচ্ছে..."
        } else {
            "স্ক্যান সম্পূর্ণ — অপেক্ষা করুন"
        }
    }

    private fun defaultStatusMessage(hasProjection: Boolean): String {
        return when {
            lastLoggedMessage != null && outcomeLoggedForCurrentRound -> lastLoggedMessage!!
            ongoingSegments.isNotEmpty() -> {
                val roadTxt = ongoingSegments.joinToString("+") { "${shortTrack(it.trackType)} ${it.percentage.toInt()}%" }
                "লাইভ রোড: $roadTxt"
            }
            prediction != null -> "${knownTrack?.label ?: "?"} • ${prediction?.primaryPick?.label ?: "Skip"}"
            hasProjection -> "স্ক্যান সক্রিয় — গেম স্ক্রিন দেখা হচ্ছে"
            else -> "ভাসমান মোড — স্ক্রিন ক্যাপচার অনুমতি দিন"
        }
    }

    private fun mergeMissingOddsFromExisting(
        incoming: List<ParsedVehicleCard>,
        existing: List<ParsedVehicleCard>
    ): List<ParsedVehicleCard> {
        return incoming.map { card ->
            val oldMatch = existing.firstOrNull { it.vehicle == card.vehicle }
            card.copy(
                liveOdds = card.liveOdds ?: oldMatch?.liveOdds,
                baseOdds = card.baseOdds ?: card.vehicle?.baseOdds,
                poolMillions = card.poolMillions ?: oldMatch?.poolMillions
            )
        }
    }

    private fun updateMatchingVehicleOdds(
        existing: List<ParsedVehicleCard>,
        partialIncoming: List<ParsedVehicleCard>
    ): List<ParsedVehicleCard> {
        return existing.map { current ->
            val match = partialIncoming.firstOrNull { it.vehicle != null && it.vehicle == current.vehicle }
            if (match == null) {
                current
            } else {
                current.copy(
                    liveOdds = match.liveOdds ?: current.liveOdds,
                    poolMillions = match.poolMillions ?: current.poolMillions
                )
            }
        }
    }

    private fun normalizedFractions(totalsByTrack: Map<TrackType, Double>): Map<TrackType, Double> {
        val valid = totalsByTrack.filterKeys { it != TrackType.UNKNOWN }.filterValues { it > 0.0 }
        val sum = valid.values.sum()
        if (sum <= 0.0) return emptyMap()
        return valid.mapValues { (_, v) -> v / sum }
    }

    private fun ongoingSignature(segments: List<AnalyzedRoadSegment>): String =
        segments.joinToString("|") { "${it.trackType.name}:${it.percentage.toInt()}" }

    private fun lineupSignature(track: TrackType, list: List<ParsedVehicleCard>): String {
        val cars = list.mapNotNull { it.vehicle?.name }.sorted().joinToString(",")
        return "${track.name}|$cars"
    }

    private fun buildPredictionFingerprint(track: TrackType, slot: TrackSlot, list: List<ParsedVehicleCard>): String {
        val cardPart = list.joinToString(";") { card ->
            val name = card.vehicle?.name ?: "?"
            val oddsStr = card.liveOdds?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
            val poolStr = card.poolMillions?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
            "$name:$oddsStr:$poolStr"
        }
        return "${track.name}:${slot.name}:P${currentTimelinePhaseBucket()}|$cardPart"
    }

    private fun buildExactFingerprint(fractions: Map<TrackType, Double>, list: List<ParsedVehicleCard>): String {
        val segPart = fractions.entries.sortedBy { it.key.ordinal }.joinToString(",") { (t, f) ->
            "${t.name}:${String.format(Locale.US, "%.2f", f)}"
        }
        val cardPart = list.joinToString(";") { card ->
            val name = card.vehicle?.name ?: "?"
            val oddsStr = card.liveOdds?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
            val poolStr = card.poolMillions?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
            "$name:$oddsStr:$poolStr"
        }
        return "EXACT:P${currentTimelinePhaseBucket()}|$segPart|$cardPart"
    }

    private fun shortTrack(t: TrackType): String = when (t) {
        TrackType.EXPRESSWAY -> "Exp"
        TrackType.HIGHWAY -> "Hwy"
        TrackType.DIRT -> "Dirt"
        TrackType.BUMPY -> "Bmp"
        TrackType.DESERT -> "Des"
        TrackType.POTHOLES -> "Pot"
        TrackType.UNKNOWN -> "?"
    }

    companion object {
        const val NEW_ROUND_COOLDOWN_MS = 4_000L
        private const val MAX_TIMELINE_SAMPLES = 90
    }
}
