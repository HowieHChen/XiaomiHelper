package dev.lackluster.mihelper.data.model

data class FontWeightConfig(
    val enabled: Boolean,
    val value: Int,
    val default: Int,
) {
    val effectiveValue: Int = value.takeIf { enabled && it in 1..1000 } ?: default
}

data class FontSizeConfig(
    val enabled: Boolean,
    val value: Float,
    val default: Float,
) {
    val effectiveValue: Float = value.takeIf { enabled && it > 0 } ?: default
}
