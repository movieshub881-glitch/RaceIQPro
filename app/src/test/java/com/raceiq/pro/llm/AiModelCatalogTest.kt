package com.raceiq.pro.llm

import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RaceIQEngine
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import com.raceiq.pro.engine.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AiModelCatalogTest {

    @Test
    fun catalogHasMultipleVerifiedLiteRtModelsAndDirectLinks() {
        val specs = AiModelCatalog.builtInSpecs
        assertTrue(specs.size >= 5)
        assertTrue(specs.count { it.directInAppDownload } >= 5)
        specs.forEach { spec ->
            assertTrue(spec.fileName.endsWith(".litertlm"))
            assertTrue(spec.downloadUrl.startsWith("https://huggingface.co/litert-community/"))
            assertTrue(spec.modelPageUrl.startsWith("https://huggingface.co/litert-community/"))
            assertTrue(spec.sizeBytes > 100_000_000L)
        }
    }

    @Test
    fun parsesThinkTaggedFencedJsonAndSkipAndFallbackProse() {
        val entries = listOf(
            RaceEntry(Vehicle.SUPERCAR, odds = 1.25, poolMillions = 78.0),
            RaceEntry(Vehicle.ORV, odds = 8.5, poolMillions = 12.0),
            RaceEntry(Vehicle.CAR, odds = 6.0, poolMillions = 10.0)
        )

        val rawThinkJson = """
            <think>
            Supercar only wins on Expressway/Highway while ORV covers Bumpy/Potholes. Crowd is trapped.
            </think>
            ```json
            {
              "pick": "ORV",
              "confidence": 81,
              "observation": "Crowd dumped 78M into Supercar from Expressway visual.",
              "verification": "Physics + EV + active anti-bait rule all favor ORV.",
              "reasoning": "Fade Supercar hype bubble and back ORV at 8.5x."
            }
            ```
        """.trimIndent()

        val audit1 = AiModelCatalog.parseJudgeResponse(
            rawResponse = rawThinkJson,
            modelId = "deepseek_r1_1_5b_q8",
            modelDisplayName = "DeepSeek-R1 1.5B",
            entries = entries,
            latencyMs = 840L,
            usedGpu = true
        )
        assertEquals(Vehicle.ORV, audit1.recommendedVehicle)
        assertFalse(audit1.shouldSkip)
        assertEquals(81.0, audit1.confidencePct!!, 1e-6)
        assertEquals(840L, audit1.latencyMs)
        assertTrue(audit1.usedGpu)

        val skipJson = """{"pick":"SKIP","confidence":44,"observation":"Tight 3-way split","verification":"Conflict","reasoning":"Avoid bet"}"""
        val audit2 = AiModelCatalog.parseJudgeResponse(
            rawResponse = skipJson,
            modelId = "qwen3_0_6b_int4",
            modelDisplayName = "Qwen3 0.6B",
            entries = entries,
            latencyMs = 210L,
            usedGpu = false
        )
        assertNull(audit2.recommendedVehicle)
        assertTrue(audit2.shouldSkip)

        val plainText = "After checking hidden roads, Supercar is clearly best here."
        val audit3 = AiModelCatalog.parseJudgeResponse(
            rawResponse = plainText,
            modelId = "qwen25_1_5b_q8",
            modelDisplayName = "Qwen2.5 1.5B",
            entries = entries,
            latencyMs = 350L,
            usedGpu = false
        )
        assertEquals(Vehicle.SUPERCAR, audit3.recommendedVehicle)
        assertFalse(audit3.shouldSkip)
    }

    @Test
    fun buildsStructuredDossierPromptContainingContendersAndCourt() {
        val engine = RaceIQEngine(Random(3))
        val entries = listOf(
            RaceEntry(Vehicle.SUPERCAR, odds = 1.3, poolMillions = 24.0),
            RaceEntry(Vehicle.ORV, odds = 4.5, poolMillions = 14.0),
            RaceEntry(Vehicle.ATV, odds = 6.5, poolMillions = 4.0)
        )
        val samples = listOf(
            com.raceiq.pro.engine.BettingPoolSample(0L, poolsMillions = mapOf(Vehicle.SUPERCAR to 2.0, Vehicle.ORV to 1.0, Vehicle.ATV to 0.5)),
            com.raceiq.pro.engine.BettingPoolSample(10_000L, poolsMillions = mapOf(Vehicle.SUPERCAR to 18.0, Vehicle.ORV to 3.0, Vehicle.ATV to 1.5)),
            com.raceiq.pro.engine.BettingPoolSample(22_000L, poolsMillions = mapOf(Vehicle.SUPERCAR to 24.0, Vehicle.ORV to 14.0, Vehicle.ATV to 4.0))
        )
        val prevHistory = listOf(
            com.raceiq.pro.engine.RoundHistoryEntry(
                id = 1L,
                timestampMillis = 10_000L,
                primaryVisibleTrack = TrackType.EXPRESSWAY,
                hiddenTrack = TrackType.POTHOLES,
                predictedWinner = Vehicle.ORV,
                actualWinner = Vehicle.ORV,
                verdict = com.raceiq.pro.engine.VerdictType.UPSET_ALERT,
                confidenceMarginPct = 18.0,
                wasCorrect = true,
                crowdFavorite = Vehicle.SUPERCAR,
                totalPoolMillions = 28.0,
                bettingSpeedMPerSec = 1.1
            )
        )
        val res = engine.predictChamet3Slot(
            entries = entries,
            knownTrack = TrackType.EXPRESSWAY,
            knownSlot = TrackSlot.LEFT,
            simulations = 800,
            history = prevHistory,
            bettingSamples = samples
        )
        val prompt = AiModelCatalog.buildCaseDossierPrompt(res, TrackType.EXPRESSWAY, TrackSlot.LEFT, prevHistory)

        assertTrue(prompt.contains("CASE DOSSIER:"))
        assertTrue(prompt.contains("Supercar"))
        assertTrue(prompt.contains("ORV"))
        assertTrue(prompt.contains("5-Model Court Preliminary"))
        assertTrue(prompt.contains("Betting Flow Timeline"))
        assertTrue(prompt.contains("Per-Car Money Curve"))
        assertTrue(prompt.contains("Previous Bet Comparison"))
    }
}
