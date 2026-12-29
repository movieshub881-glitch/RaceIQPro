package com.raceiq.pro.ui

import com.raceiq.pro.data.EngineStorage
import com.raceiq.pro.data.PersistedEngineData
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class RaceIQViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeStorage(initial: PersistedEngineData = PersistedEngineData()) : EngineStorage {
        private val flow = MutableStateFlow(initial)
        override val dataFlow: Flow<PersistedEngineData> = flow
        var saveCount = 0

        override suspend fun save(snapshot: EngineSnapshot, history: List<RoundHistoryEntry>) {
            saveCount++
            flow.value = PersistedEngineData(snapshot, history)
        }
    }

    @Test
    fun selectVehicleSwapsDuplicatesToKeepThreeDistinctVehicles() = runTest(testDispatcher) {
        val vm = RaceIQViewModel(
            storage = FakeStorage(),
            engine = RaceIQEngine(Random(1)),
            computeDispatcher = testDispatcher
        )
        advanceUntilIdle()

        val initialSlot0 = vm.uiState.value.slots[0].vehicle
        val initialSlot1 = vm.uiState.value.slots[1].vehicle

        vm.selectVehicle(0, initialSlot1)
        val slots = vm.uiState.value.slots
        assertEquals(initialSlot1, slots[0].vehicle)
        assertEquals(initialSlot0, slots[1].vehicle)
        assertEquals(3, slots.map { it.vehicle }.distinct().size)
    }

    @Test
    fun trackPercentsNeverExceed100AndUpdateUnknownRemainder() = runTest(testDispatcher) {
        val vm = RaceIQViewModel(
            storage = FakeStorage(),
            engine = RaceIQEngine(Random(2)),
            computeDispatcher = testDispatcher
        )
        advanceUntilIdle()

        vm.applyTrackPreset(mapOf(TrackType.EXPRESSWAY to 70))
        vm.setTrackPercent(TrackType.DIRT, 50) // clamped to 30

        val state = vm.uiState.value
        assertEquals(30, state.trackPercents[TrackType.DIRT])
        assertEquals(100, state.knownTotalPct)
        assertEquals(0, state.unknownPct)
    }

    @Test
    fun runPredictionAndRecordOutcomeUpdatesPersistedState() = runTest(testDispatcher) {
        val storage = FakeStorage()
        val vm = RaceIQViewModel(
            storage = storage,
            engine = RaceIQEngine(Random(42)),
            computeDispatcher = testDispatcher
        )
        advanceUntilIdle()

        vm.applyTrackPreset(mapOf(TrackType.EXPRESSWAY to 60))
        vm.runPrediction()
        advanceUntilIdle()

        val predicted = vm.uiState.value.prediction
        assertNotNull(predicted)
        assertNull(vm.uiState.value.inputError)

        vm.selectActualHiddenTrack(TrackType.POTHOLES)
        vm.selectActualWinner(Vehicle.MONSTER_TRUCK)
        vm.recordOutcome()
        advanceUntilIdle()

        val afterTrain = vm.uiState.value
        assertTrue(afterTrain.outcomeSavedForCurrentPrediction)
        assertEquals(1, afterTrain.engineSnapshot.roundsTrained)
        assertEquals(1, afterTrain.history.size)
        assertEquals(1, storage.saveCount)

        vm.setSpeedMode(SpeedAggregationMode.ARITHMETIC_WEIGHTED)
        advanceUntilIdle()
        assertEquals(SpeedAggregationMode.ARITHMETIC_WEIGHTED, vm.uiState.value.engineSnapshot.speedMode)

        vm.resetLearning()
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.engineSnapshot.roundsTrained)
        assertTrue(vm.uiState.value.history.isEmpty())
    }
}
