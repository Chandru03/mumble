package com.mumble.app.llm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.google.ai.edge.litertlm.ThinkingConfig
import com.mumble.app.data.SettingsRepository
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns the one and only LiteRT-LM [Engine] in the process.
 *
 * A loaded Gemma takes well over a gigabyte, so two engines would get the app killed. Every load,
 * unload and generation goes through [engineLock], which makes a second engine impossible and also
 * serialises requests (the engine runs one conversation at a time).
 */
class ModelManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) : TextGenerator {

    private data class Key(val model: GemmaModel, val backend: BackendPreference)
    private class Loaded(val key: Key, val engine: Engine)

    private val engineLock = Mutex()
    private var loaded: Loaded? = null // Guarded by engineLock.

    private val _status = MutableStateFlow<ModelStatus>(ModelStatus.NotLoaded)
    val status: StateFlow<ModelStatus> = _status.asStateFlow()

    private val _installed = MutableStateFlow<Set<GemmaModel>>(emptySet())
    val installed: StateFlow<Set<GemmaModel>> = _installed.asStateFlow()

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState.asStateFlow()
    private var importJob: Job? = null

    /**
     * Counts risky GPU moments (loading, and the first answer after it) that never reported back. A
     * bad GPU driver kills the process instead of throwing, so without this the app would crash again
     * on every launch.
     */
    private val gpuAttempts = File(context.noBackupFilesDir, "gpu_attempts")
    private var gpuUnproven = false // Guarded by engineLock.

    val modelsDir: File
        get() = (context.getExternalFilesDir(MODELS_DIR) ?: File(context.filesDir, MODELS_DIR)).apply { mkdirs() }

    init {
        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
    }

    fun fileFor(model: GemmaModel) = File(modelsDir, model.fileName)

    suspend fun refreshInstalled() = withContext(Dispatchers.IO) {
        _installed.value = GemmaModel.entries.filterTo(mutableSetOf()) { fileFor(it).length() > MIN_MODEL_BYTES }
    }

    /** Loads the selected model ahead of time so the first dictation doesn't wait for it. */
    fun warmUp() {
        scope.launch {
            refreshInstalled()
            if (settings.current().model !in _installed.value) return@launch
            runCatching { engineLock.withLock { ensureLoaded() } }
                .onFailure { Log.w(TAG, "Warm-up failed", it) }
        }
    }

    suspend fun unload() = engineLock.withLock {
        closeEngine()
        _status.value = ModelStatus.NotLoaded
    }

    /** Lets the GPU be tried again after crashes made us fall back to the CPU. */
    fun resetGpuGuard() {
        scope.launch {
            engineLock.withLock {
                gpuAttempts.delete()
                // The CPU engine we fell back to would otherwise stay loaded.
                if ((_status.value as? ModelStatus.Ready)?.backend == "CPU") closeEngine()
            }
            warmUp()
        }
    }

    override fun generate(request: LlmRequest): Flow<String> = channelFlow {
        engineLock.withLock {
            val engine = ensureLoaded()
            try {
                val config = ConversationConfig(
                    systemInstruction = Contents.of(request.system),
                    initialMessages = request.examples.flatMap { (user, model) ->
                        listOf(Message.user(user), Message.model(model))
                    },
                    samplerConfig = SamplerConfig(
                        topK = request.topK,
                        topP = 0.95,
                        temperature = request.temperature,
                    ),
                    maxOutputToken = request.maxOutputTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    speculativeDecodingConfig = SPECULATIVE,
                )
                val contents = when {
                    request.audioWav == null -> Contents.of(request.user)
                    request.user.isEmpty() -> Contents.of(Content.AudioBytes(request.audioWav))
                    else -> Contents.of(Content.AudioBytes(request.audioWav), Content.Text(request.user))
                }
                if (gpuUnproven) countGpuAttempt()
                engine.createConversation(config).use { it.stream(contents) { piece -> send(piece) } }
                if (gpuUnproven) {
                    gpuUnproven = false
                    gpuAttempts.delete()
                }
            } catch (e: CancellationException) {
                if (gpuUnproven) gpuAttempts.delete()
                throw e
            } catch (e: Exception) {
                if (gpuUnproven) gpuAttempts.delete()
                // The engine may be in a bad state after a native error; start fresh next time.
                Log.e(TAG, "Generation failed", e)
                closeEngine()
                _status.value = ModelStatus.NotLoaded
                throw e
            }
        }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private suspend fun Conversation.stream(contents: Contents, onPiece: suspend (String) -> Unit) {
        val pieces = Channel<String>(Channel.UNLIMITED)
        val finished = CompletableDeferred<Unit>()
        sendMessageStream(contents, object : MessageCallback {
            override fun onMessage(message: Message) {
                pieces.trySend(message.toString())
            }

            override fun onDone() {
                pieces.close()
                finished.complete(Unit)
            }

            override fun onError(throwable: Throwable) {
                pieces.close(throwable)
                finished.complete(Unit)
            }
        })
        try {
            for (piece in pieces) onPiece(piece)
        } finally {
            if (!finished.isCompleted) {
                // Closing a conversation while native code still writes to it is a crash, so wait.
                cancelProcess()
                withContext(NonCancellable) { withTimeoutOrNull(CANCEL_TIMEOUT_MS) { finished.await() } }
            }
        }
    }

    /** Must be called with [engineLock] held. */
    private suspend fun ensureLoaded(): Engine {
        val current = settings.current()
        val wanted = Key(current.model, current.backend)
        loaded?.let { if (it.key == wanted) return it.engine }
        closeEngine()

        val file = fileFor(current.model)
        if (!file.exists()) {
            _status.value = ModelStatus.NotLoaded
            refreshInstalled()
            throw ModelMissingException(current.model)
        }
        _status.value = ModelStatus.Loading(current.model)
        return withContext(Dispatchers.IO + NonCancellable) {
            try {
                val (engine, backend) = open(file, current.backend)
                loaded = Loaded(wanted, engine)
                _status.value = ModelStatus.Ready(current.model, backend)
                engine
            } catch (e: Exception) {
                Log.e(TAG, "Could not load ${file.name}", e)
                val message = (e as? GpuCrashedException)?.message
                    ?: "Couldn't load ${current.model.label}. The file may be incomplete."
                _status.value = ModelStatus.Error(message)
                throw IOException(message, e)
            }
        }
    }

    private fun open(file: File, preference: BackendPreference): Pair<Engine, String> {
        gpuUnproven = false
        val gpuCrashes = gpuAttemptCount() >= MAX_GPU_ATTEMPTS
        if (gpuCrashes && preference == BackendPreference.GPU) throw GpuCrashedException()
        if (preference != BackendPreference.CPU && !gpuCrashes) {
            countGpuAttempt()
            try {
                val engine = start(file, Backend.GPU())
                gpuAttempts.delete()
                gpuUnproven = true
                return engine to "GPU"
            } catch (e: Exception) {
                gpuAttempts.delete() // It failed politely, so it isn't the crash we guard against.
                if (preference == BackendPreference.GPU) throw e
                Log.w(TAG, "GPU unavailable, using CPU", e)
            }
        }
        return start(file, Backend.CPU()) to "CPU"
    }

    private fun countGpuAttempt() = gpuAttempts.writeText((gpuAttemptCount() + 1).toString())

    private class GpuCrashedException : IOException("The GPU stopped the app twice. Choose Auto or CPU under Run on.")

    private fun gpuAttemptCount() = runCatching { gpuAttempts.readText().trim().toInt() }.getOrDefault(0)

    private fun start(file: File, backend: Backend): Engine {
        val config = EngineConfig(
            modelPath = file.absolutePath,
            backend = backend,
            audioBackend = Backend.CPU(),
            maxNumTokens = CONTEXT_TOKENS,
            speculativeDecodingConfig = SPECULATIVE,
            cacheDir = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath,
        )
        val engine = Engine(config)
        try {
            engine.initialize()
        } catch (e: Exception) {
            runCatching { engine.close() }
            throw e
        }
        return engine
    }

    private fun closeEngine() {
        loaded?.let { runCatching { it.engine.close() } }
        loaded = null
    }

    // region Import

    /** Copies a model the user picked into app storage. Survives leaving the settings screen. */
    fun importModel(uri: Uri) {
        importJob?.cancel()
        importJob = scope.launch(Dispatchers.IO) {
            val (name, size) = describe(uri)
            val model = GemmaModel.fromFileName(name)
            if (model == null || !name.endsWith(".litertlm")) {
                _importState.value = ImportState.Failed("Pick a gemma-4-E2B-it or gemma-4-E4B-it .litertlm file.")
                return@launch
            }
            // Left behind if the app was closed during an earlier import.
            modelsDir.listFiles { file -> file.name.endsWith(".part") }?.forEach { it.delete() }
            if (size > modelsDir.usableSpace) {
                _importState.value = ImportState.Failed("Not enough free storage for ${model.label}.")
                return@launch
            }
            val partial = File(modelsDir, "${model.fileName}.part")
            try {
                _importState.value = ImportState.Copying(model, 0f)
                copy(uri, partial, model, size)
                // Release the old file first if it's the one in use.
                unload()
                if (!partial.renameTo(fileFor(model))) throw IOException("rename failed")
                settings.setModel(model)
                _importState.value = ImportState.Idle
                warmUp()
            } catch (e: CancellationException) {
                partial.delete()
                _importState.value = ImportState.Idle
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Import failed", e)
                partial.delete()
                _importState.value = ImportState.Failed("The copy didn't finish. Try again.")
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    suspend fun delete(model: GemmaModel) {
        engineLock.withLock {
            if (loaded?.key?.model == model) {
                closeEngine()
                _status.value = ModelStatus.NotLoaded
            }
            withContext(Dispatchers.IO) { fileFor(model).delete() }
        }
        refreshInstalled()
    }

    private suspend fun copy(uri: Uri, target: File, model: GemmaModel, size: Long) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't open $uri")
        input.use { source ->
            target.outputStream().use { sink ->
                val buffer = ByteArray(1 shl 20)
                var copied = 0L
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val read = source.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    copied += read
                    if (size > 0) _importState.value = ImportState.Copying(model, copied.toFloat() / size)
                }
                if (size > 0 && copied != size) throw IOException("Copied $copied of $size bytes")
            }
        }
    }

    private fun describe(uri: Uri): Pair<String, Long> {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameColumn >= 0) cursor.getString(nameColumn).orEmpty() else ""
                val size = if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) cursor.getLong(sizeColumn) else -1L
                return name to size
            }
        }
        return uri.lastPathSegment.orEmpty() to -1L
    }

    // endregion

    private companion object {
        const val TAG = "ModelManager"
        const val MODELS_DIR = "models"
        const val MIN_MODEL_BYTES = 100_000_000L
        const val CONTEXT_TOKENS = 4096
        const val CANCEL_TIMEOUT_MS = 5_000L
        const val MAX_GPU_ATTEMPTS = 2

        /** Gemma's small helper guesses several words ahead and Gemma checks them: same text, sooner. */
        val SPECULATIVE = SpeculativeDecodingConfig(SpeculativeDecodingMode.ON)
    }
}
