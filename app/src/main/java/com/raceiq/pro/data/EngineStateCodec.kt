package com.raceiq.pro.data

import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.SpeedAggregationMode
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.engine.VerdictType

/**
 * Pure-Kotlin serializer/deserializer for persisting RaceIQEngine state (v1/v2) and round history.
 */
object EngineStateCodec {

    fun encodeSnapshot(snapshot: EngineSnapshot): String {
        val transitionsEncoded = encodeTrackNestedMap(snapshot.transitionCounts)
        val slotTracksEncoded = snapshot.slotTrackCounts.entries.joinToString(";") { (slot, map) ->
            val inner = map.entries.joinToString(",") { (track, count) -> "${track.name}:$count" }
            "${slot.name}=$inner"
        }
        val slotPctEncoded = snapshot.slotPctSums.entries.joinToString(",") { (slot, sum) ->
            val count = snapshot.slotPctCounts[slot] ?: 0
            "${slot.name}:$sum:$count"
        }
        val trackPctEncoded = snapshot.trackPctSums.entries.joinToString(",") { (track, sum) ->
            val count = snapshot.trackPctCounts[track] ?: 0
            "${track.name}:$sum:$count"
        }
        val nextRaceEncoded = encodeTrackNestedMap(snapshot.nextRaceTransitions)
        val lastDom = snapshot.lastObservedDominantTrack?.name ?: "NONE"

        return listOf(
            "v2",
            snapshot.speedWeight.toString(),
            snapshot.oddsWeight.toString(),
            snapshot.speedMode.name,
            snapshot.roundsTrained.toString(),
            snapshot.correctPredictions.toString(),
            transitionsEncoded,
            slotTracksEncoded,
            slotPctEncoded,
            trackPctEncoded,
            nextRaceEncoded,
            lastDom
        ).joinToString("|")
    }

    fun decodeSnapshot(raw: String?): EngineSnapshot {
        if (raw.isNullOrBlank()) return EngineSnapshot()
        return runCatching {
            val parts = raw.split("|")
            val version = parts.firstOrNull() ?: return EngineSnapshot()
            if (parts.size < 6 || (version != "v1" && version != "v2")) return EngineSnapshot()

            val speedWeight = parts[1].toDoubleOrNull() ?: RaceIQEngine.DEFAULT_SPEED_WEIGHT
            val oddsWeight = parts[2].toDoubleOrNull() ?: (1.0 - speedWeight)
            val speedMode = runCatching { SpeedAggregationMode.valueOf(parts[3]) }
                .getOrDefault(SpeedAggregationMode.HARMONIC_DISTANCE)
            val roundsTrained = parts[4].toIntOrNull() ?: 0
            val correctPredictions = parts[5].toIntOrNull() ?: 0

            val transitions = decodeTrackNestedMap(parts.getOrNull(6).orEmpty())

            if (version == "v1") {
                return EngineSnapshot(
                    transitionCounts = transitions,
                    speedWeight = speedWeight,
                    oddsWeight = oddsWeight,
                    speedMode = speedMode,
                    roundsTrained = roundsTrained,
                    correctPredictions = correctPredictions
                )
            }

            val slotTracks = mutableMapOf<TrackSlot, Map<TrackType, Int>>()
            val slotTracksRaw = parts.getOrNull(7).orEmpty()
            if (slotTracksRaw.isNotBlank()) {
                slotTracksRaw.split(";").forEach { entry ->
                    val kv = entry.split("=", limit = 2)
                    if (kv.size == 2) {
                        val slot = runCatching { TrackSlot.valueOf(kv[0]) }.getOrNull()
                        if (slot != null) {
                            val map = mutableMapOf<TrackType, Int>()
                            kv[1].split(",").forEach { pair ->
                                val item = pair.split(":", limit = 2)
                                if (item.size == 2) {
                                    val t = runCatching { TrackType.valueOf(item[0]) }.getOrNull()
                                    val c = item[1].toIntOrNull()
                                    if (t != null && t != TrackType.UNKNOWN && c != null && c > 0) {
                                        map[t] = c
                                    }
                                }
                            }
                            if (map.isNotEmpty()) slotTracks[slot] = map
                        }
                    }
                }
            }

            val slotPctSums = mutableMapOf<TrackSlot, Double>()
            val slotPctCounts = mutableMapOf<TrackSlot, Int>()
            val slotPctRaw = parts.getOrNull(8).orEmpty()
            if (slotPctRaw.isNotBlank()) {
                slotPctRaw.split(",").forEach { item ->
                    val p = item.split(":", limit = 3)
                    if (p.size == 3) {
                        val slot = runCatching { TrackSlot.valueOf(p[0]) }.getOrNull()
                        val sum = p[1].toDoubleOrNull()
                        val cnt = p[2].toIntOrNull()
                        if (slot != null && sum != null && sum >= 0.0 && cnt != null && cnt > 0) {
                            slotPctSums[slot] = sum
                            slotPctCounts[slot] = cnt
                        }
                    }
                }
            }

            val trackPctSums = mutableMapOf<TrackType, Double>()
            val trackPctCounts = mutableMapOf<TrackType, Int>()
            val trackPctRaw = parts.getOrNull(9).orEmpty()
            if (trackPctRaw.isNotBlank()) {
                trackPctRaw.split(",").forEach { item ->
                    val p = item.split(":", limit = 3)
                    if (p.size == 3) {
                        val track = runCatching { TrackType.valueOf(p[0]) }.getOrNull()
                        val sum = p[1].toDoubleOrNull()
                        val cnt = p[2].toIntOrNull()
                        if (track != null && track != TrackType.UNKNOWN && sum != null && sum >= 0.0 && cnt != null && cnt > 0) {
                            trackPctSums[track] = sum
                            trackPctCounts[track] = cnt
                        }
                    }
                }
            }

            val nextRaceTransitions = decodeTrackNestedMap(parts.getOrNull(10).orEmpty())
            val lastDomStr = parts.getOrNull(11).orEmpty()
            val lastDom = if (lastDomStr.isNotBlank() && lastDomStr != "NONE") {
                runCatching { TrackType.valueOf(lastDomStr) }.getOrNull()
            } else {
                null
            }

            EngineSnapshot(
                transitionCounts = transitions,
                speedWeight = speedWeight,
                oddsWeight = oddsWeight,
                speedMode = speedMode,
                roundsTrained = roundsTrained,
                correctPredictions = correctPredictions,
                slotTrackCounts = slotTracks,
                slotPctSums = slotPctSums,
                slotPctCounts = slotPctCounts,
                trackPctSums = trackPctSums,
                trackPctCounts = trackPctCounts,
                nextRaceTransitions = nextRaceTransitions,
                lastObservedDominantTrack = lastDom
            )
        }.getOrDefault(EngineSnapshot())
    }

    fun encodeHistory(entries: List<RoundHistoryEntry>): String {
        return entries.joinToString("\n") { item ->
            val segsEncoded = item.observedSegments.joinToString(",") { seg ->
                "${seg.slotIndex}:${seg.trackType.name}:${seg.percentage}"
            }
            val metaEncoded = listOf(
                item.crowdFavorite?.name ?: "NONE",
                item.crowdFavoriteSharePct?.toString() ?: "NONE",
                item.mathLeader?.name ?: "NONE",
                item.actualWinnerOdds?.toString() ?: "NONE",
                item.lateMoverVehicle?.name ?: "NONE",
                item.hadBaitTrap.toString()
            ).joinToString(",")
            val hasFlowMeta = item.totalPoolMillions != null ||
                item.first10sPoolMillions != null ||
                item.second10sPoolMillions != null ||
                item.lateEndPoolMillions != null ||
                item.bettingSpeedMPerSec != null
            val fields = mutableListOf(
                item.id.toString(),
                item.timestampMillis.toString(),
                item.primaryVisibleTrack.name,
                item.hiddenTrack?.name ?: "NONE",
                item.predictedWinner?.name ?: "NONE",
                item.actualWinner.name,
                item.verdict.name,
                item.confidenceMarginPct.toString(),
                item.wasCorrect.toString(),
                item.hiddenTrack2?.name ?: "NONE",
                segsEncoded,
                metaEncoded
            )
            if (hasFlowMeta) {
                fields += listOf(
                    item.totalPoolMillions?.toString() ?: "NONE",
                    item.first10sPoolMillions?.toString() ?: "NONE",
                    item.second10sPoolMillions?.toString() ?: "NONE",
                    item.lateEndPoolMillions?.toString() ?: "NONE",
                    item.bettingSpeedMPerSec?.toString() ?: "NONE"
                ).joinToString(",")
            }
            fields.joinToString("|")
        }
    }

    fun decodeHistory(raw: String?): List<RoundHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                runCatching {
                    val p = line.split("|")
                    if (p.size !in 9..13) return@mapNotNull null
                    val segments = if (p.size >= 11 && p[10].isNotBlank()) {
                        p[10].split(",").mapNotNull { segToken ->
                            val s = segToken.split(":", limit = 3)
                            if (s.size == 3) {
                                val idx = s[0].toIntOrNull()
                                val t = runCatching { TrackType.valueOf(s[1]) }.getOrNull()
                                val pct = s[2].toDoubleOrNull()
                                if (idx != null && t != null && pct != null && pct >= 0.0) {
                                    AnalyzedRoadSegment(slotIndex = idx, trackType = t, percentage = pct)
                                } else {
                                    null
                                }
                            } else {
                                null
                            }
                        }
                    } else {
                        emptyList()
                    }

                    val meta = if (p.size >= 12 && p[11].isNotBlank()) p[11].split(",", limit = 6) else emptyList()
                    val crowdFav = meta.getOrNull(0)?.takeIf { it != "NONE" && it.isNotBlank() }?.let {
                        runCatching { Vehicle.valueOf(it) }.getOrNull()
                    }
                    val crowdShare = meta.getOrNull(1)?.takeIf { it != "NONE" }?.toDoubleOrNull()
                    val mathLeader = meta.getOrNull(2)?.takeIf { it != "NONE" && it.isNotBlank() }?.let {
                        runCatching { Vehicle.valueOf(it) }.getOrNull()
                    }
                    val winnerOdds = meta.getOrNull(3)?.takeIf { it != "NONE" }?.toDoubleOrNull()
                    val lateMover = meta.getOrNull(4)?.takeIf { it != "NONE" && it.isNotBlank() }?.let {
                        runCatching { Vehicle.valueOf(it) }.getOrNull()
                    }
                    val hadTrap = meta.getOrNull(5)?.toBooleanStrictOrNull() ?: false

                    val flowMeta = if (p.size >= 13 && p[12].isNotBlank()) p[12].split(",", limit = 5) else emptyList()
                    val totalPool = flowMeta.getOrNull(0)?.takeIf { it != "NONE" }?.toDoubleOrNull()
                    val first10sPool = flowMeta.getOrNull(1)?.takeIf { it != "NONE" }?.toDoubleOrNull()
                    val second10sPool = flowMeta.getOrNull(2)?.takeIf { it != "NONE" }?.toDoubleOrNull()
                    val lateEndPool = flowMeta.getOrNull(3)?.takeIf { it != "NONE" }?.toDoubleOrNull()
                    val bettingSpeed = flowMeta.getOrNull(4)?.takeIf { it != "NONE" }?.toDoubleOrNull()

                    RoundHistoryEntry(
                        id = p[0].toLong(),
                        timestampMillis = p[1].toLong(),
                        primaryVisibleTrack = TrackType.valueOf(p[2]),
                        hiddenTrack = if (p[3] == "NONE") null else TrackType.valueOf(p[3]),
                        hiddenTrack2 = if (p.size >= 10 && p[9] != "NONE") TrackType.valueOf(p[9]) else null,
                        predictedWinner = if (p[4] == "NONE") null else Vehicle.valueOf(p[4]),
                        actualWinner = Vehicle.valueOf(p[5]),
                        verdict = VerdictType.valueOf(p[6]),
                        confidenceMarginPct = p[7].toDouble(),
                        wasCorrect = p[8].toBooleanStrict(),
                        observedSegments = segments,
                        crowdFavorite = crowdFav,
                        crowdFavoriteSharePct = crowdShare,
                        mathLeader = mathLeader,
                        actualWinnerOdds = winnerOdds,
                        lateMoverVehicle = lateMover,
                        hadBaitTrap = hadTrap,
                        totalPoolMillions = totalPool,
                        first10sPoolMillions = first10sPool,
                        second10sPoolMillions = second10sPool,
                        lateEndPoolMillions = lateEndPool,
                        bettingSpeedMPerSec = bettingSpeed
                    )
                }.getOrNull()
            }
            .toList()
    }

    private fun encodeTrackNestedMap(source: Map<TrackType, Map<TrackType, Int>>): String {
        return source.entries.joinToString(";") { (visible, map) ->
            val inner = map.entries.joinToString(",") { (hidden, count) -> "${hidden.name}:$count" }
            "${visible.name}=$inner"
        }
    }

    private fun decodeTrackNestedMap(raw: String): Map<TrackType, Map<TrackType, Int>> {
        val result = mutableMapOf<TrackType, Map<TrackType, Int>>()
        if (raw.isBlank()) return result
        raw.split(";").forEach { entry ->
            val kv = entry.split("=", limit = 2)
            if (kv.size == 2) {
                val visible = runCatching { TrackType.valueOf(kv[0]) }.getOrNull()
                if (visible != null && visible != TrackType.UNKNOWN) {
                    val innerMap = mutableMapOf<TrackType, Int>()
                    kv[1].split(",").forEach { pair ->
                        val item = pair.split(":", limit = 2)
                        if (item.size == 2) {
                            val hidden = runCatching { TrackType.valueOf(item[0]) }.getOrNull()
                            val count = item[1].toIntOrNull()
                            if (hidden != null && hidden != TrackType.UNKNOWN && count != null && count > 0) {
                                innerMap[hidden] = count
                            }
                        }
                    }
                    if (innerMap.isNotEmpty()) {
                        result[visible] = innerMap
                    }
                }
            }
        }
        return result
    }
}
