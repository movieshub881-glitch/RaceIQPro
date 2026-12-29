package com.raceiq.pro.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.raceiq.pro.data.EnginePreferencesRepository
import com.raceiq.pro.data.EngineStorage
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VehicleSlotUi(
    val vehicle: Vehicle,
    val oddsText: String = "",
    val poolText: String = ""
)

data class RaceIQUiState(
    val slots: List<VehicleSlotUi> = listOf(
        VehicleSlotUi(Vehicle.SUPERCAR),
        VehicleSlotUi(Vehicle.SUV),
        VehicleSlotUi(Vehicle.MONSTER_TRUCK)
    ),
    val trackPercents: Map<TrackType, Int> = mapOf(
        TrackType.EXPRESSWAY to 60,
        TrackType.DIRT to 20
    ),
    val simulationCount: Int = 2000,
    val isSimulating: Boolean = false,
    val prediction: PredictionResult? = null,
    val inputError: String? = null,
    val selectedActualWinner: Vehicle? = null,
    val selectedHiddenTrack: TrackType = TrackType.POTHOLES,
    val outcomeSavedForCurrentPrediction: Boolean = false,
    val outcomeRecordedMessage: String? = null,
    val engineSnapshot: EngineSnapshot = EngineSnapshot(),
    val history: List<RoundHistoryEntry> = emptyList()
) {
    val knownTotalPct: Int get() = trackPercents.values.sum().coerceIn(0, 100)
    val unknownPct: Int get() = (100 - knownTotalPct).coerceAtLeast(0)
}

class RaceIQViewModel(
    private val storage: EngineStorage,
    private val engine: RaceIQEngine = RaceIQEngine(),
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val _uiState = MutableStateFlow(RaceIQUiState())
    val uiState: StateFlow<RaceIQUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = storage.dataFlow.first()
            engine.restore(saved.snapshot)
            _uiState.update {
                it.copy(
                    engineSnapshot = engine.snapshot(),
                    history = saved.history
                )
            }
        }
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
            val defaultAdd = remaining.coerceAtMost(25)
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

        val visibleFractions = snapshotState.trackPercents.mapValues { (_, pct) -> pct / 100.0 }
        val sims = snapshotState.simulationCount

        _uiState.update { it.copy(isSimulating = true, inputError = null) }

        viewModelScope.launch {
            val result = withContext(computeDispatcher) {
                engine.predict(
                    entries = parsedEntries,
                    visibleSegments = visibleFractions,
                    simulations = sims
                )
            }
            val suggestedHidden = TrackType.knownTypes.firstOrNull {
                it !in snapshotState.trackPercents.keys
            } ?: TrackType.POTHOLES

            _uiState.update {
                it.copy(
                    isSimulating = false,
                    prediction = result,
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

        val primaryVisible = state.trackPercents.maxByOrNull { it.value }?.key ?: TrackType.UNKNOWN
        val unknownFraction = state.unknownPct / 100.0
        val actualHiddenSegments = if (unknownFraction >= 0.05) {
            mapOf(state.selectedHiddenTrack to unknownFraction)
        } else {
            emptyMap()
        }

        engine.trainRound(
            visibleTrack = primaryVisible,
            actualHiddenSegments = actualHiddenSegments,
            predictedWinner = prediction.primaryPick,
            actualWinner = winner
        )

        val updatedSnapshot = engine.snapshot()
        val newEntry = RoundHistoryEntry(
            id = System.nanoTime(),
            timestampMillis = System.currentTimeMillis(),
            primaryVisibleTrack = primaryVisible,
            hiddenTrack = if (unknownFraction >= 0.05) state.selectedHiddenTrack else null,
            predictedWinner = prediction.primaryPick,
            actualWinner = winner,
            verdict = prediction.verdict,
            confidenceMarginPct = prediction.confidenceMarginPct,
            wasCorrect = prediction.primaryPick != null && prediction.primaryPick == winner
        )
        val updatedHistory = (listOf(newEntry) + state.history)
            .take(EnginePreferencesRepository.MAX_HISTORY_ITEMS)

        viewModelScope.launch {
            storage.save(updatedSnapshot, updatedHistory)
            _uiState.update {
                it.copy(
                    engineSnapshot = updatedSnapshot,
                    history = updatedHistory,
                    outcomeSavedForCurrentPrediction = true,
                    outcomeRecordedMessage = "ফলাফল সেভ হয়েছে — ইঞ্জিন নতুন ডেটা থেকে শিখে নিয়েছে!"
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
        viewModelScope.launch {
            storage.save(updatedSnapshot, emptyList())
            _uiState.update {
                it.copy(
                    engineSnapshot = updatedSnapshot,
                    history = emptyList(),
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

    class Factory(private val storage: EngineStorage) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RaceIQViewModel(storage = storage) as T
        }
    }
}
