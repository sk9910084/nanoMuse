package io.github.nanomuse.models

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import com.openminis.app.logging.AppLogger
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads, keeps and loads the free on-device models ([LocalModels]).
 * One download at a time; a download survives leaving the page, and
 * pausing keeps the partial file so resuming sends a Range request
 * instead of starting over. Nothing here needs a key or a network
 * account: the files come from Hugging Face, and only the gated Gemma
 * repos need a read token, which the person pastes once and which is
 * kept in encrypted preferences.
 *
 * The models are also a provider like any other: [ensureInstance] keeps
 * one `On-device` instance in the provider config, and a finished
 * download adds a model entry under it, so the model shows in the
 * chat slot's picker next to the cloud and own-key models and the
 * agent loop reaches it through the normal [ProviderFactory] path.
 * Only one model is resident in memory at a time; loading another
 * ejects the first, and [eject] unloads it by hand.
 */
object LocalModelManager {
    private const val TAG = "LocalModels"
    const val INSTANCE_ID = "nanomuse-local-model"
    const val INSTANCE_LABEL = "On-device"
    private const val PREFS = "nanomuse_local_models"
    private const val SECURE_PREFS = "nanomuse_local_models_secure"
    private const val KEY_HF_TOKEN = "hf_token"
    private const val DIR = "local-models"
    private const val CHUNK = 8192

    sealed interface State {
        data object NotDownloaded : State
        data class Downloading(val downloadedBytes: Long, val totalBytes: Long, val paused: Boolean) : State
        data class Downloaded(val bytes: Long) : State
        data class Failed(val needsToken: Boolean) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder().build()

    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()

    /** The model whose download is running right now, or null. */
    private val _activeDownload = MutableStateFlow<String?>(null)
    val activeDownload: StateFlow<String?> = _activeDownload.asStateFlow()

    /** The model loaded in memory right now, or null. */
    private val _resident = MutableStateFlow<String?>(null)
    val resident: StateFlow<String?> = _resident.asStateFlow()

    private var currentCall: Call? = null
    private var currentJob: Job? = null
    private var loaded: LlmInference? = null
    private var loadedId: String? = null
    private val loadMutex = Mutex()

    private fun repo(context: Context) =
        (context.applicationContext as? MinisApp)?.providerRepositoryOrNull

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun securePrefs(context: Context): SharedPreferences? = runCatching {
        val key = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context.applicationContext, SECURE_PREFS, key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrNull()

    /** The Hugging Face read token for the gated Gemma repos, or null. */
    fun hfToken(context: Context): String? =
        securePrefs(context)?.getString(KEY_HF_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun setHfToken(context: Context, token: String) {
        securePrefs(context)?.edit()?.putString(KEY_HF_TOKEN, token.trim())?.apply()
    }

    fun dirFor(context: Context): File =
        File(context.applicationContext.filesDir, DIR).apply { mkdirs() }

    fun fileFor(context: Context, model: LocalModels.LocalModel): File =
        File(dirFor(context), model.fileName)

    private fun partFor(context: Context, model: LocalModels.LocalModel): File =
        File(dirFor(context), model.fileName + ".part")

    /** Re-reads the disk into [states]: call when the page opens. */
    fun scan(context: Context) {
        val next = HashMap<String, State>()
        for (model in LocalModels.CATALOG) {
            val file = fileFor(context, model)
            val part = partFor(context, model)
            next[model.id] = when {
                file.exists() && file.length() > 0 -> State.Downloaded(file.length())
                part.exists() && part.length() > 0 ->
                    State.Downloading(part.length(), 0, paused = true)
                else -> State.NotDownloaded
            }
        }
        _states.value = next
    }

    fun stateOf(id: String): State = _states.value[id] ?: State.NotDownloaded

    private fun setState(id: String, state: State) {
        _states.update { it + (id to state) }
    }

    /** Starts or resumes the download of [model]; a no-op while another model downloads. */
    fun download(context: Context, model: LocalModels.LocalModel) {
        if (currentJob?.isActive == true) return
        if (stateOf(model.id) is State.Downloaded) return
        if (model.gated && hfToken(context) == null) {
            setState(model.id, State.Failed(needsToken = true))
            return
        }
        val appContext = context.applicationContext
        _activeDownload.value = model.id
        currentJob = scope.launch {
            try {
                runDownload(appContext, model)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A cancel (pause or delete) already set the state; only a
                // real failure lands here.
                if (currentCoroutineContext().isActive) {
                    AppLogger.info(TAG, "download of ${model.id} failed: ${e.message}")
                    setState(model.id, State.Failed(needsToken = false))
                }
            } finally {
                currentCall = null
                if (_activeDownload.value == model.id) _activeDownload.value = null
            }
        }
    }

    private suspend fun runDownload(context: Context, model: LocalModels.LocalModel) {
        val part = partFor(context, model)
        var downloaded = if (part.exists()) part.length() else 0L
        val request = Request.Builder().url(model.downloadUrl).apply {
            hfToken(context)?.let { header("Authorization", "Bearer $it") }
            if (downloaded > 0) header("Range", "bytes=$downloaded-")
        }.build()
        val call = client.newCall(request)
        currentCall = call
        call.execute().use { response ->
            when (response.code) {
                401, 403 -> {
                    setState(model.id, State.Failed(needsToken = true))
                    return
                }
                200 -> {
                    // The server ignored the Range header: start over.
                    if (downloaded > 0) {
                        part.delete()
                        downloaded = 0
                    }
                }
                206 -> Unit
                else -> throw java.io.IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw java.io.IOException("empty response")
            val remaining = response.header("Content-Length")?.toLongOrNull() ?: 0L
            val total = downloaded + remaining
            setState(model.id, State.Downloading(downloaded, total, paused = false))
            val out = FileOutputStream(part, downloaded > 0)
            var lastReport = System.currentTimeMillis()
            body.byteStream().use { input ->
                val buf = ByteArray(CHUNK)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buf)
                    if (read < 0) break
                    out.write(buf, 0, read)
                    downloaded += read
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 500) {
                        lastReport = now
                        setState(model.id, State.Downloading(downloaded, total, paused = false))
                    }
                }
            }
            out.flush()
            out.close()
            val file = fileFor(context, model)
            if (!part.renameTo(file)) throw java.io.IOException("could not finish the file")
            setState(model.id, State.Downloaded(file.length()))
            addEntryFor(context, model)
        }
    }

    /** Pauses the running download, keeping the partial file for resume. */
    fun pause(modelId: String) {
        if (_activeDownload.value != modelId) return
        val state = stateOf(modelId)
        if (state is State.Downloading) setState(modelId, state.copy(paused = true))
        currentCall?.cancel()
        currentJob?.cancel()
    }

    /** Cancels the running download and deletes the partial file. */
    fun cancel(context: Context, modelId: String) {
        pause(modelId)
        val model = LocalModels.byId(modelId) ?: return
        partFor(context, model).delete()
        setState(modelId, State.NotDownloaded)
    }

    /** Deletes a downloaded model file and its picker entry; unloads it first when resident. */
    fun delete(context: Context, model: LocalModels.LocalModel) {
        if (_resident.value == model.id) eject()
        fileFor(context, model).delete()
        partFor(context, model).delete()
        setState(model.id, State.NotDownloaded)
        removeEntryFor(context, model)
    }

    /**
     * The one `On-device` provider instance, created on first use and kept
     * afterwards. It carries an empty stored key on purpose: the picker
     * and the chat loop only accept an instance with a credential, and an
     * on-device model needs none, so the empty key marks it credentialed
     * without ever leaving the phone.
     */
    fun ensureInstance(context: Context): ProviderInstance? {
        val repository = repo(context) ?: return null
        repository.instance(INSTANCE_ID)?.let { return it }
        val instance = ProviderInstance(
            id = INSTANCE_ID,
            label = INSTANCE_LABEL,
            providerType = ProviderType.localModel,
            credentialType = ProviderCredential.apiKey,
        )
        repository.addInstance(instance)
        repository.saveApiKey(INSTANCE_ID, "")
        return instance
    }

    /** The picker entry for a downloaded model, added once. */
    fun addEntryFor(context: Context, model: LocalModels.LocalModel) {
        val repository = repo(context) ?: return
        ensureInstance(context) ?: return
        if (repository.entriesFor(INSTANCE_ID).any { it.baseModel.id == model.id }) return
        repository.addEntry(
            ModelEntry(
                providerInstanceId = INSTANCE_ID,
                baseModel = LLMModel(
                    id = model.id,
                    displayName = model.displayName,
                    provider = INSTANCE_LABEL,
                    contextWindow = model.contextWindow,
                    maxOutputTokens = 1024,
                    supportsReasoning = false,
                ),
                isCustom = true,
            ),
        )
    }

    private fun removeEntryFor(context: Context, model: LocalModels.LocalModel) {
        val repository = repo(context) ?: return
        val kept = repository.entriesFor(INSTANCE_ID)
            .filter { it.baseModel.id != model.id }
            .map { it.baseModel }
        repository.replaceEntries(INSTANCE_ID, kept)
    }

    /**
     * The loaded inference engine for [modelId], loading it when it is not
     * resident yet. GPU first, CPU when the GPU backend refuses the model.
     * Only one model stays loaded: loading another ejects the first.
     */
    suspend fun acquire(context: Context, modelId: String): LlmInference = loadMutex.withLock {
        loaded?.takeIf { loadedId == modelId }?.let { return it }
        val model = LocalModels.byId(modelId)
            ?: throw LLMError.TransientError("Unknown on-device model: $modelId")
        val file = fileFor(context, model)
        if (!file.exists()) {
            throw LLMError.TransientError("On-device model is not downloaded: ${model.displayName}")
        }
        ejectLocked()
        val inference = loadInference(context.applicationContext, file, model)
        loaded = inference
        loadedId = modelId
        _resident.value = modelId
        inference
    }

    private fun loadInference(context: Context, file: File, model: LocalModels.LocalModel): LlmInference {
        // Temperature is a per-session setting, not a model one: the
        // inference options builder has no setTemperature, the session
        // options builder does (LocalModelProvider sets it per turn).
        fun options(backend: LlmInference.Backend) =
            LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.absolutePath)
                .setMaxTokens(model.maxTokens)
                .setMaxTopK(40)
                .setPreferredBackend(backend)
                .build()
        return try {
            LlmInference.createFromOptions(context, options(LlmInference.Backend.GPU))
        } catch (e: Exception) {
            AppLogger.info(TAG, "GPU backend refused ${model.id}, falling back to CPU: ${e.message}")
            LlmInference.createFromOptions(context, options(LlmInference.Backend.CPU))
        }
    }

    /** Unloads the resident model from memory. */
    fun eject() {
        scope.launch { loadMutex.withLock { ejectLocked() } }
    }

    private fun ejectLocked() {
        runCatching { loaded?.close() }
        loaded = null
        loadedId = null
        _resident.value = null
    }
}
