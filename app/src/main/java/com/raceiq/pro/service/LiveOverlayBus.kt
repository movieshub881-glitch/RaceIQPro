package com.raceiq.pro.service

import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.BettingPoolSample
import com.raceiq.pro.engine.BettingTimelineReport
import com.raceiq.pro.engine.DiscoveredTechnique
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RoadAnalysisMode
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.UpcomingRoadPrediction
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.ocr.ParsedVehicleCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LiveOverlayState(
    val isOverlayRunning: Boolean = false,
    val hasProjection: Boolean = false,
    val isAutoCaptureEnabled: Boolean = true,
    val isScanning: Boolean = false,
    val statusMessage: String = "ভাসমান অটো-লগার প্রস্তুত",
    val knownTrack: TrackType? = null,
    val knownSlot: TrackSlot? = null,
    val cards: List<ParsedVehicleCard> = emptyList(),
    val detectedWinner: Vehicle? = null,
    val prediction: PredictionResult? = null,
    val roadAnalysisMode: RoadAnalysisMode = RoadAnalysisMode.NONE,
    val ongoingSegments: List<AnalyzedRoadSegment> = emptyList(),
    val upcomingRoadPrediction: UpcomingRoadPrediction? = null,
    val discoveredTechniques: List<DiscoveredTechnique> = emptyList(),
    val bettingTimeline: BettingTimelineReport? = null,
    val bettingSamples: List<BettingPoolSample> = emptyList(),
    val countdownSecondsRemaining: Int? = null,
    val roundsTrained: Int = 0,
    val correctPredictions: Int = 0,
    val accuracyPct: Int? = null,
    val isOutcomeLogged: Boolean = false,
    val lastLoggedMessage: String? = null,
    val rawOcrText: String = "",
    val syncSequence: Long = 0L,
    val lastUpdatedMillis: Long = 0L,
    val hudScale: Float = 1.0f,
    val activeAiJudgeLabel: String? = null
)

/**
 * OverlayCaptureService ও মূল RaceIQPro অ্যাপের মধ্যে রিয়েল-টাইম অটো-ফিল, চলমান রোড %,
 * আসন্ন রোড পূর্বাভাস এবং সাইকোলজি/প্যাটার্ন টেকনিক স্টেট শেয়ার করে।
 */
object LiveOverlayBus {
    private val _state = MutableStateFlow(LiveOverlayState())
    val state: StateFlow<LiveOverlayState> = _state.asStateFlow()

    fun update(transform: (LiveOverlayState) -> LiveOverlayState) {
        _state.update(transform)
    }

    fun publish(newState: LiveOverlayState) {
        _state.value = newState
    }

    fun reset() {
        _state.value = LiveOverlayState()
    }
}
