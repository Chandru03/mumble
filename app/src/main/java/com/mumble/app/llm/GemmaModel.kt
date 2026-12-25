package com.mumble.app.llm

enum class GemmaModel(val fileName: String, val label: String, val summary: String, val approxBytes: Long) {
    E2B("gemma-4-E2B-it.litertlm", "Gemma 4 E2B", "Fast. Best for everyday dictation.", 2_480_000_000L),
    E4B("gemma-4-E4B-it.litertlm", "Gemma 4 E4B", "Slower and larger. Better at long rewrites.", 3_490_000_000L);

    val downloadPage: String
        get() = "https://huggingface.co/litert-community/${fileName.removeSuffix(".litertlm")}-litert-lm"

    companion object {
        /** Gemma 3n files are also called E2B and E4B, so the generation has to match too. */
        fun fromFileName(name: String): GemmaModel? = when {
            !name.contains("gemma-4", ignoreCase = true) -> null
            name.contains("E4B", ignoreCase = true) -> E4B
            name.contains("E2B", ignoreCase = true) -> E2B
            else -> null
        }
    }
}

enum class BackendPreference(val label: String) { AUTO("Auto"), GPU("GPU"), CPU("CPU") }

sealed interface ModelStatus {
    data object NotLoaded : ModelStatus
    data class Loading(val model: GemmaModel) : ModelStatus
    data class Ready(val model: GemmaModel, val backend: String) : ModelStatus
    data class Error(val message: String) : ModelStatus
}

sealed interface ImportState {
    data object Idle : ImportState
    data class Copying(val model: GemmaModel, val progress: Float) : ImportState
    data class Failed(val message: String) : ImportState
}

class ModelMissingException(val model: GemmaModel) :
    Exception("${model.label} isn't on this phone yet. Add it in Settings.")
