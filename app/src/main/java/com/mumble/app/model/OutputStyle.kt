package com.mumble.app.model

/** How the cleaned text should read. [CLEAN] is the default; the others are one-tap rewrites. */
enum class OutputStyle(val label: String, val isRewrite: Boolean) {
    CLEAN("Clean", isRewrite = false),
    KEY_POINTS("Key points", isRewrite = true),
    FORMAL("Formal", isRewrite = true),
    SHORT("Short", isRewrite = true),
    LONG("Long", isRewrite = true),
}
