package com.raceiq.pro.llm

import com.raceiq.pro.engine.LlmJudgeAudit
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import java.util.Locale

data class AiModelSpec(
    val id: String,
    val name: String,
    val badge: String,
    val fileName: String,
    val sizeLabel: String,
    val sizeBytes: Long,
    val minRamGb: Int,
    val downloadUrl: String,
    val modelPageUrl: String,
    val directInAppDownload: Boolean,
    val roleDescription: String,
    val supportsThinking: Boolean = false
)

/**
 * অফিসিয়াল অন-ডিভাইস LiteRT-LM (.litertlm) ও ডাউনলোডযোগ্য এআই মডেল ক্যাটালগ + সর্বোচ্চ বিচারক প্রম্পট বিল্ডার
 */
object AiModelCatalog {

    val builtInSpecs: List<AiModelSpec> = listOf(
        AiModelSpec(
            id = "qwen3_0_6b_int4",
            name = "Qwen3 0.6B Reasoning (INT4)",
            badge = "সুপারিশকৃত • ~328 MB",
            fileName = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
            sizeLabel = "328 MB",
            sizeBytes = 343_490_560L,
            minRamGb = 4,
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm?download=true",
            modelPageUrl = "https://huggingface.co/litert-community/Qwen3-0.6B",
            directInAppDownload = true,
            roleDescription = "দ্রুত রিজনিং ও থিংকিং-সাপোর্টেড হালকা অন-ডিভাইস বিচারক (সকল ফোনে চলে)।",
            supportsThinking = true
        ),
        AiModelSpec(
            id = "qwen3_0_6b_int8",
            name = "Qwen3 0.6B Reasoning (INT8)",
            badge = "হাই প্রিসিশন • ~585 MB",
            fileName = "Qwen3-0.6B.litertlm",
            sizeLabel = "585 MB",
            sizeBytes = 613_722_264L,
            minRamGb = 6,
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm?download=true",
            modelPageUrl = "https://huggingface.co/litert-community/Qwen3-0.6B",
            directInAppDownload = true,
            roleDescription = "INT8 নির্ভুলতায় স্টেপ-বাই-স্টেপ যুক্তি ও আপসেট ক্রস-চেকার।",
            supportsThinking = true
        ),
        AiModelSpec(
            id = "qwen25_1_5b_q8",
            name = "Qwen2.5 1.5B Instruct (Q8)",
            badge = "ম্যাথ ও লজিক • ~1.49 GB",
            fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            sizeLabel = "1.49 GB",
            sizeBytes = 1_597_922_856L,
            minRamGb = 6,
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm?download=true",
            modelPageUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct",
            directInAppDownload = true,
            roleDescription = "গাণিতিক EV, স্পিড ম্যাট্রিক্স ও মাল্টি-প্যাটার্ন গভীর বিশ্লেষক।",
            supportsThinking = false
        ),
        AiModelSpec(
            id = "deepseek_r1_1_5b_q8",
            name = "DeepSeek-R1 Distill Qwen 1.5B",
            badge = "ডিপ থিংকিং • ~1.71 GB",
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm",
            sizeLabel = "1.71 GB",
            sizeBytes = 1_833_451_520L,
            minRamGb = 8,
            downloadUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm?download=true",
            modelPageUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B",
            directInAppDownload = true,
            roleDescription = "গভীর চেইন-অব-থট (CoT) যুক্তিতে ক্রাউড ট্র্যাপ বনাম ম্যাথ যাচাইকারী।",
            supportsThinking = true
        ),
        AiModelSpec(
            id = "gemma4_e2b_it",
            name = "Gemma 4 E2B IT (Flagship)",
            badge = "ফ্ল্যাগশিপ • ~2.31 GB",
            fileName = "gemma-4-E2B-it.litertlm",
            sizeLabel = "2.31 GB",
            sizeBytes = 2_481_831_936L,
            minRamGb = 8,
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm?download=true",
            modelPageUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
            directInAppDownload = true,
            roleDescription = "গুগলের শক্তিশালী অন-ডিভাইস Gemma 4 সর্বোচ্চ বিচারক মডেল।",
            supportsThinking = true
        ),
        AiModelSpec(
            id = "gemma3_1b_it_int4",
            name = "Gemma 3 1B IT (INT4 Link)",
            badge = "লাইসেন্স লিংক • ~557 MB",
            fileName = "gemma3-1b-it-int4.litertlm",
            sizeLabel = "557 MB",
            sizeBytes = 584_000_000L,
            minRamGb = 6,
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.litertlm?download=true",
            modelPageUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
            directInAppDownload = false,
            roleDescription = "ব্রাউজারে HuggingFace লাইসেন্স গ্রহণ করে সরাসরি ডাউনলোড ও অ্যাপে ইমপোর্টযোগ্য।",
            supportsThinking = false
        )
    )

    const val SUPREME_JUDGE_SYSTEM_PROMPT =
        "You are the Supreme Judge (সর্বোচ্চ বিচারক) of Chamet Race analytics. " +
            "Observe ALL game data: physics speeds, unknown track percentages, live 0-10s vs 10-20s vs closing betting diamond velocity (M/s) and acceleration, previous round comparison, human crowd psychology traps, empirical historical rules, and specialist court votes. " +
            "Cross-examine crowd anchoring bait traps vs smart-money flow & math value. Explain exact causes. Respond strictly with ONE compact JSON object."

    fun buildCaseDossierPrompt(
        result: PredictionResult,
        knownTrack: TrackType?,
        knownSlot: TrackSlot?,
        history: List<RoundHistoryEntry>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("CASE DOSSIER:")
        sb.appendLine("- Known Track: ${knownTrack?.label ?: "Mixed"} (Slot: ${knownSlot?.label ?: "Custom"}), Unknown Road: ${fmt1(result.unknownTrackPct)}%")
        sb.appendLine("- Contenders:")
        result.rankedCars.forEachIndexed { idx, car ->
            val evStr = car.expectedValue?.let { fmt2(it) + "x" } ?: "n/a"
            val oddsStr = car.odds?.let { fmt1(it) + "x" } ?: "n/a"
            val poolStr = car.poolMillions?.let { fmt2(it) + "M" } ?: "n/a"
            sb.appendLine(
                "  ${idx + 1}. ${car.vehicle.label} | AvgSpd=${fmt0(car.expectedSpeed)} | MathWin=${fmt1(car.mathWinProbabilityPct)}% | Blended=${fmt1(car.winProbabilityPct)}% | Odds=$oddsStr | Pool=$poolStr | EV=$evStr"
            )
        }
        result.bettingTimeline?.let { flow ->
            val remStr = flow.countdownSecondsRemaining?.let { ", CountdownRem=${it}s" }.orEmpty()
            val bettorStr = flow.reportedBettors?.let { ", Bettors=$it" }.orEmpty()
            sb.appendLine(
                "- Betting Flow Timeline (${fmt1(flow.elapsedSeconds)}s elapsed$remStr$bettorStr): " +
                    "0-10s=${fmt2(flow.first10sTotalM)}M (${fmt0(flow.first10sShareOfFinalPct)}%, ${fmt2(flow.first10sSpeedMPerSec)} M/s) | " +
                    "10-20s=+${fmt2(flow.second10sTotalM)}M (${fmt0(flow.second10sShareOfFinalPct)}%, ${fmt2(flow.second10sSpeedMPerSec)} M/s) | " +
                    "20s+End=+${fmt2(flow.lateEndTotalM)}M | EndTotal=${fmt2(flow.endTotalPoolM)}M | " +
                    "OverallSpd=${fmt2(flow.overallSpeedMPerSec)} M/s, Peak=${fmt2(flow.peakBurstSpeedMPerSec)} M/s | Trend=${flow.velocityTrendLabel}"
            )
            if (flow.perVehicleFlows.isNotEmpty()) {
                sb.appendLine(
                    "- Per-Car Money Curve: " + flow.perVehicleFlows.joinToString("; ") { vf ->
                        "${vf.vehicle.label}: 0-10s=${fmt2(vf.first10sDiamondsM)}M, 10-20s=+${fmt2(vf.second10sDiamondsM)}M, End=${fmt2(vf.finalTotalDiamondsM)}M (${fmt0(vf.finalSharePct)}%, Accel=${fmt2(vf.accelerationRatio)}x, ${vf.flowPatternLabel})"
                    }
                )
            }
            flow.previousComparison?.let { prev ->
                sb.appendLine("- Previous Bet Comparison: ${prev.comparisonSummary}")
            }
        }
        result.psychologyReport?.let { psych ->
            sb.appendLine("- Crowd Psychology: Regime=${psych.regimeLabel}, Irrationality=${psych.crowdIrrationalityScore}/100, Fav=${psych.crowdFavorite?.label ?: "None"}, LateSmart=${psych.lateSmartMoneyVehicle?.label ?: "None"}")
            if (psych.signals.isNotEmpty()) {
                sb.appendLine("- Active Biases: " + psych.signals.joinToString("; ") { "${it.type.name} (${it.targetVehicle?.label ?: "-"})" })
            }
        }
        val activeRules = result.activeTechniques.filter { it.appliesToCurrentRace }.take(3)
        if (activeRules.isNotEmpty()) {
            sb.appendLine("- Pattern Rules: " + activeRules.joinToString("; ") { "${it.id}[${it.status.name}:${it.evidenceHits}/${it.evidenceTrials}->${it.favoredVehicle?.label ?: "-"}]" })
        }
        result.supremeJudge?.let { judge ->
            sb.appendLine("- ${judge.specialistVotes.size}-Model Court Preliminary: Pick=${judge.finalPick?.label ?: "SKIP"}, Align=${judge.alignment.name}, Consensus=${fmt0(judge.consensusScorePct)}%")
            sb.appendLine("- Votes: ${judge.crossExaminationSummary}")
        }
        val recentSlice = history.take(5)
        if (recentSlice.isNotEmpty()) {
            sb.appendLine("- Last ${recentSlice.size} Outcomes: " + recentSlice.joinToString(", ") {
                val pTag = it.totalPoolMillions?.let { p -> "(${fmt1(p)}M)" }.orEmpty()
                "${it.primaryVisibleTrack.label}->${it.actualWinner.label}$pTag${if (it.hadBaitTrap) "(trap)" else ""}"
            })
        }
        sb.appendLine()
        sb.appendLine("Respond ONLY with strict JSON in this exact schema (use English vehicle label or SKIP):")
        sb.append("{\"pick\":\"Supercar|Sports Car|Car|SUV|ORV|Stock Car|Monster Truck|Motorcycle|ATV|SKIP\",\"confidence\":78,\"observation\":\"...\",\"verification\":\"...\",\"reasoning\":\"...\"}")
        return sb.toString()
    }

    fun parseJudgeResponse(
        rawResponse: String,
        modelId: String,
        modelDisplayName: String,
        entries: List<RaceEntry>,
        latencyMs: Long,
        usedGpu: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): LlmJudgeAudit {
        val cleaned = rawResponse
            .replace(Regex("(?s)<think>.*?</think>"), " ")
            .replace("```json", "")
            .replace("```", "")
            .trim()

        val jsonBlob = extractFirstJsonObject(cleaned)
        if (jsonBlob != null) {
            val fields = parseFlatJsonObject(jsonBlob)
            if (fields.containsKey("pick")) {
                val rawPick = fields["pick"].orEmpty().trim()
                val shouldSkip = rawPick.equals("SKIP", ignoreCase = true) ||
                    rawPick.contains("skip", ignoreCase = true)
                val pickedVehicle = if (shouldSkip) null else matchVehicleInEntries(rawPick, entries)
                val conf = fields["confidence"]?.toDoubleOrNull()?.takeIf { it.isFinite() }?.coerceIn(5.0, 99.0)
                val obs = fields["observation"].orEmpty().trim()
                    .ifBlank { "ট্র্যাক ও ক্রাউড ডেটা পর্যবেক্ষণ সম্পন্ন হয়েছে।" }
                val ver = fields["verification"].orEmpty().trim()
                    .ifBlank { "৪টি স্পেশালিস্ট মডেল ও ফিজিক্স ম্যাথ যাচাই করা হয়েছে।" }
                val rsn = fields["reasoning"].orEmpty().trim()
                    .ifBlank { cleaned.take(240).ifBlank { "AI বিচারক বিশ্লেষণ সম্পন্ন হয়েছে।" } }
                return LlmJudgeAudit(
                    modelId = modelId,
                    modelDisplayName = modelDisplayName,
                    recommendedVehicle = pickedVehicle,
                    shouldSkip = shouldSkip || (pickedVehicle == null && rawPick.isNotBlank()),
                    confidencePct = conf,
                    observation = obs,
                    verification = ver,
                    reasoning = rsn,
                    generatedAtMillis = nowMillis,
                    latencyMs = latencyMs,
                    usedGpu = usedGpu
                )
            }
        }

        // JSON না পেলেও রেসপন্স টেক্সট থেকে গাড়ি বা SKIP নিরাপদভাবে উদ্ধার করা
        val skipDetected = cleaned.contains("SKIP", ignoreCase = true)
        val matchedVehicle = if (skipDetected) null else matchVehicleInEntries(cleaned, entries)
        return LlmJudgeAudit(
            modelId = modelId,
            modelDisplayName = modelDisplayName,
            recommendedVehicle = matchedVehicle,
            shouldSkip = skipDetected,
            confidencePct = null,
            observation = "মডেলের সরাসরি টেক্সট বিশ্লেষণ পাওয়া গেছে।",
            verification = if (matchedVehicle != null) "${matchedVehicle.label} শনাক্ত হয়েছে।" else "চূড়ান্ত সতর্কতা/স্কিপ পর্যালোচনা।",
            reasoning = cleaned.take(280).ifBlank { "AI মডেল খালি উত্তর দিয়েছে।" },
            generatedAtMillis = nowMillis,
            latencyMs = latencyMs,
            usedGpu = usedGpu
        )
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until text.length) {
            val ch = text[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun parseFlatJsonObject(json: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var i = json.indexOf('{')
        if (i < 0) return result
        i++
        val n = json.length

        fun skipWs() {
            while (i < n && (json[i].isWhitespace() || json[i] == ',')) i++
        }

        fun readString(): String {
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = json[i++]
                when {
                    c == '\\' && i < n -> {
                        val esc = json[i++]
                        when (esc) {
                            '"', '\\', '/' -> sb.append(esc)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> if (i + 4 <= n) {
                                json.substring(i, i + 4).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    c == '"' -> return sb.toString()
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        fun readRawValue(): String {
            val start = i
            var depth = 0
            var inStr = false
            var esc = false
            while (i < n) {
                val c = json[i]
                if (esc) {
                    esc = false
                } else if (c == '\\' && inStr) {
                    esc = true
                } else if (c == '"') {
                    inStr = !inStr
                } else if (!inStr) {
                    if (c == '{' || c == '[') depth++
                    else if (c == '}') {
                        if (depth == 0) break
                        depth--
                    } else if (c == ']') {
                        if (depth > 0) depth--
                    } else if (c == ',' && depth == 0) {
                        break
                    }
                }
                i++
            }
            return json.substring(start, i).trim()
        }

        while (i < n) {
            skipWs()
            if (i >= n || json[i] == '}') break
            if (json[i] != '"') {
                i++
                continue
            }
            val key = readString()
            while (i < n && json[i].isWhitespace()) i++
            if (i >= n || json[i] != ':') continue
            i++
            while (i < n && json[i].isWhitespace()) i++
            if (i >= n) break
            val value = if (json[i] == '"') readString() else readRawValue()
            result[key.lowercase(Locale.US)] = value
        }
        return result
    }

    private fun matchVehicleInEntries(text: String, entries: List<RaceEntry>): Vehicle? {
        val lower = text.lowercase(Locale.US)
        val exact = entries.map { it.vehicle }.firstOrNull { v ->
            lower.contains(v.label.lowercase(Locale.US)) || lower.contains(v.name.lowercase(Locale.US))
        }
        if (exact != null) return exact
        return Vehicle.entries.firstOrNull { v ->
            lower.contains(v.label.lowercase(Locale.US)) || lower.contains(v.name.lowercase(Locale.US))
        }?.takeIf { matched -> entries.any { it.vehicle == matched } }
    }

    private fun fmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
