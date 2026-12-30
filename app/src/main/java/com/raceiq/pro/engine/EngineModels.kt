package com.raceiq.pro.engine

enum class SpeedAggregationMode(val label: String, val description: String) {
    HARMONIC_DISTANCE(
        label = "দূরত্ব-ভিত্তিক (Harmonic)",
        description = "Chamet Race-এর আসল ফিজিক্স: ধীর ট্র্যাকে বেশি সময় কাটার বাস্তব প্রভাব হিসাব করে"
    ),
    ARITHMETIC_WEIGHTED(
        label = "গড়-ভিত্তিক (Arithmetic)",
        description = "সেগমেন্ট % অনুযায়ী সরাসরি ওয়েটেড গড় স্পিড হিসাব করে"
    )
}

enum class TrackSlot(val label: String) {
    LEFT("বাম (১ম)"),
    MIDDLE("মাঝ (২য়)"),
    RIGHT("ডান (৩য়)")
}

enum class PredictionInputMode(val label: String) {
    CHAMET_3_SLOT("Chamet ৩-স্লট মোড"),
    CUSTOM_SEGMENTS("কাস্টম % মোড")
}

data class RaceEntry(
    val vehicle: Vehicle,
    val odds: Double? = null,
    val poolMillions: Double? = null
)

data class CarPrediction(
    val vehicle: Vehicle,
    val expectedSpeed: Double,
    val winProbabilityPct: Double,
    val mathWinProbabilityPct: Double,
    val impliedOddsPct: Double?,
    val valueEdgePct: Double?,
    val expectedValue: Double? = null,
    val odds: Double? = null,
    val poolMillions: Double? = null
)

enum class VerdictType { HIGH_CONFIDENCE, UPSET_ALERT, SKIP }

data class PredictionResult(
    val verdict: VerdictType,
    val primaryPick: Vehicle?,
    val mathLeader: Vehicle,
    val confidenceMarginPct: Double,
    val mathMarginPct: Double,
    val unknownTrackPct: Double,
    val usedSpeedWeight: Double,
    val usedOddsWeight: Double,
    val valueBetVehicle: Vehicle? = null,
    val valueBetEv: Double? = null,
    val reason: String,
    val rankedCars: List<CarPrediction>,
    val psychologyReport: PsychologyReport? = null,
    val activeTechniques: List<DiscoveredTechnique> = emptyList(),
    val bettingTimeline: BettingTimelineReport? = null,
    val supremeJudge: SupremeJudgeVerdict? = null
)

data class BettingPoolSample(
    val timestampMillis: Long,
    val countdownSec: Int? = null,
    val poolsMillions: Map<Vehicle, Double> = emptyMap(),
    val oddsByVehicle: Map<Vehicle, Double> = emptyMap(),
    val totalBettors: Int? = null
)

data class VehicleBettingFlowSummary(
    val vehicle: Vehicle,
    val first10sDiamondsM: Double,
    val second10sDiamondsM: Double,
    val lateEndDiamondsM: Double,
    val finalTotalDiamondsM: Double,
    val finalSharePct: Double,
    val first10sSpeedMPerSec: Double,
    val second10sSpeedMPerSec: Double,
    val overallSpeedMPerSec: Double,
    val accelerationRatio: Double,
    val flowPatternLabel: String
)

data class PreviousRoundComparison(
    val previousRoundCount: Int,
    val lastRoundTrack: TrackType?,
    val lastRoundWinner: Vehicle?,
    val lastRoundCrowdFav: Vehicle?,
    val lastRoundTotalPoolM: Double?,
    val lastRoundFirst10sM: Double?,
    val lastRoundSecond10sM: Double?,
    val lastRoundSpeedMPerSec: Double?,
    val lastRoundCrowdFavWon: Boolean?,
    val avgPreviousTotalPoolM: Double?,
    val avgPreviousSpeedMPerSec: Double?,
    val poolVsLastRoundPctDelta: Double?,
    val poolVsAvgPctDelta: Double?,
    val speedVsLastRoundPctDelta: Double?,
    val sameTrackCrowdFavWinRatePct: Double?,
    val comparisonSummary: String
)

data class BettingTimelineReport(
    val elapsedSeconds: Double,
    val countdownSecondsRemaining: Int? = null,
    val first10sTotalM: Double,
    val second10sTotalM: Double,
    val lateEndTotalM: Double,
    val endTotalPoolM: Double,
    val first10sShareOfFinalPct: Double,
    val second10sShareOfFinalPct: Double,
    val lateEndShareOfFinalPct: Double,
    val first10sSpeedMPerSec: Double,
    val second10sSpeedMPerSec: Double,
    val overallSpeedMPerSec: Double,
    val peakBurstSpeedMPerSec: Double,
    val reportedBettors: Int? = null,
    val velocityTrendLabel: String,
    val dominantFlowVehicle: Vehicle?,
    val smartMoneyFlowVehicle: Vehicle?,
    val earlyTrapVehicle: Vehicle?,
    val howTotalFormedSummary: String,
    val perVehicleFlows: List<VehicleBettingFlowSummary> = emptyList(),
    val previousComparison: PreviousRoundComparison? = null,
    val sampleCount: Int = 1,
    val hasMultiSecondSamples: Boolean = false
)

enum class RoadAnalysisMode(val label: String) {
    NONE("অপেক্ষায়"),
    PRE_RACE_PREVIEW("প্রি-রেস প্রিভিউ"),
    ONGOING_RACE("লাইভ চলমান রেস")
}

data class AnalyzedRoadSegment(
    val slotIndex: Int,
    val trackType: TrackType,
    val percentage: Double,
    val startFraction: Double = 0.0,
    val endFraction: Double = 1.0
)

data class RoadTypeCandidate(
    val trackType: TrackType,
    val probabilityPct: Double,
    val expectedPctIfSelected: Double
)

data class SlotRoadPrediction(
    val slot: TrackSlot,
    val isKnown: Boolean,
    val primaryTrack: TrackType,
    val expectedPct: Double,
    val pctRangeMin: Double,
    val pctRangeMax: Double,
    val candidates: List<RoadTypeCandidate>
)

data class UpcomingRoadPrediction(
    val basedOnRounds: Int,
    val knownTrack: TrackType?,
    val knownSlot: TrackSlot?,
    val slotPredictions: List<SlotRoadPrediction>,
    val dominantPredictedMix: Map<TrackType, Double>,
    val summary: String,
    val confidencePct: Double
)

data class PoolDynamicsEntry(
    val vehicle: Vehicle,
    val initialOdds: Double? = null,
    val currentOdds: Double? = null,
    val initialPoolMillions: Double? = null,
    val currentPoolMillions: Double? = null,
    val oddsCompressionRatio: Double? = null,
    val inflowSharePct: Double? = null
)

enum class PsychologySignalType(val label: String) {
    ANCHORING_BAIT_TRAP("অ্যাঙ্করিং ট্র্যাপ"),
    EXTREME_HERD_BUBBLE("অতি-ভিড় হার্ডিং"),
    NEGLECTED_ALL_TERRAIN_SLEEPER("অবহেলিত স্লিপার"),
    LATE_SMART_MONEY_INFLOW("স্মার্ট-মানি প্রবাহ"),
    LATE_RETAIL_FOMO_SPIKE("শেষ মুহূর্তের FOMO"),
    CHALK_STREAK_OVERCONFIDENCE("চক-স্ট্রিক অতিআত্মবিশ্বাস"),
    UPSET_VARIANCE_REGIME("আপসেট অস্থিরতা")
}

data class PsychologySignal(
    val type: PsychologySignalType,
    val title: String,
    val reasoning: String,
    val targetVehicle: Vehicle? = null,
    val biasSeverityPct: Double = 0.0,
    val probabilityNudgePct: Double = 0.0
)

data class PsychologyReport(
    val regimeLabel: String,
    val crowdIrrationalityScore: Int,
    val crowdFavorite: Vehicle? = null,
    val crowdFavoriteSharePct: Double? = null,
    val contrarianTarget: Vehicle? = null,
    val lateSmartMoneyVehicle: Vehicle? = null,
    val signals: List<PsychologySignal> = emptyList(),
    val tacticalSummary: String
)

enum class TechniqueStatus(val label: String) {
    ACTIVE("সক্রিয়"),
    TESTING("পরীক্ষাধীন"),
    OBSERVING("পর্যবেক্ষণ")
}

data class DiscoveredTechnique(
    val id: String,
    val title: String,
    val categoryLabel: String,
    val logicalRule: String,
    val hypothesisReason: String,
    val evidenceHits: Int,
    val evidenceTrials: Int,
    val winRatePct: Double,
    val baselineRatePct: Double,
    val empiricalLiftPct: Double,
    val status: TechniqueStatus,
    val probabilityNudgePct: Double,
    val appliesToCurrentRace: Boolean = false,
    val favoredVehicle: Vehicle? = null,
    val penalizedVehicle: Vehicle? = null
)

enum class JudgeAlignment(val label: String) {
    UNANIMOUS("সর্বসম্মত সিদ্ধান্ত"),
    CONFLICT_RESOLVED("দ্বন্দ্ব মীমাংসা ও রায়"),
    TRAP_VETO("ট্র্যাপ ভেটো ও রিভার্সাল"),
    HIGH_VARIANCE_SKIP("অনিশ্চিত মার্কেট — স্কিপ রায়")
}

data class SpecialistVote(
    val modelName: String,
    val favoredVehicle: Vehicle?,
    val confidencePct: Double,
    val reliabilityWeightPct: Double,
    val rationale: String
)

data class LlmJudgeAudit(
    val modelId: String,
    val modelDisplayName: String,
    val recommendedVehicle: Vehicle?,
    val shouldSkip: Boolean = false,
    val confidencePct: Double? = null,
    val observation: String,
    val verification: String,
    val reasoning: String,
    val generatedAtMillis: Long = 0L,
    val latencyMs: Long = 0L,
    val usedGpu: Boolean = false
)

data class SupremeJudgeVerdict(
    val finalPick: Vehicle?,
    val backupPick: Vehicle?,
    val finalVerdict: VerdictType,
    val alignment: JudgeAlignment,
    val finalConfidencePct: Double,
    val stakeAdvice: String,
    val observationSummary: String,
    val crossExaminationSummary: String,
    val deepReasoningSummary: String,
    val specialistVotes: List<SpecialistVote> = emptyList(),
    val consensusScorePct: Double = 0.0,
    val llmAudit: LlmJudgeAudit? = null
)

data class EngineSnapshot(
    val transitionCounts: Map<TrackType, Map<TrackType, Int>> = emptyMap(),
    val speedWeight: Double = 0.85,
    val oddsWeight: Double = 0.15,
    val speedMode: SpeedAggregationMode = SpeedAggregationMode.HARMONIC_DISTANCE,
    val roundsTrained: Int = 0,
    val correctPredictions: Int = 0,
    val slotTrackCounts: Map<TrackSlot, Map<TrackType, Int>> = emptyMap(),
    val slotPctSums: Map<TrackSlot, Double> = emptyMap(),
    val slotPctCounts: Map<TrackSlot, Int> = emptyMap(),
    val trackPctSums: Map<TrackType, Double> = emptyMap(),
    val trackPctCounts: Map<TrackType, Int> = emptyMap(),
    val nextRaceTransitions: Map<TrackType, Map<TrackType, Int>> = emptyMap(),
    val lastObservedDominantTrack: TrackType? = null
)

data class RoundHistoryEntry(
    val id: Long,
    val timestampMillis: Long,
    val primaryVisibleTrack: TrackType,
    val hiddenTrack: TrackType?,
    val hiddenTrack2: TrackType? = null,
    val predictedWinner: Vehicle?,
    val actualWinner: Vehicle,
    val verdict: VerdictType,
    val confidenceMarginPct: Double,
    val wasCorrect: Boolean,
    val observedSegments: List<AnalyzedRoadSegment> = emptyList(),
    val crowdFavorite: Vehicle? = null,
    val crowdFavoriteSharePct: Double? = null,
    val mathLeader: Vehicle? = null,
    val actualWinnerOdds: Double? = null,
    val lateMoverVehicle: Vehicle? = null,
    val hadBaitTrap: Boolean = false,
    val totalPoolMillions: Double? = null,
    val first10sPoolMillions: Double? = null,
    val second10sPoolMillions: Double? = null,
    val lateEndPoolMillions: Double? = null,
    val bettingSpeedMPerSec: Double? = null
)
