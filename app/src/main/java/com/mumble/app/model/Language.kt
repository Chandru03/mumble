package com.mumble.app.model

enum class Language(val code: String, val label: String, val nativeName: String) {
    AUTO("auto", "Auto-detect", "Auto-detect"),
    ENGLISH("en", "English", "English"),
    LITHUANIAN("lt", "Lithuanian", "Lietuvių");

    companion object {
        fun fromCode(code: String?): Language? {
            val primary = code?.substringBefore('-')?.lowercase() ?: return null
            return entries.firstOrNull { it.code == primary }
        }
    }
}
