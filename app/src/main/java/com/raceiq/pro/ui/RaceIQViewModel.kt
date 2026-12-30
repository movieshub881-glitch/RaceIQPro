package com.raceiq.pro.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.raceiq.pro.data.EnginePreferencesRepository
import com.raceiq.pro.data.EngineStorage
import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.BettingPoolSample
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PoolDynamicsEntry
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
import com.raceiq.pro.llm.AiModelCatalog
import com.raceiq.pro.llm.AiModelSpec
import com.raceiq.pro.llm.InstalledCustomModel
import com.raceiq.pro.llm.LocalModelManager
import com.raceiq.pro.llm.ModelInstallState
import com.raceiq.pro.llm.OnDeviceLlmJudgeRunner
import com.raceiq.pro.llm.OnDeviceLlmState
import com.raceiq.pro.llm.RemoteJudgeConfig
import com.raceiq.pro.llm.RemoteLlmJudgeClient
import com.raceiq.pro.ocr.ParsedScreenshotResult
import com.raceiq.pro.ocr.ParsedVehicleCard
import com.raceiq.pro.ocr.ScreenshotAnalyzer
import com.raceiq.pro.service.LiveOverlayBus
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
    val poolText: String = "",
    val first10sPoolText: String = "",
    val second10sPoolText: String = ""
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
    val manualTimelineEnabled: Boolean = false,
    val bettingDurationSecondsText: String = "25",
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
    val liveOverlay: LiveOverlayState = LiveOverlayState(),
    val modelCatalog: List<AiModelSpec> = AiModelCatalog.builtInSpecs,
    val modelInstallStates: Map<String, ModelInstallState> = emptyMap(),
    val customModels: List<InstalledCustomModel> = emptyList(),
    val selectedModelPath: String? = null,
    val onDeviceLlmState: OnDeviceLlmState = OnDeviceLlmState(),
    val remoteJudgeConfig: RemoteJudgeConfig = RemoteJudgeConfig(),
    val isRunningLlmJudge: Boolean = false,
    val llmJudgeMessage: String? = null
) {
    val knownTotalPct: Int get() = trackPercents.values.sum().coerceIn(0, 100)
    val unknownPct: Int get() = (100 - knownTotalPct).coerceAtLeast(0)
}

class RaceIQViewModel(
    private val storage: EngineStorage,
    private val engine: RaceIQEngine = RaceIQEngine(),
    private val screenshotAnalyzer: ScreenshotAnalyzer? = null,
    private val liveOverlayFlow: StateFlow<LiveOverlayState>? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val modelManager: LocalModelManager? = null,
    private val onDeviceJudge: OnDeviceLlmJudgeRunner? = null,
    private val remoteJudgeClient: RemoteLlmJudgeClient? = null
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
        if (remoteJudgeClient != null) {
            _uiState.update { it.copy(remoteJudgeConfig = remoteJudgeClient.loadConfig()) }
        }
        if (modelManager != null) {
            viewModelScope.launch {
                modelManager.installStates.collect { map ->
                    _uiState.update { it.copy(modelInstallStates = map) }
                }
            }
            viewModelScope.launch {
                modelManager.customModels.collect { list ->
                    _uiState.update { it.copy(customModels = list) }
                }
            }
            viewModelScope.launch {
                modelManager.selectedModelPath.collect { path ->
                    _uiState.update { it.copy(selectedModelPath = path) }
                }
            }
        }
        if (onDeviceJudge != null) {
            viewModelScope.launch {
                onDeviceJudge.state.collect { llm ->
                    _uiState.update { it.copy(onDeviceLlmState = llm) }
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

    fun setManualTimelineEnabled(enabled: Boolean) {
        _uiState.update { it.copy(manualTimelineEnabled = enabled, inputError = null) }
    }

    fun updateBettingDuration(rawText: String) {
        val digits = rawText.filter { it.isDigit() }.take(2)
        _uiState.update { it.copy(bettingDurationSecondsText = digits, inputError = null) }
    }

    fun updateFirst10sPool(slotIndex: Int, rawText: String) {
        if (slotIndex !in 0..2) return
        val filtered = filterDecimalInput(rawText)
        _uiState.update { state ->
            val updated = state.slots.toMutableList()
            updated[slotIndex] = updated[slotIndex].copy(first10sPoolText = filtered)
            state.copy(slots = updated, inputError = null)
        }
    }

    fun updateSecond10sPool(slotIndex: Int, rawText: String) {
        if (slotIndex !in 0..2) return
        val filtered = filterDecimalInput(rawText)
        _uiState.update { state ->
            val updated = state.slots.toMutableList()
            updated[slotIndex] = updated[slotIndex].copy(second10sPoolText = filtered)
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

        val durationSec = snapshotState.bettingDurationSecondsText.toIntOrNull()?.coerceIn(20, 60) ?: 25
        val useManualTimeline = snapshotState.manualTimelineEnabled && snapshotState.slots.any {
            it.first10sPoolText.isNotBlank() || it.second10sPoolText.isNotBlank()
        }

        val resolvedEntries: List<RaceEntry>
        val resolvedSamples: List<BettingPoolSample>
        val resolvedDynamics: List<PoolDynamicsEntry>

        if (useManualTimeline) {
            val f10Map = mutableMapOf<Vehicle, Double>()
            val s10CumMap = mutableMapOf<Vehicle, Double>()
            val endMap = mutableMapOf<Vehicle, Double>()
            val oddsMap = mutableMapOf<Vehicle, Double>()
            val updatedEntries = mutableListOf<RaceEntry>()

            for (entry in parsedEntries) {
                val slotUi = snapshotState.slots.first { it.vehicle == entry.vehicle }
                val f10 = (slotUi.first10sPoolText.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
                val s10Add = (slotUi.second10sPoolText.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
                val cum20 = f10 + s10Add
                val endTotal = (entry.poolMillions ?: cum20).coerceAtLeast(cum20)
                f10Map[entry.vehicle] = f10
                s10CumMap[entry.vehicle] = cum20
                endMap[entry.vehicle] = endTotal
                entry.odds?.let { oddsMap[entry.vehicle] = it }
                updatedEntries += entry.copy(poolMillions = endTotal.takeIf { it > 0.0 } ?: entry.poolMillions)
            }
            resolvedEntries = updatedEntries
            resolvedSamples = listOf(
                BettingPoolSample(timestampMillis = 0L, poolsMillions = parsedEntries.associate { it.vehicle to 0.0 }, oddsByVehicle = oddsMap),
                BettingPoolSample(timestampMillis = 10_000L, poolsMillions = f10Map, oddsByVehicle = oddsMap),
                BettingPoolSample(timestampMillis = 20_000L, poolsMillions = s10CumMap, oddsByVehicle = oddsMap),
                BettingPoolSample(timestampMillis = durationSec * 1000L, countdownSec = 0, poolsMillions = endMap, oddsByVehicle = oddsMap)
            )
            val totalDeltaAfter10s = resolvedEntries.sumOf { e ->
                ((endMap[e.vehicle] ?: 0.0) - (f10Map[e.vehicle] ?: 0.0)).coerceAtLeast(0.0)
            }
            resolvedDynamics = resolvedEntries.map { e ->
                val f10 = f10Map[e.vehicle] ?: 0.0
                val endP = endMap[e.vehicle] ?: 0.0
                val inflow = if (totalDeltaAfter10s > 0.0) {
                    (((endP - f10).coerceAtLeast(0.0)) / totalDeltaAfter10s) * 100.0
                } else {
                    null
                }
                PoolDynamicsEntry(
                    vehicle = e.vehicle,
                    initialOdds = e.odds,
                    currentOdds = e.odds,
                    initialPoolMillions = f10.takeIf { it > 0.0 },
                    currentPoolMillions = endP.takeIf { it > 0.0 },
                    inflowSharePct = inflow
                )
            }
        } else {
            resolvedEntries = parsedEntries
            val liveVehicles = snapshotState.liveOverlay.bettingSamples.lastOrNull()?.poolsMillions?.keys ?: emptySet()
            val slotVehicles = parsedEntries.map { it.vehicle }.toSet()
            resolvedSamples = if (liveVehicles == slotVehicles && slotVehicles.size == 3) {
                snapshotState.liveOverlay.bettingSamples
            } else {
                emptyList()
            }
            resolvedDynamics = emptyList()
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
                        entries = resolvedEntries,
                        knownTrack = knownTrack,
                        simulations = sims,
                        knownSlot = snapshotState.chametKnownSlot,
                        history = currentHistory,
                        poolDynamics = resolvedDynamics,
                        bettingSamples = resolvedSamples
                    )
                    PredictionInputMode.CUSTOM_SEGMENTS -> engine.predict(
                        entries = resolvedEntries,
                        visibleSegments = visibleFractions,
                        simulations = sims,
                        history = currentHistory,
                        poolDynamics = resolvedDynamics,
                        bettingSamples = resolvedSamples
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
            val shouldRunAiAudit = onDeviceJudge?.state?.value?.loadedModelPath != null ||
                _uiState.value.remoteJudgeConfig.isConfigured
            if (shouldRunAiAudit) {
                runSupremeJudgeAiAudit(result)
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
        val timeline = prediction.bettingTimeline
        val winnerOdds = state.slots.firstOrNull { it.vehicle == winner }?.oddsText?.toDoubleOrNull()
        val fallbackPoolTotal = state.slots.mapNotNull { it.poolText.toDoubleOrNull() }.takeIf { it.isNotEmpty() }?.sum()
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
            hadBaitTrap = psych?.signals?.any { it.type == com.raceiq.pro.engine.PsychologySignalType.ANCHORING_BAIT_TRAP } == true,
            totalPoolMillions = timeline?.endTotalPoolM?.takeIf { it > 0.0 } ?: fallbackPoolTotal,
            first10sPoolMillions = timeline?.takeIf { it.hasMultiSecondSamples }?.first10sTotalM,
            second10sPoolMillions = timeline?.takeIf { it.hasMultiSecondSamples }?.second10sTotalM,
            lateEndPoolMillions = timeline?.takeIf { it.hasMultiSecondSamples }?.lateEndTotalM,
            bettingSpeedMPerSec = timeline?.takeIf { it.hasMultiSecondSamples }?.overallSpeedMPerSec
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

    fun downloadAiModel(spec: AiModelSpec) {
        modelManager?.startDownload(spec)
    }

    fun cancelAiModelDownload(modelId: String) {
        modelManager?.cancelDownload(modelId)
    }

    fun importCustomAiModel(uri: Uri, targetSpec: AiModelSpec? = null) {
        val mgr = modelManager ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(llmJudgeMessage = "মডেল ফাইল ইমপোর্ট হচ্ছে...") }
            mgr.importModelFromUri(uri, targetSpec).fold(
                onSuccess = { imported ->
                    _uiState.update {
                        it.copy(
                            selectedModelPath = imported.filePath,
                            llmJudgeMessage = "${imported.fileName} ইমপোর্ট সম্পন্ন — এখন 'লোড' চাপুন।"
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(llmJudgeMessage = "ইমপোর্ট ব্যর্থ: ${e.message ?: "অবৈধ ফাইল"}")
                    }
                }
            )
        }
    }

    fun loadLocalAiModel(filePath: String, spec: AiModelSpec? = null) {
        val runner = onDeviceJudge ?: return
        modelManager?.selectActiveModelPath(filePath)
        viewModelScope.launch {
            _uiState.update { it.copy(llmJudgeMessage = "অন-ডিভাইস AI মডেল লোড হচ্ছে...") }
            runner.loadModel(filePath, spec).fold(
                onSuccess = {
                    val stateNow = _uiState.value
                    _uiState.update { it.copy(llmJudgeMessage = "${runner.state.value.loadedModelName ?: "AI মডেল"} প্রস্তুত!") }
                    stateNow.prediction?.let { pred ->
                        runSupremeJudgeAiAudit(pred)
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(llmJudgeMessage = "মডেল লোড ব্যর্থ: ${e.message ?: "ত্রুটি"}")
                    }
                }
            )
        }
    }

    fun unloadLocalAiModel() {
        val runner = onDeviceJudge ?: return
        viewModelScope.launch {
            runner.unloadModel()
            modelManager?.selectActiveModelPath(null)
            _uiState.update { it.copy(llmJudgeMessage = "লোকাল AI মডেল আনলোড করা হয়েছে।") }
        }
    }

    fun deleteLocalAiModel(filePath: String) {
        val runner = onDeviceJudge
        val mgr = modelManager ?: return
        viewModelScope.launch {
            if (runner?.state?.value?.loadedModelPath == filePath) {
                runner.unloadModel()
            }
            mgr.deleteModelByPath(filePath)
            _uiState.update { it.copy(llmJudgeMessage = "মডেল ফাইল মুছে ফেলা হয়েছে।") }
        }
    }

    fun updateRemoteJudgeConfig(config: RemoteJudgeConfig) {
        remoteJudgeClient?.saveConfig(config)
        val badge = onDeviceJudge?.state?.value?.loadedModelName
            ?: config.takeIf { it.isConfigured }?.modelName
        LiveOverlayBus.update { it.copy(activeAiJudgeLabel = badge) }
        _uiState.update {
            it.copy(
                remoteJudgeConfig = config,
                llmJudgeMessage = if (config.isConfigured) {
                    "রিমোট AI জাজ (${config.modelName}) সেভ হয়েছে!"
                } else {
                    "রিমোট AI জাজ বন্ধ রয়েছে"
                }
            )
        }
    }

    fun runSupremeJudgeAiAudit(targetPrediction: PredictionResult? = null) {
        val state = _uiState.value
        val activePred = targetPrediction ?: state.prediction ?: return
        val localLoaded = onDeviceJudge?.state?.value?.loadedModelPath != null
        val remoteCfg = state.remoteJudgeConfig
        if (!localLoaded && !remoteCfg.isConfigured) {
            _uiState.update {
                it.copy(llmJudgeMessage = "আগে লার্নিং/মডেল হাব থেকে একটি AI মডেল ডাউনলোড ও লোড করুন (অথবা API কনফিগার করুন)।")
            }
            return
        }

        val entries = state.slots.map { slot ->
            RaceEntry(
                vehicle = slot.vehicle,
                odds = slot.oddsText.toDoubleOrNull(),
                poolMillions = slot.poolText.toDoubleOrNull()
            )
        }
        val activeTrack = if (state.inputMode == PredictionInputMode.CHAMET_3_SLOT) {
            state.chametKnownTrack
        } else {
            state.trackPercents.maxByOrNull { it.value }?.key
        }
        val activeSlot = if (state.inputMode == PredictionInputMode.CHAMET_3_SLOT) state.chametKnownSlot else null

        viewModelScope.launch {
            _uiState.update { it.copy(isRunningLlmJudge = true, llmJudgeMessage = "সর্বোচ্চ AI বিচারক পর্যবেক্ষণ ও বিশ্লেষণ করছে...") }
            val auditResult: Result<com.raceiq.pro.engine.LlmJudgeAudit> = if (localLoaded && onDeviceJudge != null) {
                onDeviceJudge.adjudicateRace(
                    result = activePred,
                    entries = entries,
                    knownTrack = activeTrack,
                    knownSlot = activeSlot,
                    history = state.history
                )
            } else if (remoteJudgeClient != null && remoteCfg.isConfigured) {
                runCatching {
                    remoteJudgeClient.evaluate(
                        config = remoteCfg,
                        result = activePred,
                        entries = entries,
                        knownTrack = activeTrack,
                        knownSlot = activeSlot,
                        history = state.history
                    )
                }
            } else {
                Result.failure(IllegalStateException("No AI model available"))
            }

            auditResult.fold(
                onSuccess = { audit ->
                    _uiState.update { cur ->
                        val basePred = cur.prediction ?: activePred
                        val updatedJudge = basePred.supremeJudge?.copy(llmAudit = audit)
                        cur.copy(
                            isRunningLlmJudge = false,
                            prediction = basePred.copy(supremeJudge = updatedJudge),
                            llmJudgeMessage = "${audit.modelDisplayName} চূড়ান্ত পর্যবেক্ষণ দিয়েছে (${audit.latencyMs}ms)"
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isRunningLlmJudge = false,
                            llmJudgeMessage = "AI জাজ ব্যর্থ: ${e.message ?: "ত্রুটি"}"
                        )
                    }
                }
            )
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
        private val liveOverlayFlow: StateFlow<LiveOverlayState>? = null,
        private val modelManager: LocalModelManager? = null,
        private val onDeviceJudge: OnDeviceLlmJudgeRunner? = null,
        private val remoteJudgeClient: RemoteLlmJudgeClient? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RaceIQViewModel(
                storage = storage,
                engine = engine,
                screenshotAnalyzer = screenshotAnalyzer,
                liveOverlayFlow = liveOverlayFlow,
                modelManager = modelManager,
                onDeviceJudge = onDeviceJudge,
                remoteJudgeClient = remoteJudgeClient
            ) as T
        }
    }
}
