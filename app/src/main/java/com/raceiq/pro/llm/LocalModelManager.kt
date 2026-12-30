package com.raceiq.pro.llm

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

enum class ModelInstallStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    IMPORTING,
    INSTALLED,
    ERROR
}

data class ModelInstallState(
    val modelId: String,
    val status: ModelInstallStatus = ModelInstallStatus.NOT_INSTALLED,
    val progressPct: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val filePath: String? = null,
    val message: String? = null
)

data class InstalledCustomModel(
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long
)

/**
 * অন-ডিভাইস .litertlm AI মডেল ডাউনলোডার, স্টোরেজ স্ক্যানার ও ম্যানুয়াল ইমপোর্ট ম্যানেজার
 */
class LocalModelManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val modelsDir: File = File(context.filesDir, "ai_models").apply { mkdirs() }
    private val downloadJobs = ConcurrentHashMap<String, Job>()

    private val _installStates = MutableStateFlow<Map<String, ModelInstallState>>(emptyMap())
    val installStates: StateFlow<Map<String, ModelInstallState>> = _installStates.asStateFlow()

    private val _customModels = MutableStateFlow<List<InstalledCustomModel>>(emptyList())
    val customModels: StateFlow<List<InstalledCustomModel>> = _customModels.asStateFlow()

    private val _selectedModelPath = MutableStateFlow<String?>(null)
    val selectedModelPath: StateFlow<String?> = _selectedModelPath.asStateFlow()

    init {
        refreshInstalledModels()
    }

    fun refreshInstalledModels() {
        modelsDir.mkdirs()
        val files = modelsDir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }
        val knownByFile = AiModelCatalog.builtInSpecs.associateBy { it.fileName }

        val states = mutableMapOf<String, ModelInstallState>()
        for (spec in AiModelCatalog.builtInSpecs) {
            val activeJob = downloadJobs[spec.id]
            if (activeJob?.isActive == true) {
                _installStates.value[spec.id]?.let {
                    states[spec.id] = it
                    continue
                }
            }
            val file = File(modelsDir, spec.fileName)
            if (file.exists() && file.length() >= MIN_VALID_MODEL_BYTES) {
                states[spec.id] = ModelInstallState(
                    modelId = spec.id,
                    status = ModelInstallStatus.INSTALLED,
                    progressPct = 100,
                    downloadedBytes = file.length(),
                    totalBytes = file.length(),
                    filePath = file.absolutePath,
                    message = "ডিভাইসে প্রস্তুত (${formatMb(file.length())})"
                )
            } else {
                states[spec.id] = ModelInstallState(
                    modelId = spec.id,
                    status = ModelInstallStatus.NOT_INSTALLED,
                    totalBytes = spec.sizeBytes
                )
            }
        }

        val custom = files
            .filter { !knownByFile.containsKey(it.name) && it.length() >= MIN_VALID_MODEL_BYTES }
            .sortedByDescending { it.lastModified() }
            .map { InstalledCustomModel(it.name, it.absolutePath, it.length()) }

        _installStates.value = states
        _customModels.value = custom

        val savedPath = prefs.getString(KEY_SELECTED_MODEL_PATH, null)
        if (savedPath != null && File(savedPath).exists()) {
            _selectedModelPath.value = savedPath
        } else if (savedPath != null) {
            prefs.edit().remove(KEY_SELECTED_MODEL_PATH).apply()
            _selectedModelPath.value = null
        }
    }

    fun selectActiveModelPath(path: String?) {
        _selectedModelPath.value = path
        if (path != null) {
            prefs.edit().putString(KEY_SELECTED_MODEL_PATH, path).apply()
        } else {
            prefs.edit().remove(KEY_SELECTED_MODEL_PATH).apply()
        }
    }

    fun getAvailableStorageBytes(): Long {
        return runCatching {
            val stat = StatFs(modelsDir.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    fun startDownload(spec: AiModelSpec) {
        if (downloadJobs[spec.id]?.isActive == true) return
        val destFile = File(modelsDir, spec.fileName)
        if (destFile.exists() && destFile.length() >= MIN_VALID_MODEL_BYTES) {
            refreshInstalledModels()
            return
        }

        val avail = getAvailableStorageBytes()
        if (avail in 1L until (spec.sizeBytes + 200L * 1024L * 1024L)) {
            updateSpecState(
                spec.id,
                ModelInstallState(
                    modelId = spec.id,
                    status = ModelInstallStatus.ERROR,
                    totalBytes = spec.sizeBytes,
                    message = "পর্যাপ্ত স্টোরেজ নেই — কমপক্ষে ${spec.sizeLabel} ফ্রি জায়গা প্রয়োজন (ফ্রি: ${formatMb(avail)})।"
                )
            )
            return
        }

        val job = scope.launch {
            val partFile = File(modelsDir, "${spec.fileName}.part")
            var conn: HttpURLConnection? = null
            try {
                updateSpecState(
                    spec.id,
                    ModelInstallState(
                        modelId = spec.id,
                        status = ModelInstallStatus.DOWNLOADING,
                        progressPct = 0,
                        downloadedBytes = partFile.takeIf { it.exists() }?.length() ?: 0L,
                        totalBytes = spec.sizeBytes,
                        message = "সার্ভারের সাথে সংযোগ হচ্ছে..."
                    )
                )

                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val opened = openWithRedirects(spec.downloadUrl, resumeOffset = existingBytes)
                conn = opened.connection
                val code = opened.responseCode

                if (code == 401 || code == 403) {
                    updateSpecState(
                        spec.id,
                        ModelInstallState(
                            modelId = spec.id,
                            status = ModelInstallStatus.ERROR,
                            totalBytes = spec.sizeBytes,
                            message = "এই মডেল ডাউনলোডে HuggingFace লাইসেন্স অ্যাপ্রুভ বা লগইন প্রয়োজন — 'ডাউনলোড লিংক' বাটন ব্যবহার করুন।"
                        )
                    )
                    return@launch
                }

                if (code !in 200..299) {
                    updateSpecState(
                        spec.id,
                        ModelInstallState(
                            modelId = spec.id,
                            status = ModelInstallStatus.ERROR,
                            totalBytes = spec.sizeBytes,
                            message = "ডাউনলোড ব্যর্থ (HTTP $code) — চাইলে ব্রাউজার লিংক থেকে ডাউনলোড করে ইমপোর্ট করুন।"
                        )
                    )
                    return@launch
                }

                val isAppend = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L)
                if (!isAppend && partFile.exists()) {
                    partFile.delete()
                }
                val startOffset = if (isAppend) existingBytes else 0L
                val contentLen = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                val totalExpected = when {
                    contentLen > 0L -> startOffset + contentLen
                    spec.sizeBytes > 0L -> spec.sizeBytes
                    else -> 0L
                }

                var downloaded = startOffset
                var lastReportBytes = startOffset
                val buffer = ByteArray(64 * 1024)

                conn.inputStream.use { input ->
                    FileOutputStream(partFile, isAppend).use { output ->
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReportBytes >= 512 * 1024L || downloaded == totalExpected) {
                                lastReportBytes = downloaded
                                val pct = if (totalExpected > 0L) {
                                    ((downloaded * 100.0) / totalExpected).toInt().coerceIn(0, 99)
                                } else {
                                    0
                                }
                                updateSpecState(
                                    spec.id,
                                    ModelInstallState(
                                        modelId = spec.id,
                                        status = ModelInstallStatus.DOWNLOADING,
                                        progressPct = pct,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalExpected,
                                        message = "ডাউনলোড হচ্ছে: ${formatMb(downloaded)} / ${formatMb(totalExpected)} ($pct%)"
                                    )
                                )
                            }
                        }
                        output.flush()
                    }
                }

                if (!isActive) {
                    return@launch
                }

                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                selectActiveModelPath(destFile.absolutePath)
                refreshInstalledModels()
            } catch (_: CancellationException) {
                refreshInstalledModels()
            } catch (t: Throwable) {
                updateSpecState(
                    spec.id,
                    ModelInstallState(
                        modelId = spec.id,
                        status = ModelInstallStatus.ERROR,
                        totalBytes = spec.sizeBytes,
                        message = "নেটওয়ার্ক ত্রুটি: ${t.message ?: "ডাউনলোড সম্পন্ন হয়নি"}"
                    )
                )
            } finally {
                conn?.disconnect()
                downloadJobs.remove(spec.id)
            }
        }
        downloadJobs[spec.id] = job
    }

    fun cancelDownload(modelId: String) {
        downloadJobs.remove(modelId)?.cancel()
        refreshInstalledModels()
    }

    suspend fun importModelFromUri(uri: Uri, targetSpec: AiModelSpec? = null): Result<InstalledCustomModel> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolvedName = targetSpec?.fileName
                    ?: queryDisplayName(uri)?.takeIf { it.isNotBlank() }
                    ?: "imported_judge_${System.currentTimeMillis()}.litertlm"
                val safeName = resolvedName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val destFile = File(modelsDir, safeName)
                val partFile = File(modelsDir, "$safeName.part")

                if (targetSpec != null) {
                    updateSpecState(
                        targetSpec.id,
                        ModelInstallState(
                            modelId = targetSpec.id,
                            status = ModelInstallStatus.IMPORTING,
                            message = "মডেল ফাইল কপি হচ্ছে..."
                        )
                    )
                }

                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(partFile, false).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val r = input.read(buffer)
                            if (r == -1) break
                            output.write(buffer, 0, r)
                        }
                        output.flush()
                    }
                } ?: error("ফাইল পড়া যায়নি")

                if (partFile.length() < MIN_VALID_MODEL_BYTES) {
                    partFile.delete()
                    error("নির্বাচিত ফাইলটি বৈধ .litertlm মডেল নয় (আকার খুব ছোট)")
                }

                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                selectActiveModelPath(destFile.absolutePath)
                refreshInstalledModels()
                InstalledCustomModel(destFile.name, destFile.absolutePath, destFile.length())
            }.onFailure {
                refreshInstalledModels()
            }
        }

    fun deleteModelByPath(filePath: String) {
        val file = File(filePath)
        if (file.exists()) {
            file.delete()
        }
        val partFile = File("${file.absolutePath}.part")
        if (partFile.exists()) {
            partFile.delete()
        }
        if (_selectedModelPath.value == filePath) {
            selectActiveModelPath(null)
        }
        refreshInstalledModels()
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun updateSpecState(modelId: String, state: ModelInstallState) {
        _installStates.update { current ->
            current.toMutableMap().apply { put(modelId, state) }
        }
    }

    private data class RedirectResponse(val connection: HttpURLConnection, val responseCode: Int)

    private fun openWithRedirects(startUrl: String, resumeOffset: Long): RedirectResponse {
        var currentUrl = startUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "RaceIQPro-Android/1.0")
                if (resumeOffset > 0L) {
                    setRequestProperty("Range", "bytes=$resumeOffset-")
                }
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("রিডাইরেক্ট লিংক পাওয়া যায়নি")
                currentUrl = URL(URL(currentUrl), loc).toString()
            } else {
                return RedirectResponse(conn, code)
            }
        }
        error("অতিরিক্ত HTTP রিডাইরেক্ট হয়েছে")
    }

    companion object {
        private const val PREFS_NAME = "raceiq_model_manager_prefs"
        private const val KEY_SELECTED_MODEL_PATH = "selected_model_path"
        private const val MIN_VALID_MODEL_BYTES = 20L * 1024L * 1024L

        fun formatMb(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
            } else {
                String.format(java.util.Locale.US, "%.0f MB", mb)
            }
        }
    }
}
