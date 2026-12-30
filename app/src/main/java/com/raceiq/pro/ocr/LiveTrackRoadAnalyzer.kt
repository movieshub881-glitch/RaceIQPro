package com.raceiq.pro.ocr

import android.graphics.Bitmap
import com.raceiq.pro.engine.AnalyzedRoadSegment
import com.raceiq.pro.engine.RoadAnalysisMode
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class LiveTrackAnalysisResult(
    val mode: RoadAnalysisMode = RoadAnalysisMode.NONE,
    val segments: List<AnalyzedRoadSegment> = emptyList(),
    val preRaceSlots: Map<TrackSlot, TrackType> = emptyMap(),
    val confidence: Double = 0.0
) {
    val totalsByTrack: Map<TrackType, Double>
        get() = segments
            .filter { it.trackType != TrackType.UNKNOWN && it.percentage > 0.0 }
            .groupBy { it.trackType }
            .mapValues { (_, list) -> list.sumOf { it.percentage } }

    val visualKnownSlot: TrackSlot?
        get() = preRaceSlots.entries.firstOrNull { it.value != TrackType.UNKNOWN }?.key

    val visualKnownTrack: TrackType?
        get() = preRaceSlots.entries.firstOrNull { it.value != TrackType.UNKNOWN }?.value
}

/**
 * কম্পিউটার ভিশন (র‍্যাম পিক্সেল-গ্রিড) ভিত্তিক লাইভ ৬-রোড ও শতাংশ বিশ্লেষক:
 * - চলমান রেস (ONGOING_RACE): নিচের ৩-লেন ট্র্যাক স্ট্রিপ থেকে ০%–১০০% সব রোডের ধরন ও সঠিক % মাপে
 * - প্রি-রেস প্রিভিউ (PRE_RACE_PREVIEW): লাল/সাদা কার্ব চিহ্নিত দৃশ্যমান স্লটটি ৬টি রোড টেক্সচারের সাথে মেলায়
 * - একক ক্রপড প্রিভিউ প্যাচ (classifyPatchInGrid): একক রোড স্ট্রিপ শনাক্ত করতে পারে
 */
object LiveTrackRoadAnalyzer {

    fun analyze(
        colorBitmap: Bitmap,
        maskedRect: BitmapPreprocessor.MaskBounds? = null
    ): LiveTrackAnalysisResult {
        if (colorBitmap.isRecycled) return LiveTrackAnalysisResult()
        val w = colorBitmap.width
        val h = colorBitmap.height
        if (w < 120 || h < 80) return LiveTrackAnalysisResult()

        val pixels = IntArray(w * h)
        colorBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return analyzeGrid(
            grid = PodiumWinnerMatcher.ArrayPixelGrid(w, h, pixels),
            maskedRect = maskedRect
        )
    }

    fun analyzeGrid(
        grid: PodiumWinnerMatcher.PixelGrid,
        maskedRect: BitmapPreprocessor.MaskBounds? = null
    ): LiveTrackAnalysisResult {
        val ongoing = analyzeOngoingGrid(grid, maskedRect)
        if (ongoing.mode == RoadAnalysisMode.ONGOING_RACE && ongoing.segments.isNotEmpty()) {
            return ongoing
        }

        val preRace = analyzePreRaceGrid(grid, maskedRect)
        if (preRace.mode == RoadAnalysisMode.PRE_RACE_PREVIEW) {
            return preRace
        }

        val croppedTile = analyzeCroppedRoadTile(grid)
        if (croppedTile != null) {
            return croppedTile
        }

        return LiveTrackAnalysisResult()
    }

    fun classifyPatchInGrid(
        grid: PodiumWinnerMatcher.PixelGrid,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        halfWindowPx: Int = max(8, grid.width / 80)
    ): TrackType? {
        val safeX0 = x0.coerceIn(0, grid.width - 1)
        val safeX1 = x1.coerceIn(safeX0 + 1, grid.width)
        val safeY0 = y0.coerceIn(0, grid.height - 1)
        val safeY1 = y1.coerceIn(safeY0 + 1, grid.height)
        val stepX = max(1, (safeX1 - safeX0) / 48)
        val stepY = max(1, (safeY1 - safeY0) / 14)

        val rs = ArrayList<Int>(256)
        val gs = ArrayList<Int>(256)
        val bs = ArrayList<Int>(256)
        val colMeans = ArrayList<Double>(48)

        var x = safeX0
        while (x < safeX1) {
            var sumLum = 0.0
            var countLum = 0
            var y = safeY0
            while (y < safeY1) {
                val rgb = grid.rgb(x, y)
                val r = (rgb ushr 16) and 0xFF
                val g = (rgb ushr 8) and 0xFF
                val b = rgb and 0xFF
                rs.add(r)
                gs.add(g)
                bs.add(b)
                sumLum += (r + g + b) / 3.0
                countLum++
                y += stepY
            }
            if (countLum > 0) {
                colMeans.add(sumLum / countLum)
            }
            x += stepX
        }

        if (rs.isEmpty()) return null
        return classifyRgbSamples(rs, gs, bs, colMeans)
    }

    private fun analyzeOngoingGrid(
        grid: PodiumWinnerMatcher.PixelGrid,
        maskedRect: BitmapPreprocessor.MaskBounds?
    ): LiveTrackAnalysisResult {
        val w = grid.width
        val h = grid.height
        if (w < 160 || h < 200) return LiveTrackAnalysisResult()

        val yStart = (h * 0.62f).toInt().coerceIn(0, h - 1)
        val curbRows = ArrayList<Int>()
        val xScanStart = (w * 0.08f).toInt()
        val xScanEnd = (w * 0.92f).toInt()
        val stepX = max(2, w / 180)

        for (y in yStart until h - 1) {
            var redCount = 0
            var whiteCount = 0
            var total = 0
            var x = xScanStart
            while (x < xScanEnd) {
                if (maskedRect == null || !maskedRect.contains(x, y)) {
                    val rgb = grid.rgb(x, y)
                    val r = (rgb ushr 16) and 0xFF
                    val g = (rgb ushr 8) and 0xFF
                    val b = rgb and 0xFF
                    if (isRedCurbPixel(r, g, b)) redCount++
                    else if (isWhiteCurbPixel(r, g, b)) whiteCount++
                    total++
                }
                x += stepX
            }
            if (total >= 16 &&
                redCount >= total * 0.20 &&
                whiteCount >= total * 0.20 &&
                (redCount + whiteCount) >= total * 0.62
            ) {
                curbRows.add(y)
            }
        }

        val bands = groupAdjacentRows(curbRows, maxGap = 5)
        if (bands.size < 2) return LiveTrackAnalysisResult()

        val topCurbBottom = bands.first().second + 1
        val botCurbTop = bands.last().first - 1
        if (botCurbTop - topCurbBottom < h * 0.075f) return LiveTrackAnalysisResult()

        val laneHeight = (botCurbTop - topCurbBottom) / 3.0
        val clearYs = ArrayList<Int>(12)
        for (lane in 0..2) {
            val ly0 = (topCurbBottom + lane * laneHeight).toInt()
            val ly1 = (topCurbBottom + (lane + 1) * laneHeight).toInt()
            clearYs += (ly0 + 3).coerceIn(topCurbBottom, botCurbTop)
            clearYs += (ly0 + 7).coerceIn(topCurbBottom, botCurbTop)
            clearYs += (ly1 - 4).coerceIn(topCurbBottom, botCurbTop)
            clearYs += (ly1 - 8).coerceIn(topCurbBottom, botCurbTop)
        }

        fun isCheckeredCol(x: Int): Boolean {
            var blk = 0
            var wht = 0
            var tot = 0
            for (y in clearYs) {
                if (maskedRect != null && maskedRect.contains(x, y)) continue
                val rgb = grid.rgb(x, y)
                val r = (rgb ushr 16) and 0xFF
                val g = (rgb ushr 8) and 0xFF
                val b = rgb and 0xFF
                tot++
                if (r < 42 && g < 42 && b < 42) blk++
                else if (r > 212 && g > 212 && b > 212 && abs(r - b) < 22) wht++
            }
            return tot >= 4 && blk >= 2 && wht >= 2 && (blk + wht) >= tot * 0.65
        }

        var trackLeft = (w * 0.055f).toInt()
        var lastLeftCheck = -1
        for (x in 0 until (w * 0.16f).toInt()) {
            if (isCheckeredCol(x)) lastLeftCheck = x
        }
        if (lastLeftCheck >= (w * 0.015f).toInt()) {
            trackLeft = lastLeftCheck + 1
        }

        var trackRight = (w * 0.972f).toInt()
        var firstRightCheck = -1
        for (x in w - 1 downTo (w * 0.84f).toInt()) {
            if (isCheckeredCol(x)) firstRightCheck = x
        }
        if (firstRightCheck > (w * 0.84f).toInt()) {
            trackRight = firstRightCheck
        }

        val trackWidth = trackRight - trackLeft
        if (trackWidth < w * 0.55f) return LiveTrackAnalysisResult()

        val colStep = max(2, trackWidth / 220)
        val halfWin = max(8, w / 80)
        val rawCols = ArrayList<TrackType?>(240)

        var x = trackLeft + 2
        while (x < trackRight - 2) {
            val votes = ArrayList<TrackType>(3)
            for (lane in 0..2) {
                val ly0 = (topCurbBottom + lane * laneHeight).toInt()
                val ly1 = (topCurbBottom + (lane + 1) * laneHeight).toInt()
                val lh = ly1 - ly0
                val marginDepth = max(6, (lh * 0.23f).toInt())

                val rs = ArrayList<Int>(48)
                val gs = ArrayList<Int>(48)
                val bs = ArrayList<Int>(48)
                val colMeans = ArrayList<Double>(12)

                var xx = max(trackLeft, x - halfWin)
                val xxEnd = min(trackRight - 1, x + halfWin)
                while (xx <= xxEnd) {
                    var sumL = 0.0
                    var cntL = 0
                    val collectClose = abs(xx - x) <= 4
                    val rowRanges = arrayOf(
                        (ly0 + 4)..min(ly1 - 4, ly0 + marginDepth),
                        max(ly0 + 4, ly1 - marginDepth)..(ly1 - 4)
                    )
                    for (range in rowRanges) {
                        var y = range.first
                        while (y <= range.last) {
                            if (maskedRect == null || !maskedRect.contains(xx, y)) {
                                val rgb = grid.rgb(xx, y)
                                val r = (rgb ushr 16) and 0xFF
                                val g = (rgb ushr 8) and 0xFF
                                val b = rgb and 0xFF
                                if (collectClose) {
                                    rs.add(r)
                                    gs.add(g)
                                    bs.add(b)
                                }
                                sumL += (r + g + b) / 3.0
                                cntL++
                            }
                            y += 2
                        }
                    }
                    if (cntL > 0) colMeans.add(sumL / cntL)
                    xx += 3
                }

                if (rs.isNotEmpty()) {
                    val v = classifyRgbSamples(rs, gs, bs, colMeans)
                    if (v != null) votes.add(v)
                }
            }

            rawCols.add(votes.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key)
            x += colStep
        }

        if (rawCols.isEmpty()) return LiveTrackAnalysisResult()

        // মাস্ক থাকা কলামগুলো নিকটবর্তী কলাম থেকে পূরণ করা
        val filledCols = fillNullGaps(rawCols) ?: return LiveTrackAnalysisResult()

        // স্লাইডিং মোড স্মুথিং (উইন্ডো ব্যাসার্ধ ৩)
        val smoothed = ArrayList<TrackType>(filledCols.size)
        for (i in filledCols.indices) {
            val winStart = max(0, i - 3)
            val winEnd = min(filledCols.lastIndex, i + 3)
            val best = (winStart..winEnd)
                .map { filledCols[it] }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: filledCols[i]
            smoothed.add(best)
        }

        // কনটিগুয়াস সেগমেন্টে ভাগ + <4.5% নয়েজ মার্জ + ১০০.০% নরমালাইজেশন
        val rawSegments = ArrayList<Pair<TrackType, Int>>()
        for (t in smoothed) {
            if (rawSegments.isEmpty() || rawSegments.last().first != t) {
                rawSegments.add(t to 1)
            } else {
                rawSegments[rawSegments.lastIndex] = t to (rawSegments.last().second + 1)
            }
        }

        val totalSamples = smoothed.size.toDouble().coerceAtLeast(1.0)
        val cleaned = ArrayList<Pair<TrackType, Int>>()
        for ((t, cnt) in rawSegments) {
            val pct = (cnt / totalSamples) * 100.0
            if (pct < 4.5 && cleaned.isNotEmpty()) {
                val prev = cleaned.last()
                cleaned[cleaned.lastIndex] = prev.first to (prev.second + cnt)
            } else {
                cleaned.add(t to cnt)
            }
        }

        val merged = ArrayList<Pair<TrackType, Int>>()
        for ((t, cnt) in cleaned) {
            if (merged.isNotEmpty() && merged.last().first == t) {
                merged[merged.lastIndex] = t to (merged.last().second + cnt)
            } else {
                merged.add(t to cnt)
            }
        }

        var cursor = 0.0
        val segments = merged.mapIndexed { idx, (t, cnt) ->
            val rawPct = (cnt / totalSamples) * 100.0
            val roundedPct = ((rawPct * 10.0).roundToInt() / 10.0)
            val startFrac = cursor
            val endFrac = (cursor + cnt / totalSamples).coerceAtMost(1.0)
            cursor = endFrac
            AnalyzedRoadSegment(
                slotIndex = idx,
                trackType = t,
                percentage = roundedPct,
                startFraction = startFrac,
                endFraction = endFrac
            )
        }.toMutableList()

        // রাউন্ডিং অবশিষ্ট সমন্বয় করে যোগফল ঠিক ১০০.০% রাখা
        if (segments.isNotEmpty()) {
            val sumRounded = segments.sumOf { it.percentage }
            val diff = ((100.0 - sumRounded) * 10.0).roundToInt() / 10.0
            if (abs(diff) > 0.0) {
                val maxIdx = segments.indices.maxByOrNull { segments[it].percentage } ?: 0
                segments[maxIdx] = segments[maxIdx].copy(
                    percentage = (segments[maxIdx].percentage + diff).coerceAtLeast(1.0)
                )
            }
        }

        return LiveTrackAnalysisResult(
            mode = RoadAnalysisMode.ONGOING_RACE,
            segments = segments,
            confidence = 0.94
        )
    }

    private fun analyzePreRaceGrid(
        grid: PodiumWinnerMatcher.PixelGrid,
        maskedRect: BitmapPreprocessor.MaskBounds?
    ): LiveTrackAnalysisResult {
        val w = grid.width
        val h = grid.height
        if (w < 160 || h < 200) return LiveTrackAnalysisResult()

        val slotRanges = listOf(
            TrackSlot.LEFT to (0.045f to 0.32f),
            TrackSlot.MIDDLE to (0.365f to 0.635f),
            TrackSlot.RIGHT to (0.68f to 0.955f)
        )

        val ySearchTop = (h * 0.54f).toInt().coerceIn(0, h - 1)
        val ySearchBot = (h * 0.74f).toInt().coerceIn(ySearchTop + 1, h)
        val minBandGap = (h * 0.025f).toInt().coerceAtLeast(12)
        val maxBandGap = (h * 0.095f).toInt().coerceAtLeast(minBandGap + 8)

        val revealed = linkedMapOf<TrackSlot, TrackType>()

        for ((slot, xRange) in slotRanges) {
            val sx0 = (w * xRange.first).toInt().coerceIn(0, w - 2)
            val sx1 = (w * xRange.second).toInt().coerceIn(sx0 + 10, w)
            val stepX = max(2, (sx1 - sx0) / 36)

            val curbRows = ArrayList<Int>()
            for (y in ySearchTop until ySearchBot) {
                var rc = 0
                var wc = 0
                var tot = 0
                var x = sx0
                while (x < sx1) {
                    if (maskedRect == null || !maskedRect.contains(x, y)) {
                        val rgb = grid.rgb(x, y)
                        val r = (rgb ushr 16) and 0xFF
                        val g = (rgb ushr 8) and 0xFF
                        val b = rgb and 0xFF
                        if (isRedCurbPixel(r, g, b)) rc++
                        else if (isWhiteCurbPixel(r, g, b)) wc++
                        tot++
                    }
                    x += stepX
                }
                if (tot >= 8 && rc >= tot * 0.14 && wc >= tot * 0.30 && (rc + wc) >= tot * 0.55) {
                    curbRows.add(y)
                }
            }

            val bands = groupAdjacentRows(curbRows, maxGap = 4)
            if (bands.size >= 2) {
                val bandTop = bands.first().second + 2
                val bandBot = bands.last().first - 2
                val gap = bandBot - bandTop
                if (gap in minBandGap..maxBandGap) {
                    val detected = classifyPatchInGrid(
                        grid = grid,
                        x0 = sx0 + 4,
                        y0 = bandTop + 2,
                        x1 = sx1 - 4,
                        y1 = bandBot - 2,
                        halfWindowPx = max(6, w / 90)
                    )
                    revealed[slot] = detected ?: TrackType.UNKNOWN
                } else {
                    revealed[slot] = TrackType.UNKNOWN
                }
            } else {
                revealed[slot] = TrackType.UNKNOWN
            }
        }

        if (revealed.values.none { it != TrackType.UNKNOWN }) {
            return LiveTrackAnalysisResult()
        }

        return LiveTrackAnalysisResult(
            mode = RoadAnalysisMode.PRE_RACE_PREVIEW,
            preRaceSlots = revealed,
            confidence = 0.88
        )
    }

    internal fun classifyRgbSamples(
        rs: MutableList<Int>,
        gs: MutableList<Int>,
        bs: MutableList<Int>,
        colMeans: List<Double>
    ): TrackType? {
        if (rs.isEmpty()) return null
        rs.sort()
        gs.sort()
        bs.sort()
        val mid = rs.size / 2
        val mr = rs[mid].toDouble()
        val mg = gs[mid].toDouble()
        val mb = bs[mid].toDouble()

        val lum = (mr + mg + mb) / 3.0
        val chroma = mr - mb
        val rg = mr - mg
        val gb = mg - mb
        val cRange = if (colMeans.size >= 2) (colMeans.max() - colMeans.min()) else 0.0

        // ১. Desert: উজ্জ্বল সোনালি বালু
        if (lum > 168.0 && chroma > 46.0 && mr > 190.0) {
            return TrackType.DESERT
        }
        // ২. Bumpy: ভার্টিক্যাল স্পিড-বাম্প পিলারের তীব্র উজ্জ্বলতা পরিবর্তন বা জলপাই-হলুদবরণ অনুপাত
        if (chroma > 18.0 && (cRange > 16.0 || (gb >= 10.0 && gb >= rg * 1.35 && lum < 165.0))) {
            return TrackType.BUMPY
        }
        // ৩. Dirt: গাঢ় লালচে-বাদামি মাটি
        if (chroma > 45.0 && rg > 22.0 && mb < 70.0 && lum < 145.0) {
            return TrackType.DIRT
        }
        // ৪-৬. গ্রে অ্যাসফল্ট ট্র্যাক (Expressway ~160-168, Highway ~138-147, Potholes ~108-115)
        if (lum >= 151.0) {
            return TrackType.EXPRESSWAY
        }
        if (lum >= 127.0) {
            return TrackType.HIGHWAY
        }
        return TrackType.POTHOLES
    }

    private fun isRedCurbPixel(r: Int, g: Int, b: Int): Boolean =
        r > 190 && g < 120 && b < 140

    private fun isWhiteCurbPixel(r: Int, g: Int, b: Int): Boolean =
        r > 205 && g > 205 && b > 205 && abs(r - b) < 25

    private fun groupAdjacentRows(rows: List<Int>, maxGap: Int): List<Pair<Int, Int>> {
        val groups = ArrayList<Pair<Int, Int>>()
        for (y in rows) {
            if (groups.isEmpty() || y > groups.last().second + maxGap) {
                groups.add(y to y)
            } else {
                groups[groups.lastIndex] = groups.last().first to y
            }
        }
        return groups
    }

    private fun fillNullGaps(cols: List<TrackType?>): List<TrackType>? {
        val firstValid = cols.firstOrNull { it != null } ?: return null
        val out = ArrayList<TrackType>(cols.size)
        var lastSeen = firstValid
        for (c in cols) {
            if (c != null) {
                lastSeen = c
                out.add(c)
            } else {
                out.add(lastSeen)
            }
        }
        return out
    }

    private fun analyzeCroppedRoadTile(grid: PodiumWinnerMatcher.PixelGrid): LiveTrackAnalysisResult? {
        val w = grid.width
        val h = grid.height
        if (w < 120 || h < 80 || h > w) return null

        val matched = classifyPatchInGrid(
            grid = grid,
            x0 = (w * 0.06f).toInt(),
            y0 = (h * 0.56f).toInt(),
            x1 = (w * 0.88f).toInt(),
            y1 = (h * 0.88f).toInt(),
            halfWindowPx = max(8, w / 44)
        ) ?: return null

        return LiveTrackAnalysisResult(
            mode = RoadAnalysisMode.PRE_RACE_PREVIEW,
            preRaceSlots = mapOf(TrackSlot.MIDDLE to matched),
            confidence = 0.85
        )
    }
}
