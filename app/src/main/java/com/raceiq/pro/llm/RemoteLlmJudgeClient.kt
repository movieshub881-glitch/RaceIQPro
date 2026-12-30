package com.raceiq.pro.llm

import android.content.Context
import com.raceiq.pro.engine.LlmJudgeAudit
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

enum class RemoteJudgeProvider(val label: String, val defaultEndpoint: String, val defaultModel: String) {
    NONE("বন্ধ (অফলাইন ইঞ্জিন / লোকাল .litertlm)", "", ""),
    GEMINI(
        label = "Google Gemini API (Pro / Flash)",
        defaultEndpoint = "https://generativelanguage.googleapis.com/v1beta/models/",
        defaultModel = "gemini-2.5-flash"
    ),
    OPENAI_COMPATIBLE(
        label = "OpenAI / OpenRouter / Groq / Ollama লোকাল",
        defaultEndpoint = "http://127.0.0.1:11434/v1/chat/completions",
        defaultModel = "qwen2.5:3b"
    )
}

data class RemoteJudgeConfig(
    val provider: RemoteJudgeProvider = RemoteJudgeProvider.NONE,
    val endpointUrl: String = "",
    val modelName: String = "",
    val apiKey: String = ""
) {
    val isConfigured: Boolean
        get() = when (provider) {
            RemoteJudgeProvider.NONE -> false
            RemoteJudgeProvider.GEMINI -> apiKey.isNotBlank() && modelName.isNotBlank()
            RemoteJudgeProvider.OPENAI_COMPATIBLE -> endpointUrl.isNotBlank() && modelName.isNotBlank()
        }
}

/**
 * ঐচ্ছিক রিমোট বা লোকাল HTTP AI সার্ভার (Gemini / DeepSeek / OpenRouter / Termux Ollama) বিচারক ক্লায়েন্ট
 */
class RemoteLlmJudgeClient(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): RemoteJudgeConfig {
        val rawProvider = prefs.getString(KEY_PROVIDER, RemoteJudgeProvider.NONE.name)
        val provider = RemoteJudgeProvider.entries.firstOrNull { it.name == rawProvider }
            ?: RemoteJudgeProvider.NONE
        val defaultEp = provider.defaultEndpoint
        val defaultModel = provider.defaultModel
        return RemoteJudgeConfig(
            provider = provider,
            endpointUrl = prefs.getString(KEY_ENDPOINT, defaultEp).orEmpty().ifBlank { defaultEp },
            modelName = prefs.getString(KEY_MODEL, defaultModel).orEmpty().ifBlank { defaultModel },
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty()
        )
    }

    fun saveConfig(config: RemoteJudgeConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_ENDPOINT, config.endpointUrl.trim())
            .putString(KEY_MODEL, config.modelName.trim())
            .putString(KEY_API_KEY, config.apiKey.trim())
            .apply()
    }

    suspend fun evaluate(
        config: RemoteJudgeConfig,
        result: PredictionResult,
        entries: List<RaceEntry>,
        knownTrack: TrackType?,
        knownSlot: TrackSlot?,
        history: List<RoundHistoryEntry>
    ): LlmJudgeAudit = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val prompt = AiModelCatalog.buildCaseDossierPrompt(result, knownTrack, knownSlot, history)
        val rawText = when (config.provider) {
            RemoteJudgeProvider.GEMINI -> callGemini(config, prompt)
            RemoteJudgeProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(config, prompt)
            RemoteJudgeProvider.NONE -> error("Remote judge provider is disabled")
        }
        val latency = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        AiModelCatalog.parseJudgeResponse(
            rawResponse = rawText,
            modelId = "remote_${config.provider.name.lowercase()}",
            modelDisplayName = config.modelName.ifBlank { config.provider.label },
            entries = entries,
            latencyMs = latency,
            usedGpu = true
        )
    }

    private fun callGemini(config: RemoteJudgeConfig, userPrompt: String): String {
        val base = config.endpointUrl.trimEnd('/')
        val urlStr = if (base.endsWith(":generateContent")) {
            "$base?key=${config.apiKey}"
        } else {
            "$base/${config.modelName.trim()}:generateContent?key=${config.apiKey}"
        }
        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", AiModelCatalog.SUPREME_JUDGE_SYSTEM_PROMPT)))
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("maxOutputTokens", 450)
                    .put("responseMimeType", "application/json")
            )
        }
        val resp = postJson(urlStr, payload.toString(), emptyMap())
        val obj = JSONObject(resp)
        val candidates = obj.optJSONArray("candidates") ?: error("Empty Gemini response")
        val first = candidates.getJSONObject(0)
        val parts = first.getJSONObject("content").getJSONArray("parts")
        return parts.getJSONObject(0).getString("text")
    }

    private fun callOpenAiCompatible(config: RemoteJudgeConfig, userPrompt: String): String {
        val payload = JSONObject().apply {
            put("model", config.modelName.trim())
            put("temperature", 0.2)
            put("max_tokens", 450)
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", AiModelCatalog.SUPREME_JUDGE_SYSTEM_PROMPT))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
            )
        }
        val headers = if (config.apiKey.isNotBlank()) {
            mapOf("Authorization" to "Bearer ${config.apiKey.trim()}")
        } else {
            emptyMap()
        }
        val resp = postJson(config.endpointUrl.trim(), payload.toString(), headers)
        val obj = JSONObject(resp)
        val choices = obj.optJSONArray("choices") ?: error("Empty LLM choices")
        return choices.getJSONObject(0).getJSONObject("message").getString("content")
    }

    private fun postJson(urlStr: String, body: String, extraHeaders: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.outputStream.use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).readText()
            }.orEmpty()
            if (code !in 200..299) {
                error("HTTP $code: ${text.take(180)}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val PREFS_NAME = "raceiq_remote_judge_prefs"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_MODEL = "model"
        private const val KEY_API_KEY = "api_key"
    }
}
