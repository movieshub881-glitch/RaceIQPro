package com.raceiq.pro.llm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.raceiq.pro.engine.LlmJudgeAudit
import com.raceiq.pro.engine.PredictionResult
import com.raceiq.pro.engine.RaceEntry
import com.raceiq.pro.engine.RoundHistoryEntry
import com.raceiq.pro.engine.TrackSlot
import com.raceiq.pro.engine.TrackType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.Executors

data class OnDeviceLlmState(
    val loadedModelPath: String? = null,
    val loadedModelName: String? = null,
    val loadedModelId: String? = null,
    val usedGpu: Boolean = false,
    val isLoading: Boolean = false,
    val isJudging: Boolean = false,
    val statusMessage: String = "কোনো অফলাইন LLM লোড করা নেই (বিল্ট-ইন ৪-মডেল কোর্ট চালু)",
    val lastError: String? = null
)

/**
 * Google LiteRT-LM (`com.google.ai.edge.litertlm`) অন-ডিভাইস LLM সর্বোচ্চ বিচারক রানটাইম।
 * সিঙ্গেল-থ্রেড এক্সিকিউটর ও Mutex দিয়ে নিরাপদভাবে CPU/GPU-তে .litertlm মডেল লোড ও রান করে।
 */
class OnDeviceLlmJudgeRunner(context: Context) {

    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private var engine: Engine? = null
    private var activeSpec: AiModelSpec? = null

    private val _state = MutableStateFlow(OnDeviceLlmState())
    val state: StateFlow<OnDeviceLlmState> = _state.asStateFlow()

    suspend fun loadModel(modelPath: String, spec: AiModelSpec? = null): Result<Unit> =
        withContext(dispatcher) {
            mutex.withLock {
                val file = File(modelPath)
                if (!file.exists() || !file.isFile) {
                    val err = "মডেল ফাইল পাওয়া যায়নি: $modelPath"
                    _state.update { it.copy(isLoading = false, lastError = err, statusMessage = err) }
                    return@withLock Result.failure(IllegalStateException(err))
                }
                if (engine?.engineConfig?.modelPath == modelPath && engine?.isInitialized() == true) {
                    return@withLock Result.success(Unit)
                }

                releaseLocked()
                val resolvedSpec = spec ?: AiModelCatalog.builtInSpecs.firstOrNull { it.fileName == file.name }
                val displayName = resolvedSpec?.name ?: file.nameWithoutExtension
                val modelId = resolvedSpec?.id ?: "custom_${file.name}"

                _state.update {
                    it.copy(
                        isLoading = true,
                        lastError = null,
                        statusMessage = "$displayName মেমোরিতে লোড হচ্ছে..."
                    )
                }

                // প্রথমে GPU (OpenCL) চেষ্টা করা হয়; ডিভাইস সাপোর্ট না করলে স্বয়ংক্রিয়ভাবে CPU ফলব্যাক
                val initAttempt = tryInitialize(modelPath, tryGpu = true)
                    .recoverCatching { tryInitialize(modelPath, tryGpu = false).getOrThrow() }

                initAttempt.fold(
                    onSuccess = { (initializedEngine, gpuEnabled) ->
                        engine = initializedEngine
                        activeSpec = resolvedSpec
                        val hwTag = if (gpuEnabled) "GPU" else "CPU"
                        _state.value = OnDeviceLlmState(
                            loadedModelPath = modelPath,
                            loadedModelName = displayName,
                            loadedModelId = modelId,
                            usedGpu = gpuEnabled,
                            isLoading = false,
                            isJudging = false,
                            statusMessage = "$displayName প্রস্তুত ($hwTag মোড)",
                            lastError = null
                        )
                        Result.success(Unit)
                    },
                    onFailure = { throwable ->
                        releaseLocked()
                        val msg = "মডেল লোড ব্যর্থ: ${throwable.message ?: "অপর্যাপ্ত RAM বা ফাইল ত্রুটি"}"
                        _state.value = OnDeviceLlmState(
                            statusMessage = msg,
                            lastError = msg
                        )
                        Result.failure(throwable)
                    }
                )
            }
        }

    private fun tryInitialize(modelPath: String, tryGpu: Boolean): Result<Pair<Engine, Boolean>> {
        val backend = if (tryGpu) Backend.GPU() else Backend.CPU()
        var candidate: Engine? = null
        return runCatching {
            val config = EngineConfig(
                modelPath = modelPath,
                backend = backend,
                maxNumTokens = 2048,
                cacheDir = appContext.cacheDir.absolutePath
            )
            val created = Engine(config)
            candidate = created
            created.initialize()
            created to tryGpu
        }.onFailure {
            // Google LiteRT-LM rule: only close cleanly if initialized; avoid calling close if init threw,
            // just clear reference
            if (candidate?.isInitialized() == true) {
                runCatching { candidate?.close() }
            }
            candidate = null
        }
    }

    suspend fun adjudicateRace(
        result: PredictionResult,
        entries: List<RaceEntry>,
        knownTrack: TrackType?,
        knownSlot: TrackSlot?,
        history: List<RoundHistoryEntry>
    ): Result<LlmJudgeAudit> = withContext(dispatcher) {
        mutex.withLock {
            val currentEngine = engine?.takeIf { it.isInitialized() }
                ?: return@withLock Result.failure(IllegalStateException("কোনো অন-ডিভাইস AI মডেল লোড করা নেই"))

            val currentState = _state.value
            val modelName = currentState.loadedModelName ?: "Local LLM"
            val modelId = currentState.loadedModelId ?: "local_litertlm"
            val supportsThinking = activeSpec?.supportsThinking == true

            _state.update {
                it.copy(
                    isJudging = true,
                    lastError = null,
                    statusMessage = "$modelName পর্যবেক্ষণ ও চূড়ান্ত বিচার করছে..."
                )
            }

            var conversation: Conversation? = null
            try {
                val startMs = System.currentTimeMillis()
                val convConfig = ConversationConfig(
                    systemInstruction = Contents.of(AiModelCatalog.SUPREME_JUDGE_SYSTEM_PROMPT),
                    samplerConfig = SamplerConfig(
                        topK = 20,
                        topP = 0.90,
                        temperature = 0.25,
                        seed = 42
                    ),
                    thinkingConfig = ThinkingConfig(
                        enableThinking = supportsThinking,
                        thinkingTokenBudget = if (supportsThinking) 384 else 0
                    )
                )
                val activeConv = currentEngine.createConversation(convConfig)
                conversation = activeConv
                val prompt = AiModelCatalog.buildCaseDossierPrompt(result, knownTrack, knownSlot, history)

                val sb = StringBuilder()
                withTimeout(45_000L) {
                    activeConv.sendMessageAsync(prompt).collect { msg ->
                        sb.append(msg.toString())
                        if (sb.length > 3500) {
                            runCatching { activeConv.cancelProcess() }
                        }
                    }
                }
                val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val audit = AiModelCatalog.parseJudgeResponse(
                    rawResponse = sb.toString(),
                    modelId = modelId,
                    modelDisplayName = modelName,
                    entries = entries,
                    latencyMs = latency,
                    usedGpu = currentState.usedGpu
                )
                _state.update {
                    it.copy(
                        isJudging = false,
                        statusMessage = "$modelName রায় দিয়েছে (${latency}ms)",
                        lastError = null
                    )
                }
                Result.success(audit)
            } catch (t: Throwable) {
                runCatching { conversation?.cancelProcess() }
                val err = "বিচারক রান ব্যর্থ: ${t.message ?: "অজানা ত্রুটি"}"
                _state.update { it.copy(isJudging = false, lastError = err, statusMessage = err) }
                Result.failure(t)
            } finally {
                runCatching { conversation?.close() }
                conversation = null
            }
        }
    }

    suspend fun unloadModel() {
        withContext(dispatcher) {
            mutex.withLock {
                releaseLocked()
                _state.value = OnDeviceLlmState()
            }
        }
    }

    private fun releaseLocked() {
        val current = engine
        engine = null
        activeSpec = null
        if (current != null && current.isInitialized()) {
            runCatching { current.close() }
        }
    }

    fun shutdown() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.let { /* handled below */ }
        executor.execute {
            releaseLocked()
        }
        scope.cancel()
        executor.shutdown()
    }
}
