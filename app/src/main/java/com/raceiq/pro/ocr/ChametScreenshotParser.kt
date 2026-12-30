package com.raceiq.pro.ocr

import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import java.util.Locale
import kotlin.math.abs

data class OcrTextLine(
    val text: String,
    val centerX: Float,
    val centerY: Float,
    val left: Float = centerX,
    val top: Float = centerY,
    val right: Float = centerX,
    val bottom: Float = centerY
)

data class ParsedVehicleCard(
    val slotIndex: Int,
    val vehicle: Vehicle?,
    val liveOdds: Double?,
    val baseOdds: Double?,
    val poolMillions: Double?
)

data class ParsedScreenshotResult(
    val knownTrack: TrackType?,
    val knownSlot: TrackSlot?,
    val cards: List<ParsedVehicleCard>,
    val detectedWinner: Vehicle? = null,
    val hasOutcomeBanner: Boolean = false,
    val outcomeAnchorTopY: Int? = null,
    val countdownSecondsRemaining: Int? = null,
    val reportedBettors: Int? = null,
    val reportedTotalPoolMillions: Double? = null,
    val rawText: String = "",
    val warnings: List<String> = emptyList(),
    val roadAnalysis: LiveTrackAnalysisResult = LiveTrackAnalysisResult()
) {
    val isComplete: Boolean
        get() = knownTrack != null && cards.size == 3 && cards.all { it.vehicle != null } &&
            cards.mapNotNull { it.vehicle }.distinct().size == 3

    fun summaryText(): String {
        val ongoingPart = if (roadAnalysis.segments.isNotEmpty()) {
            roadAnalysis.segments.joinToString(" + ") { seg ->
                "${seg.trackType.label} ${seg.percentage.toInt()}%"
            }
        } else {
            null
        }
        val trackPart = ongoingPart ?: knownTrack?.let { t ->
            val slotTxt = knownSlot?.let { " (${it.label})" }.orEmpty()
            "${t.label}$slotTxt"
        } ?: "ট্র্যাক পাওয়া যায়নি"
        val carParts = cards.joinToString(", ") { card ->
            val name = card.vehicle?.label ?: "?"
            val oddsTxt = card.liveOdds?.let { " ${String.format(Locale.US, "%.1f", it)}x" }.orEmpty()
            "$name$oddsTxt"
        }
        val timerPart = countdownSecondsRemaining?.let { " • ⏱${it}s" }.orEmpty()
        val winPart = detectedWinner?.let { " | 🏆 ${it.label}" }.orEmpty()
        return "$trackPart • $carParts$timerPart$winPart"
    }
}

/**
 * Chamet Race স্ক্রিনশট এবং লাইভ ক্যাপচার ফ্রেম থেকে OCR লাইনগুলোর অবস্থান ও টেক্সট বিশ্লেষণ করে:
 * 1) দৃশ্যমান ট্র্যাক ও স্লট (Left/Middle/Right)
 * 2) ৩টি গাড়ির নাম, লাইভ অডস (5.6/3.5), এবং ডায়মন্ড পুল (12,987,007)
 * 3) বেটিং কাউন্টডাউন (e.g. "1648 / 74,067,818 | 18s") ও প্লেয়ার সংখ্যা
 * 4) রেস শেষের ফলাফল ("ATV won, Next 9 s", "YOU WIN", "YOU LOSE")
 */
object ChametScreenshotParser {

    private val oddsRegex = Regex("""(\d+(?:\.\d+)?|-)\s*/\s*(\d+(?:\.\d+)?)""")
    private val poolRegex = Regex("""\b(\d{1,3}(?:,\d{3})+|\d{5,})\b""")
    private val headerTelemetryRegex = Regex(
        """\b(\d{1,5})\s*/\s*(\d{1,3}(?:,\d{3})+|\d{4,})\s*[|lI:]?\s*(\d{1,2})\s*s\b""",
        RegexOption.IGNORE_CASE
    )
    private val countdownRegex = Regex(
        """(?<!next\s)\b(?:00\s*:\s*(\d{2})|(\d{1,2})\s*s)\b""",
        RegexOption.IGNORE_CASE
    )
    private val winnerLineRegex = Regex(
        """\b(?:won|wins?|winner|champion|victory|1st)\b""",
        RegexOption.IGNORE_CASE
    )
    private val outcomeBannerRegex = Regex(
        """\b(?:you\s*win|you\s*lose|congratulations|congrats|defeat|try\s*again|reward|next\s*\d+\s*s)\b""",
        RegexOption.IGNORE_CASE
    )
    private val joinedWonRegex = Regex(
        """\b(monster|sports?\s*car|super\s*car|stock\s*car|motor\s*cycle|atv|orv|suv|car)(won|wins?)\b""",
        RegexOption.IGNORE_CASE
    )

    private val vehicleMatchers: List<Pair<Regex, Vehicle>> = listOf(
        Regex("""\bmonster\s*truck\b""", RegexOption.IGNORE_CASE) to Vehicle.MONSTER_TRUCK,
        Regex("""\bsports?\s*car\b""", RegexOption.IGNORE_CASE) to Vehicle.SPORTS_CAR,
        Regex("""\bst[o0]ck\s*car\b""", RegexOption.IGNORE_CASE) to Vehicle.STOCK_CAR,
        Regex("""\bsuper\s*car\b""", RegexOption.IGNORE_CASE) to Vehicle.SUPERCAR,
        Regex("""\bm[o0]t[o0]r\s*cycle\b""", RegexOption.IGNORE_CASE) to Vehicle.MOTORCYCLE,
        Regex("""\bm[o0]t[o0]r\s*bike\b""", RegexOption.IGNORE_CASE) to Vehicle.MOTORCYCLE,
        Regex("""\bsuv\b""", RegexOption.IGNORE_CASE) to Vehicle.SUV,
        Regex("""\b[o0]rv\b""", RegexOption.IGNORE_CASE) to Vehicle.ORV,
        Regex("""\batv\b""", RegexOption.IGNORE_CASE) to Vehicle.ATV,
        Regex("""\bcar\b""", RegexOption.IGNORE_CASE) to Vehicle.CAR
    )

    fun parse(imageWidth: Int, imageHeight: Int, lines: List<OcrTextLine>): ParsedScreenshotResult {
        if (imageWidth <= 0 || imageHeight <= 0 || lines.isEmpty()) {
            return ParsedScreenshotResult(
                knownTrack = null,
                knownSlot = null,
                cards = emptyList(),
                warnings = listOf("স্ক্রিনশটে কোনো টেক্সট পাওয়া যায়নি")
            )
        }

        val w = imageWidth.toFloat()
        val h = imageHeight.toFloat()
        val warnings = mutableListOf<String>()
        val rawText = lines.joinToString("\n") { it.text }

        // ০. রেস শেষের উইনার / আউটকাম ব্যানার + বেটিং কাউন্টডাউন / হেডার টেলিমেট্রি শনাক্ত করা
        var detectedWinner: Vehicle? = null
        var hasOutcomeBanner = false
        var outcomeAnchorTopY: Int? = null
        var countdownSec: Int? = null
        var reportedBettors: Int? = null
        var reportedTotalPoolM: Double? = null

        for (line in lines) {
            val normalizedText = joinedWonRegex.replace(line.text) { "${it.groupValues[1]} ${it.groupValues[2]}" }
            val hasWonKeyword = winnerLineRegex.containsMatchIn(normalizedText)
            val hasOutcome = outcomeBannerRegex.containsMatchIn(normalizedText)
            if (hasWonKeyword || hasOutcome) {
                hasOutcomeBanner = true
                val topInt = line.top.toInt()
                if (outcomeAnchorTopY == null || topInt > outcomeAnchorTopY) {
                    outcomeAnchorTopY = topInt
                }
            }
            if (hasWonKeyword && detectedWinner == null) {
                val winVehicle = matchVehicle(normalizedText)
                if (winVehicle != null) {
                    detectedWinner = winVehicle
                }
            }
            if (!hasWonKeyword && !hasOutcome) {
                val hm = headerTelemetryRegex.find(line.text)
                if (hm != null) {
                    reportedBettors = hm.groupValues[1].toIntOrNull()
                    reportedTotalPoolM = hm.groupValues[2].replace(",", "").toDoubleOrNull()?.div(1_000_000.0)
                    val sec = hm.groupValues[3].toIntOrNull()
                    if (sec != null && sec in 0..60) countdownSec = sec
                } else if (countdownSec == null && line.centerY < h * 0.65f && !oddsRegex.containsMatchIn(line.text)) {
                    val cm = countdownRegex.find(line.text)
                    val sec = cm?.let { (it.groupValues[1].ifBlank { it.groupValues[2] }).toIntOrNull() }
                    if (sec != null && sec in 0..60) countdownSec = sec
                }
            }
        }

        // ১. গাড়ির কার্ড ও নামগুলো খুঁজে Y-অবস্থান বের করা
        val vehicleNameLines = lines.mapNotNull { line ->
            val v = matchVehicle(line.text)
            if (v != null && line.centerY > h * 0.40f && !winnerLineRegex.containsMatchIn(line.text)) {
                line to v
            } else {
                null
            }
        }

        // ট্র্যাক ব্যানার সাধারণত গাড়ির নামের উপরে থাকে
        val cardAreaTopLimit = vehicleNameLines
            .minOfOrNull { it.first.centerY }
            ?.let { it - h * 0.25f }
            ?: (h * 0.40f)

        // ২. দৃশ্যমান ট্র্যাক ও তার স্লট (Left/Middle/Right) বের করা
        var foundTrack: TrackType? = null
        var foundSlot: TrackSlot? = null
        val trackCandidates = lines
            .filter { it.centerY < (vehicleNameLines.minOfOrNull { v -> v.first.centerY } ?: (h * 0.72f)) }
            .sortedByDescending { it.centerY }

        for (line in trackCandidates) {
            val matchedTrack = matchTrack(line.text)
            if (matchedTrack != null) {
                foundTrack = matchedTrack
                foundSlot = when {
                    line.centerX < w * 0.37f -> TrackSlot.LEFT
                    line.centerX <= w * 0.63f -> TrackSlot.MIDDLE
                    else -> TrackSlot.RIGHT
                }
                break
            }
        }
        if (foundTrack == null) {
            warnings += "ট্র্যাকের নাম স্পষ্ট পড়া যায়নি — অনুগ্রহ করে ম্যানুয়ালি বেছে নিন"
        }

        // ৩. ৩টি অনুভূমিক কলামে (বাম/মাঝ/ডান) কার্ডের তথ্য আলাদা করা
        val cardMinY = cardAreaTopLimit.coerceAtLeast(h * 0.30f)
        val columnBuckets = Array(3) { mutableListOf<OcrTextLine>() }
        for (line in lines) {
            if (line.centerY < cardMinY) continue
            if (winnerLineRegex.containsMatchIn(line.text)) continue
            val col = when {
                line.centerX < w * 0.365f -> 0
                line.centerX <= w * 0.635f -> 1
                else -> 2
            }
            columnBuckets[col].add(line)
        }

        val parsedCards = (0..2).map { idx ->
            parseColumnCard(idx, columnBuckets[idx])
        }

        // ৪. যদি কোনো কলামে গাড়ির নাম OCR না পায়, তবে তার baseOdds থেকে অনুমান করার চেষ্টা
        val resolvedCards = resolveMissingVehiclesFromBaseOdds(parsedCards)

        val missingCars = resolvedCards.count { it.vehicle == null }
        if (missingCars > 0) {
            warnings += "${missingCars}টি গাড়ির নাম সঠিকভাবে পড়া যায়নি"
        }
        val dupes = resolvedCards.mapNotNull { it.vehicle }.let { list -> list.size != list.distinct().size }
        if (dupes) {
            warnings += "গাড়ির নামের মধ্যে মিল পাওয়া গেছে — দয়া করে যাচাই করুন"
        }

        return ParsedScreenshotResult(
            knownTrack = foundTrack,
            knownSlot = foundSlot,
            cards = resolvedCards,
            detectedWinner = detectedWinner,
            hasOutcomeBanner = hasOutcomeBanner,
            outcomeAnchorTopY = outcomeAnchorTopY,
            countdownSecondsRemaining = countdownSec,
            reportedBettors = reportedBettors,
            reportedTotalPoolMillions = reportedTotalPoolM,
            rawText = rawText,
            warnings = warnings
        )
    }

    private fun parseColumnCard(slotIndex: Int, colLines: List<OcrTextLine>): ParsedVehicleCard {
        val sorted = colLines.sortedBy { it.centerY }
        var vehicle: Vehicle? = null
        var liveOdds: Double? = null
        var baseOdds: Double? = null
        var poolMillions: Double? = null

        for (line in sorted) {
            if (vehicle == null) {
                vehicle = matchVehicle(line.text)
            }

            if (baseOdds == null) {
                val m = oddsRegex.find(line.text)
                if (m != null) {
                    val leftStr = m.groupValues[1]
                    val rightNum = m.groupValues[2].toDoubleOrNull()
                    if (rightNum != null && rightNum in 1.5..10.0) {
                        baseOdds = rightNum
                        liveOdds = if (leftStr == "-") null else leftStr.toDoubleOrNull()?.takeIf { it > 0.0 }
                    }
                }
            }

            if (poolMillions == null && !line.text.contains("/")) {
                val pm = poolRegex.find(line.text)
                if (pm != null) {
                    val digits = pm.groupValues[1].replace(",", "").toLongOrNull()
                    if (digits != null && digits >= 1000L) {
                        poolMillions = digits / 1_000_000.0
                    }
                }
            }
        }

        return ParsedVehicleCard(
            slotIndex = slotIndex,
            vehicle = vehicle,
            liveOdds = liveOdds,
            baseOdds = baseOdds,
            poolMillions = poolMillions
        )
    }

    private fun resolveMissingVehiclesFromBaseOdds(cards: List<ParsedVehicleCard>): List<ParsedVehicleCard> {
        val alreadyUsed = cards.mapNotNull { it.vehicle }.toMutableSet()
        return cards.map { card ->
            if (card.vehicle != null || card.baseOdds == null) {
                card
            } else {
                val candidates = Vehicle.entries.filter {
                    abs(it.baseOdds - card.baseOdds) < 0.06 && it !in alreadyUsed
                }
                if (candidates.size == 1) {
                    val inferred = candidates.first()
                    alreadyUsed.add(inferred)
                    card.copy(vehicle = inferred)
                } else {
                    card
                }
            }
        }
    }

    internal fun matchTrack(raw: String): TrackType? {
        val norm = raw.lowercase(Locale.US)
            .replace("0", "o")
            .replace("1", "i")
            .replace("5", "s")
            .replace(Regex("""[^a-z\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        return when {
            norm.contains("expressway") || norm.contains("express way") || norm.contains("exprcss") -> TrackType.EXPRESSWAY
            norm.contains("highway") || norm.contains("high way") || norm.contains("hiway") -> TrackType.HIGHWAY
            norm.contains("pothole") || norm.contains("pot hole") -> TrackType.POTHOLES
            norm.contains("desert") || norm.contains("dessert") -> TrackType.DESERT
            norm.contains("bumpy") -> TrackType.BUMPY
            norm.contains("dirt") -> TrackType.DIRT
            else -> null
        }
    }

    internal fun matchVehicle(raw: String): Vehicle? {
        val cleaned = raw
            .replace(Regex("""[^A-Za-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.isEmpty()) return null
        for ((regex, vehicle) in vehicleMatchers) {
            if (regex.containsMatchIn(cleaned)) {
                return vehicle
            }
        }
        return null
    }
}
