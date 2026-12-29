package com.raceiq.pro.service

import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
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
 * ভাসমান ওভারলে সেশনের পুরো স্টেট-মেশিন (পিওর Kotlin):
 * - OCR থেকে ট্র্যাক, স্লট, ৩ গাড়ি, অডস ও পুল অটো-ফিল করে
 * - ইনপুট বদলালেই RaceIQEngine দিয়ে লাইভ প্রেডিকশন চালায়
 * - "ATV won, Next 9s" বা "YOU WIN" পেলেই অটোমেটিক ফলাফল লগ ও সেলফ-লার্নিং করে
 * - কাউন্টডাউন ফ্রেমে ডুপ্লিকেট লগিং প্রতিরোধ করে এবং নতুন রাউন্ডে নিজে থেকেই রিসেট হয়
 */
class RaceAutoSessionCoordinator(
    private val engine: RaceIQEngine
) {
    private var knownTrack: TrackType? = null
    private var knownSlot: TrackSlot = TrackSlot.MIDDLE
    private var cards: List<ParsedVehicleCard> = emptyList()
    private var prediction: PredictionResult? = null
    private var detectedWinner: Vehicle? = null
    private var lastPredictionFingerprint: String? = null

    private var outcomeLoggedForCurrentRound: Boolean = false
    private var lastLoggedAtMillis: Long = 0L
    private var lastLoggedLineupSignature: String? = null
    private var lastFrameHadOutcomeBanner: Boolean = false
    private var lastLoggedMessage: String? = null

    private var syncSequence: Long = 0L

    fun onScanResult(
        parsed: ParsedScreenshotResult,
        nowMillis: Long = System.currentTimeMillis(),
        isOverlayRunning: Boolean = true,
        hasProjection: Boolean = true,
        isAutoCaptureEnabled: Boolean = true
    ): SessionUpdate {
        val parsedDistinctCars = parsed.cards.mapNotNull { it.vehicle }.distinct()
        val hasCompleteThreeCars = parsed.cards.size == 3 && parsedDistinctCars.size == 3
        val candidateTrack = parsed.knownTrack?.takeIf { it != TrackType.UNKNOWN } ?: knownTrack
        val isOutcomeFrame = parsed.detectedWinner != null || parsed.hasOutcomeBanner

        // নতুন রেস শুরু হলে (ফলাফল ব্যানার চলে গিয়েছে বা ভিন্ন গাড়ি/ট্র্যাক এসেছে) লগ লক আনলক করা
        if (outcomeLoggedForCurrentRound && !isOutcomeFrame && candidateTrack != null && hasCompleteThreeCars) {
            val newSignature = lineupSignature(candidateTrack, parsed.cards)
            val cooldownPassed = nowMillis - lastLoggedAtMillis >= NEW_ROUND_COOLDOWN_MS
            val lineupChanged = newSignature != lastLoggedLineupSignature
            if (lineupChanged || (lastFrameHadOutcomeBanner && cooldownPassed)) {
                outcomeLoggedForCurrentRound = false
                detectedWinner = null
                prediction = null
                lastPredictionFingerprint = null
                lastLoggedMessage = null
            }
        }

        var didRaceDataChange = false

        // ট্র্যাক ও স্লট আপডেট (সক্রিয় ফলাফল লগ থাকা অবস্থায় পুরনো রেসকে ওভাররাইট না করা)
        if (!outcomeLoggedForCurrentRound) {
            val incomingTrack = parsed.knownTrack?.takeIf { it != TrackType.UNKNOWN }
            if (incomingTrack != null && incomingTrack != knownTrack) {
                knownTrack = incomingTrack
                prediction = null
                lastPredictionFingerprint = null
                didRaceDataChange = true
            }
            if (parsed.knownSlot != null && parsed.knownSlot != knownSlot) {
                knownSlot = parsed.knownSlot
                didRaceDataChange = true
            }
        } else if (knownTrack == null && parsed.knownTrack != null && parsed.knownTrack != TrackType.UNKNOWN) {
            knownTrack = parsed.knownTrack
        }

        // ৩টি গাড়ির কার্ড ও অডস/পুল আপডেট
        if (!outcomeLoggedForCurrentRound) {
            if (hasCompleteThreeCars) {
                val mergedCards = mergeMissingOddsFromExisting(parsed.cards, cards)
                if (mergedCards != cards) {
                    cards = mergedCards
                    didRaceDataChange = true
                }
            } else if (cards.size == 3 && parsed.cards.isNotEmpty()) {
                val updated = updateMatchingVehicleOdds(cards, parsed.cards)
                if (updated != cards) {
                    cards = updated
                    didRaceDataChange = true
                }
            } else if (cards.isEmpty() && parsed.cards.isNotEmpty()) {
                cards = parsed.cards
            }
        } else if (cards.isEmpty() && hasCompleteThreeCars) {
            cards = parsed.cards
        }

        // পূর্ণাঙ্গ ডেটা থাকলে লাইভ প্রেডিকশন চালানো
        val activeTrack = knownTrack
        if (!outcomeLoggedForCurrentRound &&
            activeTrack != null &&
            activeTrack != TrackType.UNKNOWN &&
            cards.size == 3 &&
            cards.all { it.vehicle != null }
        ) {
            val fingerprint = buildPredictionFingerprint(activeTrack, cards)
            if (prediction == null || fingerprint != lastPredictionFingerprint) {
                val entries = cards.map { card ->
                    RaceEntry(
                        vehicle = card.vehicle!!,
                        odds = card.liveOdds,
                        poolMillions = card.poolMillions
                    )
                }
                prediction = engine.predictChamet3Slot(
                    entries = entries,
                    knownTrack = activeTrack
                )
                lastPredictionFingerprint = fingerprint
                didRaceDataChange = true
            }
        }

        // বিজয়ী শনাক্ত হলে অটো-লগ + সেলফ-লার্নিং
        var updatedSnapshot: EngineSnapshot? = null
        var newHistoryEntry: RoundHistoryEntry? = null

        val winner = parsed.detectedWinner
        if (winner != null && activeTrack != null && activeTrack != TrackType.UNKNOWN) {
            val validWinnerInRace = cards.isEmpty() || cards.any { it.vehicle == winner }
            if (validWinnerInRace && !outcomeLoggedForCurrentRound) {
                val activePrediction = prediction ?: if (cards.size == 3 && cards.all { it.vehicle != null }) {
                    engine.predictChamet3Slot(
                        entries = cards.map {
                            RaceEntry(it.vehicle!!, it.liveOdds, it.poolMillions)
                        },
                        knownTrack = activeTrack
                    ).also {
                        prediction = it
                        lastPredictionFingerprint = buildPredictionFingerprint(activeTrack, cards)
                    }
                } else {
                    null
                }

                engine.trainChametRound(
                    knownTrack = activeTrack,
                    hiddenTrack1 = null,
                    hiddenTrack2 = null,
                    predictedWinner = activePrediction?.primaryPick,
                    actualWinner = winner
                )

                val snapshotAfter = engine.snapshot()
                val entry = RoundHistoryEntry(
                    id = nowMillis,
                    timestampMillis = nowMillis,
                    primaryVisibleTrack = activeTrack,
                    hiddenTrack = null,
                    hiddenTrack2 = null,
                    predictedWinner = activePrediction?.primaryPick,
                    actualWinner = winner,
                    verdict = activePrediction?.verdict ?: VerdictType.SKIP,
                    confidenceMarginPct = activePrediction?.confidenceMarginPct ?: 0.0,
                    wasCorrect = activePrediction?.primaryPick != null && activePrediction.primaryPick == winner
                )

                outcomeLoggedForCurrentRound = true
                lastLoggedAtMillis = nowMillis
                lastLoggedLineupSignature = if (cards.size == 3 && cards.all { it.vehicle != null }) {
                    lineupSignature(activeTrack, cards)
                } else {
                    null
                }
                detectedWinner = winner
                val hitLabel = if (entry.wasCorrect) "সঠিক পিক!" else "অটো লার্ন"
                lastLoggedMessage = "অটো সেভ ($hitLabel): ${winner.label} জিতেছে"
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
            hasValidLineup = activeTrack != null && cards.size == 3 && cards.all { it.vehicle != null }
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
        outcomeLoggedForCurrentRound = false
        detectedWinner = null
        lastLoggedMessage = null
        lastPredictionFingerprint = null
        recomputePredictionIfReady()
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
        val activeTrack = knownTrack ?: TrackType.EXPRESSWAY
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
        engine.trainChametRound(
            knownTrack = activeTrack,
            hiddenTrack1 = null,
            hiddenTrack2 = null,
            predictedWinner = activePrediction?.primaryPick,
            actualWinner = winner
        )
        val snapshotAfter = engine.snapshot()
        val entry = RoundHistoryEntry(
            id = nowMillis,
            timestampMillis = nowMillis,
            primaryVisibleTrack = activeTrack,
            hiddenTrack = null,
            hiddenTrack2 = null,
            predictedWinner = activePrediction?.primaryPick,
            actualWinner = winner,
            verdict = activePrediction?.verdict ?: VerdictType.SKIP,
            confidenceMarginPct = activePrediction?.confidenceMarginPct ?: 0.0,
            wasCorrect = activePrediction?.primaryPick != null && activePrediction.primaryPick == winner
        )

        outcomeLoggedForCurrentRound = true
        lastLoggedAtMillis = nowMillis
        lastLoggedLineupSignature = if (cards.size == 3 && cards.all { it.vehicle != null }) {
            lineupSignature(activeTrack, cards)
        } else {
            null
        }
        detectedWinner = winner
        lastLoggedMessage = "১-ট্যাপ সেভ: ${winner.label} জিতেছে"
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
        val activeTrack = knownTrack ?: return
        if (activeTrack == TrackType.UNKNOWN) return
        if (cards.size != 3 || cards.any { it.vehicle == null }) return
        val entries = cards.map {
            RaceEntry(
                vehicle = it.vehicle!!,
                odds = it.liveOdds,
                poolMillions = it.poolMillions
            )
        }
        prediction = engine.predictChamet3Slot(entries = entries, knownTrack = activeTrack)
        lastPredictionFingerprint = buildPredictionFingerprint(activeTrack, cards)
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
        if (hasValidLineup) {
            val pickText = prediction?.primaryPick?.let { "পিক: ${it.label}" }
                ?: prediction?.let { "সতর্ক: ${it.mathLeader.label}" }
                ?: "বিশ্লেষণ চলছে"
            val trackLabel = knownTrack?.label ?: "?"
            return "$trackLabel (${knownSlot.label}) • $pickText"
        }
        val missing = buildList {
            if (knownTrack == null && parsed.knownTrack == null) add("ট্র্যাক")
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

    private fun lineupSignature(track: TrackType, list: List<ParsedVehicleCard>): String {
        val cars = list.mapNotNull { it.vehicle?.name }.sorted().joinToString(",")
        return "${track.name}|$cars"
    }

    private fun buildPredictionFingerprint(track: TrackType, list: List<ParsedVehicleCard>): String {
        val cardPart = list.joinToString(";") { card ->
            val name = card.vehicle?.name ?: "?"
            val oddsStr = card.liveOdds?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
            val poolStr = card.poolMillions?.let { String.format(Locale.US, "%.2f", it) } ?: "-"
            "$name:$oddsStr:$poolStr"
        }
        return "${track.name}|$cardPart"
    }

    companion object {
        const val NEW_ROUND_COOLDOWN_MS = 4_000L
    }
}
