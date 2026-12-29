package com.raceiq.pro.data

import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType

/**
 * Pure-Kotlin serializer/deserializer for persisting RaceIQEngine state and round history.
 */
object EngineStateCodec {

    fun encodeSnapshot(snapshot: EngineSnapshot): String {
        val transitionsEncoded = snapshot.transitionCounts.entries.joinToString(";") { (visible, map) ->
            val inner = map.entries.joinToString(",") { (hidden, count) -> "${hidden.name}:$count" }
            "${visible.name}=$inner"
        }
        return listOf(
            "v1",
            snapshot.speedWeight.toString(),
            snapshot.oddsWeight.toString(),
            snapshot.speedMode.name,
            snapshot.roundsTrained.toString(),
            snapshot.correctPredictions.toString(),
            transitionsEncoded
        ).joinToString("|")
    }

    fun decodeSnapshot(raw: String?): EngineSnapshot {
        if (raw.isNullOrBlank()) return EngineSnapshot()
        return runCatching {
            val parts = raw.split("|", limit = 7)
            if (parts.size < 6 || parts[0] != "v1") return EngineSnapshot()

            val speedWeight = parts[1].toDoubleOrNull() ?: RaceIQEngine.DEFAULT_SPEED_WEIGHT
            val oddsWeight = parts[2].toDoubleOrNull() ?: (1.0 - speedWeight)
            val speedMode = runCatching { SpeedAggregationMode.valueOf(parts[3]) }
                .getOrDefault(SpeedAggregationMode.HARMONIC_DISTANCE)
            val roundsTrained = parts[4].toIntOrNull() ?: 0
            val correctPredictions = parts[5].toIntOrNull() ?: 0

            val transitions = mutableMapOf<TrackType, Map<TrackType, Int>>()
            val transitionsRaw = parts.getOrNull(6).orEmpty()
            if (transitionsRaw.isNotBlank()) {
                transitionsRaw.split(";").forEach { entry ->
                    val kv = entry.split("=", limit = 2)
                    if (kv.size == 2) {
                        val visible = runCatching { TrackType.valueOf(kv[0]) }.getOrNull()
                        if (visible != null && visible != TrackType.UNKNOWN) {
                            val hiddenMap = mutableMapOf<TrackType, Int>()
                            kv[1].split(",").forEach { pair ->
                                val item = pair.split(":", limit = 2)
                                if (item.size == 2) {
                                    val hidden = runCatching { TrackType.valueOf(item[0]) }.getOrNull()
                                    val count = item[1].toIntOrNull()
                                    if (hidden != null && hidden != TrackType.UNKNOWN && count != null && count > 0) {
                                        hiddenMap[hidden] = count
                                    }
                                }
                            }
                            if (hiddenMap.isNotEmpty()) {
                                transitions[visible] = hiddenMap
                            }
                        }
                    }
                }
            }

            EngineSnapshot(
                transitionCounts = transitions,
                speedWeight = speedWeight,
                oddsWeight = oddsWeight,
                speedMode = speedMode,
                roundsTrained = roundsTrained,
                correctPredictions = correctPredictions
            )
        }.getOrDefault(EngineSnapshot())
    }

    fun encodeHistory(entries: List<RoundHistoryEntry>): String {
        return entries.joinToString("\n") { item ->
            listOf(
                item.id.toString(),
                item.timestampMillis.toString(),
                item.primaryVisibleTrack.name,
                item.hiddenTrack?.name ?: "NONE",
                item.predictedWinner?.name ?: "NONE",
                item.actualWinner.name,
                item.verdict.name,
                item.confidenceMarginPct.toString(),
                item.wasCorrect.toString(),
                item.hiddenTrack2?.name ?: "NONE"
            ).joinToString("|")
        }
    }

    fun decodeHistory(raw: String?): List<RoundHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                runCatching {
                    val p = line.split("|")
                    if (p.size !in 9..10) return@mapNotNull null
                    RoundHistoryEntry(
                        id = p[0].toLong(),
                        timestampMillis = p[1].toLong(),
                        primaryVisibleTrack = TrackType.valueOf(p[2]),
                        hiddenTrack = if (p[3] == "NONE") null else TrackType.valueOf(p[3]),
                        hiddenTrack2 = if (p.size == 10 && p[9] != "NONE") TrackType.valueOf(p[9]) else null,
                        predictedWinner = if (p[4] == "NONE") null else Vehicle.valueOf(p[4]),
                        actualWinner = Vehicle.valueOf(p[5]),
                        verdict = VerdictType.valueOf(p[6]),
                        confidenceMarginPct = p[7].toDouble(),
                        wasCorrect = p[8].toBooleanStrict()
                    )
                }.getOrNull()
            }
            .toList()
    }
}
