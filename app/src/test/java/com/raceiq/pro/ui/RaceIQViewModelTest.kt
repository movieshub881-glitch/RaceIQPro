package com.raceiq.pro.ui

import com.raceiq.pro.data.EngineStorage
import com.raceiq.pro.data.PersistedEngineData
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.PredictionInputMode
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.ocr.ParsedScreenshotResult
import com.raceiq.pro.ocr.ParsedVehicleCard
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

        vm.setInputMode(PredictionInputMode.CUSTOM_SEGMENTS)
        vm.applyTrackPreset(mapOf(TrackType.EXPRESSWAY to 70))
        vm.setTrackPercent(TrackType.DIRT, 50) // clamped to 30

        val state = vm.uiState.value
        assertEquals(30, state.trackPercents[TrackType.DIRT])
        assertEquals(100, state.knownTotalPct)
        assertEquals(0, state.unknownPct)
    }

    @Test
    fun runPredictionAndRecordOutcomeInChamet3SlotModeUpdatesPersistedState() = runTest(testDispatcher) {
        val storage = FakeStorage()
        val vm = RaceIQViewModel(
            storage = storage,
            engine = RaceIQEngine(Random(42)),
            computeDispatcher = testDispatcher
        )
        advanceUntilIdle()

        vm.selectChametKnownTrack(TrackType.EXPRESSWAY)
        vm.runPrediction()
        advanceUntilIdle()

        val predicted = vm.uiState.value.prediction
        assertNotNull(predicted)
        assertNull(vm.uiState.value.inputError)

        vm.selectChametHiddenTrack1(TrackType.HIGHWAY)
        vm.selectChametHiddenTrack2(TrackType.POTHOLES)
        vm.selectActualWinner(Vehicle.MONSTER_TRUCK)
        vm.recordOutcome()
        advanceUntilIdle()

        val afterTrain = vm.uiState.value
        assertTrue(afterTrain.outcomeSavedForCurrentPrediction)
        assertEquals(1, afterTrain.engineSnapshot.roundsTrained)
        assertEquals(1, afterTrain.history.size)
        assertEquals(TrackType.HIGHWAY, afterTrain.history.first().hiddenTrack)
        assertEquals(TrackType.POTHOLES, afterTrain.history.first().hiddenTrack2)
        assertEquals(1, storage.saveCount)

        vm.setSpeedMode(SpeedAggregationMode.ARITHMETIC_WEIGHTED)
        advanceUntilIdle()
        assertEquals(SpeedAggregationMode.ARITHMETIC_WEIGHTED, vm.uiState.value.engineSnapshot.speedMode)

        vm.resetLearning()
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.engineSnapshot.roundsTrained)
        assertTrue(vm.uiState.value.history.isEmpty())
    }

    @Test
    fun applyParsedScreenshotPopulatesStateAndTriggersAutoPrediction() = runTest(testDispatcher) {
        val vm = RaceIQViewModel(
            storage = FakeStorage(),
            engine = RaceIQEngine(Random(99)),
            computeDispatcher = testDispatcher
        )
        advanceUntilIdle()

        val parsed = ParsedScreenshotResult(
            knownTrack = TrackType.DESERT,
            knownSlot = TrackSlot.MIDDLE,
            cards = listOf(
                ParsedVehicleCard(0, Vehicle.ATV, 5.6, 3.5, 12.99),
                ParsedVehicleCard(1, Vehicle.MOTORCYCLE, 36.1, 3.7, 2.03),
                ParsedVehicleCard(2, Vehicle.STOCK_CAR, 1.2, 2.5, 58.20)
            ),
            warnings = emptyList()
        )

        vm.applyParsedScreenshot(parsed)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(PredictionInputMode.CHAMET_3_SLOT, state.inputMode)
        assertEquals(TrackType.DESERT, state.chametKnownTrack)
        assertEquals(TrackSlot.MIDDLE, state.chametKnownSlot)
        assertEquals(Vehicle.ATV, state.slots[0].vehicle)
        assertEquals("5.6", state.slots[0].oddsText)
        assertEquals("12.99", state.slots[0].poolText)
        assertNotNull(state.prediction)
        assertEquals(Vehicle.STOCK_CAR, state.prediction?.primaryPick)
    }

    @Test
    fun liveOverlayStateFlowSyncsSlotsPredictionAndOutcomeToUi() = runTest(testDispatcher) {
        val liveFlow = MutableStateFlow(com.raceiq.pro.service.LiveOverlayState())
        val vm = RaceIQViewModel(
            storage = FakeStorage(),
            engine = RaceIQEngine(Random(21)),
            liveOverlayFlow = liveFlow,
            computeDispatcher = testDispatcher
        )
        advanceUntilIdle()

        val mockResult = RaceIQEngine(Random(21)).predictChamet3Slot(
            entries = listOf(
                com.raceiq.pro.engine.RaceEntry(Vehicle.MONSTER_TRUCK, 1.5, 42.0),
                com.raceiq.pro.engine.RaceEntry(Vehicle.ATV, 4.2, 14.0),
                com.raceiq.pro.engine.RaceEntry(Vehicle.CAR, 8.9, 5.0)
            ),
            knownTrack = TrackType.POTHOLES
        )

        liveFlow.value = com.raceiq.pro.service.LiveOverlayState(
            isOverlayRunning = true,
            hasProjection = true,
            statusMessage = "অটো সেভ (সঠিক পিক!): Monster Truck জিতেছে",
            knownTrack = TrackType.POTHOLES,
            knownSlot = TrackSlot.RIGHT,
            cards = listOf(
                ParsedVehicleCard(0, Vehicle.MONSTER_TRUCK, 1.5, 2.6, 42.0),
                ParsedVehicleCard(1, Vehicle.ATV, 4.2, 3.5, 14.0),
                ParsedVehicleCard(2, Vehicle.CAR, 8.9, 2.7, 5.0)
            ),
            detectedWinner = Vehicle.MONSTER_TRUCK,
            prediction = mockResult,
            roundsTrained = 1,
            correctPredictions = 1,
            accuracyPct = 100,
            isOutcomeLogged = true,
            lastLoggedMessage = "অটো সেভ: Monster Truck জিতেছে",
            syncSequence = 1L
        )
        advanceUntilIdle()

        val synced = vm.uiState.value
        assertTrue(synced.liveOverlay.isOverlayRunning)
        assertEquals(TrackType.POTHOLES, synced.chametKnownTrack)
        assertEquals(TrackSlot.RIGHT, synced.chametKnownSlot)
        assertEquals(Vehicle.MONSTER_TRUCK, synced.slots[0].vehicle)
        assertEquals("1.5", synced.slots[0].oddsText)
        assertEquals("42.00", synced.slots[0].poolText)
        assertEquals(mockResult, synced.prediction)
        assertTrue(synced.outcomeSavedForCurrentPrediction)
        assertEquals("অটো সেভ: Monster Truck জিতেছে", synced.outcomeRecordedMessage)
    }
}
