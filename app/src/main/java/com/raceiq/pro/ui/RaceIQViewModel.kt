package com.raceiq.pro.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.raceiq.pro.data.EnginePreferencesRepository
import com.raceiq.pro.data.EngineStorage
import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PredictionInputMode
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoadAnalysisMode
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.UpcomingRoadPrediction
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.ocr.ParsedScreenshotResult
import com.raceiq.pro.ocr.ParsedVehicleCard
import com.raceiq.pro.ocr.ScreenshotAnalyzer
import com.raceiq.pro.service.LiveOverlayState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

data class VehicleSlotUi(
    val vehicle: Vehicle,
    val oddsText: String = "",
    val poolText: String = ""
)

data class RaceIQUiState(
    val inputMode: PredictionInputMode = PredictionInputMode.CHAMET_3_SLOT,
    val chametKnownTrack: TrackType = TrackType.EXPRESSWAY,
    val chametKnownSlot: TrackSlot = TrackSlot.MIDDLE,
    val chametHiddenTrack1: TrackType = TrackType.POTHOLES,
    val chametHiddenTrack2: TrackType = TrackType.DIRT,
    val slots: List<VehicleSlotUi> = listOf(
        VehicleSlotUi(Vehicle.SUPERCAR),
        VehicleSlotUi(Vehicle.SUV),
        VehicleSlotUi(Vehicle.MONSTER_TRUCK)
    ),
    val trackPercents: Map<TrackType, Int> = mapOf(
        TrackType.EXPRESSWAY to 20
    ),
    val simulationCount: Int = 3000,
    val isSimulating: Boolean = false,
    val isAnalyzingScreenshot: Boolean = false,
    val screenshotStatusMessage: String? = null,
    val screenshotWarnings: List<String> = emptyList(),
    val prediction: PredictionResult? = null,
    val inputError: String? = null,
    val selectedActualWinner: Vehicle? = null,
    val selectedHiddenTrack: TrackType = TrackType.POTHOLES,
    val outcomeSavedForCurrentPrediction: Boolean = false,
    val outcomeRecordedMessage: String? = null,
    val engineSnapshot: EngineSnapshot = EngineSnapshot(),
    val history: List<RoundHistoryEntry> = emptyList(),
    val ongoingRoadSegments: List<AnalyzedRoadSegment> = emptyList(),
    val upcomingRoadPrediction: UpcomingRoadPrediction? = null,
    val discoveredTechniques: List<com.raceiq.pro.engine.DiscoveredTechnique> = emptyList(),
    val liveOverlay: LiveOverlayState = LiveOverlayState()
) {
    val knownTotalPct: Int get() = trackPercents.values.sum().coerceIn(0, 100)
    val unknownPct: Int get() = (100 - knownTotalPct).coerceAtLeast(0)
}

class RaceIQViewModel(
    private val storage: EngineStorage,
    private val engine: RaceIQEngine = RaceIQEngine(),
    private val screenshotAnalyzer: ScreenshotAnalyzer? = null,
    private val liveOverlayFlow: StateFlow<LiveOverlayState>? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val _uiState = MutableStateFlow(RaceIQUiState())
    val uiState: StateFlow<RaceIQUiState> = _uiState.asStateFlow()
    private var lastSyncedOverlaySequence: Long = 0L

    init {
        viewModelScope.launch {
            storage.dataFlow.collect { saved ->
                engine.restore(saved.snapshot)
                val mined = engine.mineDiscoveredTechniques(saved.history)
                _uiState.update { current ->
                    current.copy(
                        engineSnapshot = engine.snapshot(),
                        history = saved.history,
                        discoveredTechniques = current.liveOverlay.discoveredTechniques.takeIf { it.isNotEmpty() } ?: mined,
                        upcomingRoadPrediction = current.liveOverlay.upcomingRoadPrediction
                            ?: engine.predictUpcomingRoads(current.chametKnownTrack, current.chametKnownSlot)
                    )
                }
            }
        }
        if (liveOverlayFlow != null) {
            viewModelScope.launch {
                liveOverlayFlow.collect { overlay ->
                    applyLiveOverlayState(overlay)
                }
            }
        }
    }

    fun setInputMode(mode: PredictionInputMode) {
        _uiState.update {
            it.copy(
                inputMode = mode,
                inputError = null,
                outcomeRecordedMessage = null
            )
        }
    }

    fun selectChametKnownTrack(track: TrackType) {
        _uiState.update {
            it.copy(
                chametKnownTrack = track,
                upcomingRoadPrediction = engine.predictUpcomingRoads(track, it.chametKnownSlot),
                inputError = null,
                outcomeRecordedMessage = null
            )
        }
    }

    fun selectChametKnownSlot(slot: TrackSlot) {
        _uiState.update {
            it.copy(
                chametKnownSlot = slot,
                upcomingRoadPrediction = engine.predictUpcomingRoads(it.chametKnownTrack, slot)
            )
        }
    }

    fun selectChametHiddenTrack1(track: TrackType) {
        if (track == TrackType.UNKNOWN) return
        _uiState.update { it.copy(chametHiddenTrack1 = track) }
    }

    fun selectChametHiddenTrack2(track: TrackType) {
        if (track == TrackType.UNKNOWN) return
        _uiState.update { it.copy(chametHiddenTrack2 = track) }
    }

    fun selectVehicle(slotIndex: Int, newVehicle: Vehicle) {
        if (slotIndex !in 0..2) return
        _uiState.update { state ->
            val currentSlots = state.slots.toMutableList()
            val existingIndex = currentSlots.indexOfFirst { it.vehicle == newVehicle }
            if (existingIndex == slotIndex) return@update state
            if (existingIndex != -1) {
                val displaced = currentSlots[slotIndex].vehicle
                currentSlots[existingIndex] = currentSlots[existingIndex].copy(vehicle = displaced)
            }
            currentSlots[slotIndex] = currentSlots[slotIndex].copy(vehicle = newVehicle)
            state.copy(
                slots = currentSlots,
                inputError = null,
                outcomeRecordedMessage = null
            )
        }
    }

    fun updateOdds(slotIndex: Int, rawText: String) {
        if (slotIndex !in 0..2) return
        val filtered = filterDecimalInput(rawText)
        _uiState.update { state ->
            val updated = state.slots.toMutableList()
            updated[slotIndex] = updated[slotIndex].copy(oddsText = filtered)
            state.copy(slots = updated, inputError = null)
        }
    }

    fun updatePool(slotIndex: Int, rawText: String) {
        if (slotIndex !in 0..2) return
        val filtered = filterDecimalInput(rawText)
        _uiState.update { state ->
            val updated = state.slots.toMutableList()
            updated[slotIndex] = updated[slotIndex].copy(poolText = filtered)
            state.copy(slots = updated, inputError = null)
        }
    }

    fun setTrackPercent(track: TrackType, requestedPct: Int) {
        if (track == TrackType.UNKNOWN) return
        _uiState.update { state ->
            val otherSum = state.trackPercents.filterKeys { it != track }.values.sum()
            val maxAllowed = (100 - otherSum).coerceAtLeast(0)
            val clamped = requestedPct.coerceIn(0, maxAllowed)
            val updatedMap = state.trackPercents.toMutableMap()
            if (clamped == 0) {
                updatedMap.remove(track)
            } else {
                updatedMap[track] = clamped
            }
            state.copy(
                trackPercents = updatedMap,
                inputError = null,
                outcomeRecordedMessage = null
            )
        }
    }

    fun toggleTrackPresence(track: TrackType) {
        if (track == TrackType.UNKNOWN) return
        val current = _uiState.value.trackPercents[track] ?: 0
        if (current > 0) {
            setTrackPercent(track, 0)
        } else {
            val remaining = _uiState.value.unknownPct
            val defaultAdd = remaining.coerceAtMost(20)
            if (defaultAdd > 0) {
                setTrackPercent(track, defaultAdd)
            }
        }
    }

    fun applyTrackPreset(segments: Map<TrackType, Int>) {
        val cleaned = segments
            .filterKeys { it != TrackType.UNKNOWN }
            .filterValues { it > 0 }
        val total = cleaned.values.sum()
        if (total > 100) return
        _uiState.update {
            it.copy(
                trackPercents = cleaned,
                inputError = null,
                outcomeRecordedMessage = null
            )
        }
    }

    fun setSimulationCount(count: Int) {
        if (count <= 0) return
        _uiState.update { it.copy(simulationCount = count) }
    }

    fun analyzeScreenshot(uri: Uri) {
        val analyzer = screenshotAnalyzer ?: return
        _uiState.update {
            it.copy(
                isAnalyzingScreenshot = true,
                screenshotStatusMessage = null,
                screenshotWarnings = emptyList(),
                inputError = null
            )
        }
        viewModelScope.launch {
            val parsedResult = runCatching {
                withContext(computeDispatcher) {
                    analyzer.analyze(uri)
                }
            }
            parsedResult.onSuccess { parsed ->
                applyParsedScreenshot(parsed)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isAnalyzingScreenshot = false,
                        inputError = "স্ক্রিনশট পড়া যায়নি: ${err.localizedMessage ?: "অজানা ত্রুটি"}"
                    )
                }
            }
        }
    }

    internal fun applyParsedScreenshot(parsed: ParsedScreenshotResult) {
        val current = _uiState.value
        val nextSlots = buildSlotsFromCards(parsed.cards, current.slots)
        val ongoingSegs = parsed.roadAnalysis.segments
        val nextKnownTrack = parsed.knownTrack ?: current.chametKnownTrack
        val nextKnownSlot = parsed.knownSlot ?: current.chametKnownSlot

        if (parsed.roadAnalysis.mode == RoadAnalysisMode.ONGOING_RACE && ongoingSegs.isNotEmpty()) {
            engine.observeOngoingRoadLayout(nextKnownTrack, nextKnownSlot, ongoingSegs)
            val snap = engine.snapshot()
            val currentHist = current.history
            viewModelScope.launch {
                storage.save(snap, currentHist)
            }
        }

        val totalsMap = parsed.roadAnalysis.totalsByTrack
        val ongoingPercents = if (totalsMap.isNotEmpty()) {
            totalsMap.mapValues { (_, pct) -> pct.roundToInt().coerceIn(1, 100) }
        } else {
            current.trackPercents
        }
        val nextMode = if (ongoingSegs.isNotEmpty()) {
            PredictionInputMode.CUSTOM_SEGMENTS
        } else {
            PredictionInputMode.CHAMET_3_SLOT
        }
        val forecast = engine.predictUpcomingRoads(
            knownTrack = if (ongoingSegs.isNotEmpty()) null else parsed.knownTrack ?: nextKnownTrack,
            knownSlot = if (ongoingSegs.isNotEmpty()) null else nextKnownSlot
        )

        _uiState.update {
            it.copy(
                inputMode = nextMode,
                chametKnownTrack = nextKnownTrack,
                chametKnownSlot = nextKnownSlot,
                slots = nextSlots,
                trackPercents = ongoingPercents,
                ongoingRoadSegments = ongoingSegs,
                upcomingRoadPrediction = forecast,
                isAnalyzingScreenshot = false,
                screenshotStatusMessage = "স্ক্রিনশট রিড: ${parsed.summaryText()}",
                screenshotWarnings = parsed.warnings,
                inputError = null,
                outcomeRecordedMessage = null
            )
        }

        if (parsed.isComplete || (ongoingSegs.isNotEmpty() && parsed.cards.mapNotNull { c -> c.vehicle }.distinct().size == 3)) {
            runPrediction()
        }
    }

    internal fun applyLiveOverlayState(overlay: LiveOverlayState) {
        val shouldSyncRaceData = overlay.syncSequence > 0L && overlay.syncSequence != lastSyncedOverlaySequence
        if (shouldSyncRaceData) {
            lastSyncedOverlaySequence = overlay.syncSequence
        }

        _uiState.update { current ->
            val forecast = overlay.upcomingRoadPrediction
                ?: current.upcomingRoadPrediction
                ?: engine.predictUpcomingRoads(current.chametKnownTrack, current.chametKnownSlot)
            val techniques = overlay.discoveredTechniques.takeIf { it.isNotEmpty() }
                ?: overlay.prediction?.activeTechniques?.takeIf { it.isNotEmpty() }
                ?: current.discoveredTechniques

            if (!shouldSyncRaceData) {
                current.copy(
                    liveOverlay = overlay,
                    ongoingRoadSegments = overlay.ongoingSegments,
                    upcomingRoadPrediction = forecast,
                    discoveredTechniques = techniques
                )
            } else {
                val nextSlots = if (overlay.cards.isNotEmpty()) {
                    buildSlotsFromCards(overlay.cards, current.slots)
                } else {
                    current.slots
                }
                val ongoing = overlay.ongoingSegments
                val nextTrackPercents = if (ongoing.isNotEmpty()) {
                    ongoing.groupBy { it.trackType }
                        .mapValues { (_, list) -> list.sumOf { s -> s.percentage }.roundToInt().coerceIn(1, 100) }
                } else {
                    current.trackPercents
                }
                current.copy(
                    inputMode = if (ongoing.isNotEmpty()) PredictionInputMode.CUSTOM_SEGMENTS else PredictionInputMode.CHAMET_3_SLOT,
                    chametKnownTrack = overlay.knownTrack ?: current.chametKnownTrack,
                    chametKnownSlot = overlay.knownSlot ?: current.chametKnownSlot,
                    slots = nextSlots,
                    trackPercents = nextTrackPercents,
                    ongoingRoadSegments = ongoing,
                    upcomingRoadPrediction = forecast,
                    discoveredTechniques = techniques,
                    prediction = overlay.prediction ?: current.prediction,
                    selectedActualWinner = overlay.detectedWinner
                        ?: overlay.prediction?.primaryPick
                        ?: overlay.prediction?.mathLeader
                        ?: current.selectedActualWinner,
                    outcomeSavedForCurrentPrediction = overlay.isOutcomeLogged,
                    outcomeRecordedMessage = overlay.lastLoggedMessage ?: current.outcomeRecordedMessage,
                    screenshotStatusMessage = "লাইভ অটো-লগার: ${overlay.statusMessage}",
                    inputError = null,
                    liveOverlay = overlay
                )
            }
        }
    }

    private fun buildSlotsFromCards(
        cards: List<ParsedVehicleCard>,
        existingSlots: List<VehicleSlotUi>
    ): List<VehicleSlotUi> {
        val nextSlots = existingSlots.toMutableList()
        val assignedVehicles = mutableSetOf<Vehicle>()
        for (i in 0..2) {
            val card = cards.getOrNull(i)
            val parsedVehicle = card?.vehicle
            if (parsedVehicle != null && parsedVehicle !in assignedVehicles) {
                assignedVehicles += parsedVehicle
                nextSlots[i] = VehicleSlotUi(
                    vehicle = parsedVehicle,
                    oddsText = card.liveOdds?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                    poolText = card.poolMillions?.let { String.format(Locale.US, "%.2f", it) }.orEmpty()
                )
            } else {
                val fallback = (listOf(nextSlots[i].vehicle) + Vehicle.entries)
                    .first { it !in assignedVehicles }
                assignedVehicles += fallback
                nextSlots[i] = VehicleSlotUi(
                    vehicle = fallback,
                    oddsText = card?.liveOdds?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                    poolText = card?.poolMillions?.let { String.format(Locale.US, "%.2f", it) }.orEmpty()
                )
            }
        }
        return nextSlots
    }

    fun runPrediction() {
        val snapshotState = _uiState.value
        val parsedEntries = mutableListOf<RaceEntry>()

        for ((idx, slot) in snapshotState.slots.withIndex()) {
            val odds = if (slot.oddsText.isBlank()) {
                null
            } else {
                slot.oddsText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                    ?: run {
                        _uiState.update {
                            it.copy(inputError = "গাড়ি #${idx + 1} (${slot.vehicle.label})-এর অডস ০-এর বেশি সঠিক সংখ্যা দিন")
                        }
                        return
                    }
            }

            val pool = if (slot.poolText.isBlank()) {
                null
            } else {
                slot.poolText.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                    ?: run {
                        _uiState.update {
                            it.copy(inputError = "গাড়ি #${idx + 1} (${slot.vehicle.label})-এর পুল ০-এর বেশি সঠিক সংখ্যা দিন")
                        }
                        return
                    }
            }

            parsedEntries += RaceEntry(vehicle = slot.vehicle, odds = odds, poolMillions = pool)
        }

        val sims = snapshotState.simulationCount
        val mode = snapshotState.inputMode
        val knownTrack = snapshotState.chametKnownTrack
        val visibleFractions = snapshotState.trackPercents.mapValues { (_, pct) -> pct / 100.0 }

        val currentHistory = snapshotState.history

        _uiState.update { it.copy(isSimulating = true, inputError = null) }

        viewModelScope.launch {
            val result = withContext(computeDispatcher) {
                when (mode) {
                    PredictionInputMode.CHAMET_3_SLOT -> engine.predictChamet3Slot(
                        entries = parsedEntries,
                        knownTrack = knownTrack,
                        simulations = sims,
                        knownSlot = snapshotState.chametKnownSlot,
                        history = currentHistory
                    )
                    PredictionInputMode.CUSTOM_SEGMENTS -> engine.predict(
                        entries = parsedEntries,
                        visibleSegments = visibleFractions,
                        simulations = sims,
                        history = currentHistory
                    )
                }
            }
            val suggestedHidden = TrackType.knownTypes.firstOrNull {
                it != knownTrack && it !in snapshotState.trackPercents.keys
            } ?: TrackType.POTHOLES

            _uiState.update {
                it.copy(
                    isSimulating = false,
                    prediction = result,
                    discoveredTechniques = result.activeTechniques,
                    selectedActualWinner = result.primaryPick ?: result.mathLeader,
                    selectedHiddenTrack = suggestedHidden,
                    outcomeSavedForCurrentPrediction = false,
                    outcomeRecordedMessage = null
                )
            }
        }
    }

    fun selectActualWinner(vehicle: Vehicle) {
        _uiState.update { it.copy(selectedActualWinner = vehicle) }
    }

    fun selectActualHiddenTrack(track: TrackType) {
        if (track == TrackType.UNKNOWN) return
        _uiState.update { it.copy(selectedHiddenTrack = track) }
    }

    fun recordOutcome() {
        val state = _uiState.value
        val prediction = state.prediction ?: return
        val winner = state.selectedActualWinner ?: return
        if (state.outcomeSavedForCurrentPrediction) return

        val primaryVisible: TrackType
        val hidden1: TrackType?
        val hidden2: TrackType?

        if (state.inputMode == PredictionInputMode.CHAMET_3_SLOT) {
            primaryVisible = state.chametKnownTrack
            hidden1 = state.chametHiddenTrack1
            hidden2 = state.chametHiddenTrack2
            engine.trainChametRound(
                knownTrack = primaryVisible,
                hiddenTrack1 = hidden1,
                hiddenTrack2 = hidden2,
                predictedWinner = prediction.primaryPick,
                actualWinner = winner
            )
        } else {
            primaryVisible = state.trackPercents.maxByOrNull { it.value }?.key ?: TrackType.UNKNOWN
            val unknownFraction = state.unknownPct / 100.0
            hidden1 = if (unknownFraction >= 0.05) state.selectedHiddenTrack else null
            hidden2 = null
            val actualHiddenSegments = if (hidden1 != null) mapOf(hidden1 to unknownFraction) else emptyMap()
            engine.trainRound(
                visibleTrack = primaryVisible,
                actualHiddenSegments = actualHiddenSegments,
                predictedWinner = prediction.primaryPick,
                actualWinner = winner
            )
        }

        val updatedSnapshot = engine.snapshot()
        val psych = prediction.psychologyReport
        val winnerOdds = state.slots.firstOrNull { it.vehicle == winner }?.oddsText?.toDoubleOrNull()
        val newEntry = RoundHistoryEntry(
            id = System.nanoTime(),
            timestampMillis = System.currentTimeMillis(),
            primaryVisibleTrack = primaryVisible,
            hiddenTrack = hidden1,
            hiddenTrack2 = hidden2,
            predictedWinner = prediction.primaryPick,
            actualWinner = winner,
            verdict = prediction.verdict,
            confidenceMarginPct = prediction.confidenceMarginPct,
            wasCorrect = prediction.primaryPick != null && prediction.primaryPick == winner,
            observedSegments = state.ongoingRoadSegments,
            crowdFavorite = psych?.crowdFavorite,
            crowdFavoriteSharePct = psych?.crowdFavoriteSharePct,
            mathLeader = prediction.mathLeader,
            actualWinnerOdds = winnerOdds,
            lateMoverVehicle = psych?.lateSmartMoneyVehicle,
            hadBaitTrap = psych?.signals?.any { it.type == com.raceiq.pro.engine.PsychologySignalType.ANCHORING_BAIT_TRAP } == true
        )
        val updatedHistory = (listOf(newEntry) + state.history)
            .take(EnginePreferencesRepository.MAX_HISTORY_ITEMS)
        val updatedTechniques = engine.mineDiscoveredTechniques(updatedHistory)

        viewModelScope.launch {
            storage.save(updatedSnapshot, updatedHistory)
            _uiState.update {
                it.copy(
                    engineSnapshot = updatedSnapshot,
                    history = updatedHistory,
                    discoveredTechniques = updatedTechniques,
                    outcomeSavedForCurrentPrediction = true,
                    outcomeRecordedMessage = "ফলাফল সেভ হয়েছে — ইঞ্জিন নতুন ডেটা ও সাইকোলজি থেকে শিখেছে!"
                )
            }
        }
    }

    fun setSpeedMode(mode: SpeedAggregationMode) {
        engine.setSpeedAggregationMode(mode)
        val updatedSnapshot = engine.snapshot()
        val history = _uiState.value.history
        viewModelScope.launch {
            storage.save(updatedSnapshot, history)
            _uiState.update { it.copy(engineSnapshot = updatedSnapshot) }
        }
    }

    fun resetLearning() {
        engine.reset()
        val updatedSnapshot = engine.snapshot()
        val updatedTechniques = engine.mineDiscoveredTechniques(emptyList())
        val updatedForecast = engine.predictUpcomingRoads(
            knownTrack = _uiState.value.chametKnownTrack,
            knownSlot = _uiState.value.chametKnownSlot
        )
        viewModelScope.launch {
            storage.save(updatedSnapshot, emptyList())
            _uiState.update {
                it.copy(
                    engineSnapshot = updatedSnapshot,
                    history = emptyList(),
                    discoveredTechniques = updatedTechniques,
                    upcomingRoadPrediction = updatedForecast,
                    ongoingRoadSegments = emptyList(),
                    outcomeSavedForCurrentPrediction = false,
                    outcomeRecordedMessage = null
                )
            }
        }
    }

    private fun filterDecimalInput(raw: String): String {
        val sb = StringBuilder()
        var dotSeen = false
        for (ch in raw) {
            when {
                ch.isDigit() -> sb.append(ch)
                ch == '.' && !dotSeen -> {
                    dotSeen = true
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    class Factory(
        private val storage: EngineStorage,
        private val engine: RaceIQEngine = RaceIQEngine(),
        private val screenshotAnalyzer: ScreenshotAnalyzer? = null,
        private val liveOverlayFlow: StateFlow<LiveOverlayState>? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RaceIQViewModel(
                storage = storage,
                engine = engine,
                screenshotAnalyzer = screenshotAnalyzer,
                liveOverlayFlow = liveOverlayFlow
            ) as T
        }
    }
}
