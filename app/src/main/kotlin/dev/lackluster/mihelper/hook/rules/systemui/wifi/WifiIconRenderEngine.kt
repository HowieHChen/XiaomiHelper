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
import dev.lackluster.mihelper.data.preference.Preferences
import dev.lackluster.mihelper.hook.utils.RemotePreferences.get
import dev.lackluster.mihelper.utils.MLog
import dev.lackluster.mihelper.utils.StackedMobileIconUtils
import kotlin.math.max
import kotlin.math.roundToInt

object WifiIconRenderEngine {
    private data class CacheKey(val filledSegments: Int, val isRtl: Boolean)

    private const val TAG = "WifiIconRenderEngine"

    private val pictures = HashMap<String, Picture>()
    private val finalIcons = LruCache<CacheKey, Icon>(10)

    @Volatile
    private var isBound = false

    @Volatile
    private var customWifiConfig: CustomWifiConfig = CustomWifiConfig.Default
    @Volatile
    var customSvgPath: String = ""
    private var segmentCount = 0
    private var currentDpi = -1
    private var currentDensity = 1f
    private var iconHeightResId = 0
    private var iconHeightPx = 0

    fun bind(context: Context, iconHeightRes: Int) {
        iconHeightResId = iconHeightRes
        ensureEnvironment(context)
        isBound = true
    }

    fun unBind() {
        synchronized(this) {
            pictures.clear()
            finalIcons.evictAll()
        }
        isBound = false
    }

    fun getIcon(context: Context, rawLevel: Int): Icon? {
        if (!isBound) return null
        val config = customWifiConfig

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

        val bitmap = createBitmap(contentWidth + paddingLeft + paddingRight, iconHeightPx, Bitmap.Config.ALPHA_8)
        Canvas(bitmap).apply {
            translate(paddingLeft.toFloat(), (iconHeightPx - contentHeight) / 2f)
            scale(contentWidth.toFloat() / picture.width, contentHeight.toFloat() / picture.height)
            drawPicture(picture)
        }
        return Icon.createWithBitmap(bitmap).also { finalIcons.put(key, it) }
    }

    fun ensureConfig(context: Context, config: CustomWifiConfig) {
        if (config == customWifiConfig) return
        synchronized(this) {
            pictures.clear()
            finalIcons.evictAll()

            customWifiConfig = config

            val moduleContext = try {
                context.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY)
            } catch (e: Exception) {
                MLog.e(TAG, e) { "Error occurred while retrieving built-in svg resources" }
                null
            }
            fun getAssetSvg(assetPath: String): String {
                if (moduleContext == null) return ""
                return runCatching {
                    moduleContext.assets.open(assetPath).bufferedReader().use { it.readText() }
                }.getOrDefault("")
            }
            val wifiSVGString = when (Preferences.SystemUI.StatusBar.CustomWifi.SIGNAL_SVG_STYLE.get()) {
                0 -> getAssetSvg(Constants.ASSETS_SVG_WIFI_HYPER_OS_3)
                1 -> getAssetSvg(Constants.ASSETS_SVG_WIFI_IOS_26)
                3 -> getAssetSvg(Constants.ASSETS_SVG_WIFI_IOS_27)
                4 -> getAssetSvg(Constants.ASSETS_SVG_WIFI_HYPER_OS_2)
                else -> customSvgPath.takeIf { it.isNotBlank() } ?: getAssetSvg(Constants.ASSETS_SVG_WIFI_HYPER_OS_3)
            }

            segmentCount = StackedMobileIconUtils.generateWifiSignalPictures(wifiSVGString, pictures, config.alphaFg, config.alphaBg) ?: return
        }
    }

    private fun ensureEnvironment(context: Context, force: Boolean = false) {
        val newDpi = context.resources.displayMetrics.densityDpi
        if (force || newDpi != currentDpi) {
            // DPI 变了（比如用户在系统设置里改了显示大小），立刻清空光栅缓存！
            finalIcons.evictAll() // L3 清理

            currentDpi = newDpi
            currentDensity = context.resources.displayMetrics.density
            if (iconHeightResId != 0) {
                // 只有在这里才去查 Resource 表！性能大幅提升！
                iconHeightPx = context.resources.getDimensionPixelSize(iconHeightResId)
            }
        }
    }
}
