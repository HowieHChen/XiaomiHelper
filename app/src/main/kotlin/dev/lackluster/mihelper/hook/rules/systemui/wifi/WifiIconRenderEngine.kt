package dev.lackluster.mihelper.hook.rules.systemui.wifi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.graphics.drawable.Icon
import android.util.LruCache
import android.view.View
import androidx.core.graphics.createBitmap
import dev.lackluster.mihelper.BuildConfig
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.utils.StackedMobileIconUtils
import kotlin.math.max
import kotlin.math.roundToInt

internal class WifiIconRenderEngine private constructor(
    val config: CustomWifiConfig,
    private val iconHeightResId: Int,
    private val pictures: Map<String, Picture>,
    private val segmentCount: Int,
) {
    private data class CacheKey(val filledSegments: Int, val isRtl: Boolean)

    companion object {
        // 后台构建独立的 SVG 素材，主线程接收成功结果后才开始绘制。
        fun prepare(
            context: Context,
            iconHeightResId: Int,
            config: CustomWifiConfig,
            customSvg: String?,
        ): WifiIconRenderEngine {
            val assets by lazy {
                context.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY).assets
            }
            val defaultAsset = Constants.ASSETS_SVG_WIFI_HYPER_OS_3
            val assetPath = when (config.style) {
                1 -> Constants.ASSETS_SVG_WIFI_IOS_26
                3 -> Constants.ASSETS_SVG_WIFI_IOS_27
                4 -> Constants.ASSETS_SVG_WIFI_HYPER_OS_2
                else -> defaultAsset
            }
            fun loadAsset(path: String): String =
                assets.open(path).bufferedReader().use { it.readText() }

            val selectedCustomSvg = customSvg?.takeIf { config.style == 2 && it.isNotBlank() }
            val svg = selectedCustomSvg ?: loadAsset(assetPath)
            val pictures = HashMap<String, Picture>()
            var segmentCount = StackedMobileIconUtils.generateWifiSignalPictures(svg, pictures, config.alphaFg, config.alphaBg)
            if (segmentCount == null && (selectedCustomSvg != null || assetPath != defaultAsset)) {
                pictures.clear()
                segmentCount = StackedMobileIconUtils.generateWifiSignalPictures(
                    loadAsset(defaultAsset), pictures, config.alphaFg, config.alphaBg
                )
            }
            checkNotNull(segmentCount) { "Failed to prepare Wi-Fi signal SVG" }
            return WifiIconRenderEngine(config, iconHeightResId, pictures, segmentCount)
        }
    }

    private val finalIcons = LruCache<CacheKey, Icon>(10)
    private var currentDpi = -1
    private var currentDensity = 1f
    private var iconHeightPx = 0

    // 普通停用只清理成品 Icon，保留已经准备好的 SVG Picture。
    fun clearRasterCache() {
        finalIcons.evictAll()
    }

    // 主线程按 controller 当前资源取图。显示尺寸变化在下一次取图时生效。
    fun getIcon(context: Context, rawLevel: Int): Icon? {
        ensureEnvironment(context)
        val filled = StackedMobileIconUtils.remapWifiSignalLevel(rawLevel, segmentCount)
        val isRtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val key = CacheKey(filled, isRtl)
        finalIcons.get(key)?.let { return it }

        val picture = pictures[filled.toString()] ?: return null
        if (iconHeightPx <= 0 || picture.height <= 0 || picture.width <= 0) return null

        val contentHeight = max(1, (iconHeightPx * config.scale).roundToInt())
        val contentWidth = max(1, (contentHeight * picture.width.toFloat() / picture.height).roundToInt())

        val paddingStart = (config.paddingStart * currentDensity).roundToInt()
        val paddingEnd = (config.paddingEnd * currentDensity).roundToInt()
        val paddingLeft = if (isRtl) paddingEnd else paddingStart
        val paddingRight = if (isRtl) paddingStart else paddingEnd

        val slotWidth = if (config.widthDp > 0f) {
            (config.widthDp * currentDensity).roundToInt().coerceAtLeast(1)
        } else contentWidth
        val bitmap = createBitmap(slotWidth + paddingLeft + paddingRight, iconHeightPx, Bitmap.Config.ALPHA_8)
        Canvas(bitmap).apply {
            if (config.widthDp > 0f) {
                clipRect(paddingLeft, 0, paddingLeft + slotWidth, iconHeightPx)
            }
            translate(paddingLeft + (slotWidth - contentWidth) / 2f, (iconHeightPx - contentHeight) / 2f)
            scale(contentWidth.toFloat() / picture.width, contentHeight.toFloat() / picture.height)
            drawPicture(picture)
        }
        return Icon.createWithBitmap(bitmap).also { finalIcons.put(key, it) }
    }

    private fun ensureEnvironment(context: Context) {
        val metrics = context.resources.displayMetrics
        val height = if (iconHeightResId != 0) context.resources.getDimensionPixelSize(iconHeightResId) else 0
        if (metrics.densityDpi == currentDpi && metrics.density == currentDensity && height == iconHeightPx) return

        clearRasterCache()
        currentDpi = metrics.densityDpi
        currentDensity = metrics.density
        iconHeightPx = height
    }
}
