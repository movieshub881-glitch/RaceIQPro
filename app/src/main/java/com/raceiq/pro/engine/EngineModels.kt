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
    val rankedCars: List<CarPrediction>
)

data class EngineSnapshot(
    val transitionCounts: Map<TrackType, Map<TrackType, Int>> = emptyMap(),
    val speedWeight: Double = 0.85,
    val oddsWeight: Double = 0.15,
    val speedMode: SpeedAggregationMode = SpeedAggregationMode.HARMONIC_DISTANCE,
    val roundsTrained: Int = 0,
    val correctPredictions: Int = 0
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
    val wasCorrect: Boolean
)
