package dev.lackluster.mihelper.data.model

data class PaddingValues(
    val start: Float = 0f,
    val top: Float = 0f,
    val end: Float = 0f,
    val bottom: Float = 0f,
) {
    constructor(all: Float): this(all, all, all, all)
}

data class PaddingConfig(
    val enabled: Boolean,
    val value: PaddingValues,
    val default: PaddingValues,
) {
    val effectiveValue: PaddingValues = value.takeIf { enabled } ?: default
}