package com.mumble.app.llm

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mumble.app.data.SettingsRepository
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in Gemini access with the user's own key. Only ever sent text, never audio. */
class GeminiClient(
    private val context: Context,
    private val settings: SettingsRepository,
) : TextGenerator {

    fun isOnline(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override fun generate(request: LlmRequest): Flow<String> = flow {
        require(request.audioWav == null) { "Audio never leaves the device" }
        val key = settings.apiKey() ?: throw IOException("Add a Gemini API key in Settings.")
        val model = settings.current().cloudModel
        val connection = URL("$BASE_URL/$model:streamGenerateContent?alt=sse").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("x-goog-api-key", key)
            connection.outputStream.use { it.write(body(request).toByteArray()) }

            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException(errorMessage(connection, model))
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (line.startsWith("data:")) textOf(line.removePrefix("data:").trim())?.let { emit(it) }
                }
            }
        } finally {
            connection.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    private fun body(request: LlmRequest): String {
        fun parts(text: String) = JSONArray().put(JSONObject().put("text", text))
        val turns = JSONArray()
        fun turn(role: String, text: String) = turns.put(JSONObject().put("role", role).put("parts", parts(text)))
        request.examples.forEach { (user, model) ->
            turn("user", user)
            turn("model", model)
        }
        turn("user", request.user)
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", parts(request.system)))
            .put("contents", turns)
            .put("generationConfig", JSONObject().put("temperature", request.temperature))
            .toString()
    }

    private fun textOf(json: String): String? {
        val parts = JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        return (0 until parts.length())
            .map { parts.getJSONObject(it) }
            .filterNot { it.optBoolean("thought") }
            .joinToString("") { it.optString("text") }
            .ifEmpty { null }
    }

    private fun errorMessage(connection: HttpURLConnection, model: String) = when (val code = connection.responseCode) {
        400, 401, 403 -> "Gemini rejected the API key."
        404 -> "Gemini doesn't know the model \"$model\"."
        429 -> "Gemini's rate limit was reached."
        else -> "Gemini returned an error ($code)."
    }

    private companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
    }
}
