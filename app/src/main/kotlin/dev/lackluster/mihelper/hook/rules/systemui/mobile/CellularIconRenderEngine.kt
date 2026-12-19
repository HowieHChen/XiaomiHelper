package dev.lackluster.mihelper.hook.rules.systemui.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.ParcelFileDescriptor
import android.text.TextPaint
import android.util.LruCache
import android.view.View
import androidx.core.graphics.createBitmap
import dev.lackluster.mihelper.BuildConfig
import dev.lackluster.mihelper.data.Constants
import dev.lackluster.mihelper.data.Constants.VARIABLE_FONT_DEFAULT_PATH
import dev.lackluster.mihelper.utils.MLog
import dev.lackluster.mihelper.utils.StackedMobileIconUtils
import dev.lackluster.mihelper.utils.SystemProperties
import kotlin.collections.set
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class CellularIconRenderEngine private constructor(
    val config: StackedMobileConfig.Render,
    private val statusBarHeightResId: Int,
) {
    private data class FinalIconCacheKey(
        val state: CellularIconState,
        val isRtl: Boolean,
    )

    companion object {
        private const val TAG = "CellularIconRenderEngine"

        // 后台只准备新实例的字体、SVG 和文字锚点，交给主线程后再生成位图和 Icon。
        fun prepare(
            context: Context,
            iconHeightResId: Int,
            config: StackedMobileConfig.Render,
            remoteFontFd: ParcelFileDescriptor?,
            customSingleSvg: String?,
            customStackedSvg: String?,
        ): CellularIconRenderEngine {
            val engine = CellularIconRenderEngine(config, iconHeightResId)
            engine.initTypefaces(context, remoteFontFd)
            check(engine.initVectorPictures(context, customSingleSvg, customStackedSvg)) {
                "Failed to prepare mobile signal SVGs"
            }
            return engine
        }
    }

    private var typefaceStandaloneTypeNormal = Typeface.DEFAULT_BOLD
    private var typefaceStandaloneTypeCondensed = Typeface.DEFAULT_BOLD
    private var typefaceSmallTypeNormal = Typeface.DEFAULT_BOLD
    private var typefaceSmallTypeCondensed = Typeface.DEFAULT_BOLD

    private val isStandaloneTypeAutoSpecialOpt = config.typeFontMode == 2 || config.typeFontMode == 3

    // L1: 矢量层，不受分辨率影响，永久缓存 (占用内存极小)
    private val vectorCache = HashMap<String, Picture>(42)

    // L2: 光栅化层，受分辨率影响
    private val signalBitmapCache = HashMap<String, Bitmap>(42)
    private val smallTypeBitmapCache = HashMap<String, Bitmap>(16)
    private val standaloneTypeIconCache = HashMap<String, Icon>(16)

    // L3: 终极成品库
    // Key 为完美的图纸对象，Value 为组合好的 Icon。容量设为 30 足以应付高频状态切换
    private val finalIconCache = LruCache<FinalIconCacheKey, Icon>(30)

    private var singleTypeCenterPercent: PointF? = null
    private var stackedTypeCenterPercent: PointF? = null
    // 记录生成当前 L2 缓存时的系统 DPI
    private var currentDpi = -1
    private var currentDensity = 3.0f
    private var currentIconHeightPx = 20

    // 释放位图和成品缓存，保留可复用的 SVG Picture 和字体。
    fun clearRasterCaches() {
        signalBitmapCache.clear()
        smallTypeBitmapCache.clear()
        standaloneTypeIconCache.clear()
        finalIconCache.evictAll()
    }

    private fun ensureEnvironment(context: Context) {
        val metrics = context.resources.displayMetrics
        val iconHeight = if (statusBarHeightResId != 0) {
            context.resources.getDimensionPixelSize(statusBarHeightResId)
        } else {
            20
        }
        if (metrics.densityDpi == currentDpi && metrics.density == currentDensity && iconHeight == currentIconHeightPx) return

        clearRasterCaches()
        currentDpi = metrics.densityDpi
        currentDensity = metrics.density
        currentIconHeightPx = iconHeight
    }

    private fun initTypefaces(context: Context, remoteFontFd: ParcelFileDescriptor?) {
        var fallbackToDefaultFont = false
        if (config.typeFontMode == 1) {
            try {
                if (remoteFontFd != null) {
                    typefaceStandaloneTypeNormal = Typeface.Builder(remoteFontFd.fileDescriptor)
                        .setFontVariationSettings("'wght' ${config.standaloneTypeFontWeight}")
                        .build()
                    typefaceSmallTypeNormal = Typeface.Builder(remoteFontFd.fileDescriptor)
                        .setFontVariationSettings("'wght' ${config.smallTypeFontWeight}")
                        .build()
                } else {
                    val defaultPath = SystemProperties.get("ro.miui.ui.font.mi_font_path", VARIABLE_FONT_DEFAULT_PATH)
                    typefaceStandaloneTypeNormal = Typeface.Builder(defaultPath)
                        .setFontVariationSettings("'wght' ${config.standaloneTypeFontWeight}")
                        .build()
                    typefaceSmallTypeNormal = Typeface.Builder(defaultPath)
                        .setFontVariationSettings("'wght' ${config.smallTypeFontWeight}")
                        .build()
                }
            } catch (t: Throwable) {
                fallbackToDefaultFont = true
                MLog.e(TAG, t) { "Error parsing font from RemoteFile" }
            }
        } else if (config.typeFontMode != 0) {
            try {
                val moduleContext = context.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY)
                val fontFileName = if (config.typeFontMode == 2) Constants.ASSETS_VF_MI_SANS_CONDENSED else Constants.ASSETS_VF_SF_PRO
                typefaceStandaloneTypeNormal = Typeface.Builder(moduleContext.assets, fontFileName)
                    .setFontVariationSettings("'wght' ${config.standaloneTypeFontWeight}, 'wdth' 100")
                    .build()
                typefaceStandaloneTypeCondensed = Typeface.Builder(moduleContext.assets, fontFileName)
                    .setFontVariationSettings("'wght' ${config.standaloneTypeFontWeight}, 'wdth' ${config.typeWidthCondensed}")
                    .build()
                typefaceSmallTypeNormal = Typeface.Builder(moduleContext.assets, fontFileName)
                    .setFontVariationSettings("'wght' ${config.smallTypeFontWeight}, 'wdth' 100")
                    .build()
                typefaceSmallTypeCondensed = Typeface.Builder(moduleContext.assets, fontFileName)
                    .setFontVariationSettings("'wght' ${config.smallTypeFontWeight}, 'wdth' ${config.typeWidthCondensed}")
                    .build()
            } catch (t: Throwable) {
                fallbackToDefaultFont = true
                MLog.e(TAG, t) { "Error occurred while retrieving built-in font resources" }
            }
        }
        if (fallbackToDefaultFont) {
            typefaceStandaloneTypeNormal = Typeface.DEFAULT_BOLD
            typefaceSmallTypeNormal = Typeface.DEFAULT_BOLD
            typefaceStandaloneTypeCondensed = Typeface.DEFAULT_BOLD
            typefaceSmallTypeCondensed = Typeface.DEFAULT_BOLD
        }
    }

    private fun initVectorPictures(
        context: Context,
        customSingleSvg: String?,
        customStackedSvg: String?
    ): Boolean {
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

        val singleMobileSVGString = when (config.singleSvgStyle) {
            0 -> getAssetSvg(Constants.ASSETS_SVG_SIGNAL_HYPER_OS_3_SINGLE)
            1 -> getAssetSvg(Constants.ASSETS_SVG_SIGNAL_IOS_26_SINGLE)
            3 -> getAssetSvg(Constants.ASSETS_SVG_SIGNAL_IOS_27_SINGLE)
            else -> customSingleSvg?.takeIf { it.isNotBlank() } ?: getAssetSvg(Constants.ASSETS_SVG_SIGNAL_HYPER_OS_3_SINGLE)
        }

        val stackedMobileSVGString = when (config.stackedSvgStyle) {
            0 -> getAssetSvg(Constants.ASSETS_SVG_SIGNAL_HYPER_OS_3_STACKED)
            1 -> getAssetSvg(Constants.ASSETS_SVG_SIGNAL_IOS_26_STACKED)
            3 -> getAssetSvg(Constants.ASSETS_SVG_SIGNAL_IOS_27_STACKED)
            else -> customStackedSvg?.takeIf { it.isNotBlank() } ?: getAssetSvg(Constants.ASSETS_SVG_SIGNAL_HYPER_OS_3_STACKED)
        }

        fun loadPictures(
            svg: String,
            fallbackAsset: String,
            generate: (String, MutableMap<String, Picture>, Float, Float, Float) -> Boolean,
        ): String? {
            if (generate(svg, vectorCache, config.signalAlphaFg, config.signalAlphaBg, config.signalAlphaError)) {
                return svg
            }
            val fallback = getAssetSvg(fallbackAsset)
            return fallback.takeIf {
                it != svg && generate(it, vectorCache, config.signalAlphaFg, config.signalAlphaBg, config.signalAlphaError)
            }
        }

        val single = loadPictures(
            singleMobileSVGString, Constants.ASSETS_SVG_SIGNAL_HYPER_OS_3_SINGLE,
            StackedMobileIconUtils::generateSingleSignalPictures,
        ) ?: return false
        val stacked = loadPictures(
            stackedMobileSVGString, Constants.ASSETS_SVG_SIGNAL_HYPER_OS_3_STACKED,
            StackedMobileIconUtils::generateStackedSignalPictures,
        ) ?: return false
        singleTypeCenterPercent = StackedMobileIconUtils.extractTypeContainerBounds(single)
        stackedTypeCenterPercent = StackedMobileIconUtils.extractTypeContainerBounds(stacked)
        return true
    }

    // 主线程在取图时用当前 controller 的资源校验尺寸和布局方向。
    fun getIcon(context: Context, state: CellularIconState): Icon? {
        ensureEnvironment(context)
        val isRtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val cacheKey = FinalIconCacheKey(state, isRtl)

        // 1. 尝试从 L3 成品库光速下班
        finalIconCache.get(cacheKey)?.let { return it }

        // 2. 没命中？启动流水线合成
        val finalIcon = when (state) {
            is CellularIconState.None -> null
            is CellularIconState.SingleSignal -> renderSingle(state, isRtl)
            is CellularIconState.StackedSignal -> renderStacked(state, isRtl)
            is CellularIconState.StandaloneNetType -> renderStandalone(state, isRtl)
        }

        // 3. 产出物存入 L3 并返回
        finalIcon?.let { finalIconCache.put(cacheKey, it) }
        return finalIcon
    }

    private fun renderSingle(state: CellularIconState.SingleSignal, isRtl: Boolean): Icon? {
        val signalKey = state.level.toString()
        val signalBitmap = getL2SignalBitmap(signalKey) ?: return null
        val finalBitmap = composeSignalAndType(
            signalBitmap, state.netType, singleTypeCenterPercent, isRtl, config.singleSignalWidthDp
        )
        return Icon.createWithBitmap(finalBitmap)
    }

    private fun renderStacked(state: CellularIconState.StackedSignal, isRtl: Boolean): Icon? {
        val signalKey = "${state.sim1Level}_${state.sim2Level}"
        val signalBitmap = getL2SignalBitmap(signalKey) ?: return null
        val finalBitmap = composeSignalAndType(
            signalBitmap, state.netType, stackedTypeCenterPercent, isRtl, config.stackedSignalWidthDp
        )
        return Icon.createWithBitmap(finalBitmap)
    }

    private fun renderStandalone(state: CellularIconState.StandaloneNetType, isRtl: Boolean): Icon? {
        val type = state.netType
        val cacheKey = "$type@$isRtl"

        standaloneTypeIconCache[cacheKey]?.let { return it }
        if (currentIconHeightPx <= 0) return null

        val density = currentDensity
        val isCondensed = isStandaloneTypeAutoSpecialOpt && type.length > 2
        val targetTypeface = if (isCondensed) typefaceStandaloneTypeCondensed else typefaceStandaloneTypeNormal
        val targetLetterSpacing = if (isCondensed) 0.02f else 0f // 压缩字体给 2% (0.02f) 的呼吸空间，Normal 保持 0% (0f)
        val isSpecialOpt = isStandaloneTypeAutoSpecialOpt && (type in listOf("4G+", "5G+", "5GA"))

        val baseTextSize = config.standaloneTypeSizeDp * density
        val subTextSize = baseTextSize * 0.7f

        // 4. 配置抗锯齿文本画笔 (TextPaint)
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE // 必须是纯白，供系统层进行深浅色 Tint
            textAlign = Paint.Align.LEFT
            textSize = baseTextSize
            typeface = targetTypeface
            letterSpacing = targetLetterSpacing
        }

        // 5. 测量排版尺寸
        var mainText = type
        var subText = ""
        var mainWidth = 0.0f
        val textWidth: Float
        var tailSpacePx: Float

        if (isSpecialOpt) {
            // 拆分字符串："4G" / "5G" 作为主体，"+" / "A" 作为角标
            mainText = type.take(2)
            subText = type.substring(2)
            // 测量主文本宽度
            textPaint.textSize = baseTextSize
            mainWidth = textPaint.measureText(mainText)
            // 测量角标文本宽度
            textPaint.textSize = subTextSize
            val subWidth = textPaint.measureText(subText)
            // 总宽度是两者之和
            textWidth = mainWidth + subWidth
            tailSpacePx = subTextSize * targetLetterSpacing
            // 【重要】：测完必须把字体大小恢复到 base，为了后面准确计算统一的 baseline
            textPaint.textSize = baseTextSize
        } else {
            textWidth = textPaint.measureText(type)
            tailSpacePx = baseTextSize * targetLetterSpacing
        }

        val exactVisualTextWidth = textWidth - tailSpacePx
        val paddingStartPx = config.standaloneTypePaddingStartDp * density
        val paddingEndPx = config.standaloneTypePaddingEndDp * density
        val actualPaddingLeftPx = if (isRtl) paddingEndPx else paddingStartPx
        val actualPaddingRightPx = if (isRtl) paddingStartPx else paddingEndPx

        // 文本的实际物理高度 (从最高点到底部下沉点)
        val fontMetrics = textPaint.fontMetrics

        val fixed = config.standaloneTypeWidthDp > 0f
        val slotWidth = if (fixed) {
            (config.standaloneTypeWidthDp * density).roundToInt().coerceAtLeast(1).toFloat()
        } else exactVisualTextWidth
        // Preserve fractional padding and truncation in automatic mode.
        val left = if (fixed) actualPaddingLeftPx.roundToInt().toFloat() else actualPaddingLeftPx
        val right = if (fixed) actualPaddingRightPx.roundToInt().toFloat() else actualPaddingRightPx
        val bitmapWidth = (slotWidth + left + right).toInt()
        val bitmapHeight = currentIconHeightPx

        if (bitmapWidth <= 0 || bitmapHeight <= 0) return null

        // 6. 创建透明底色的 Bitmap
        val bitmap = createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bitmap)

        // 7. 计算完美的几何中心与垂直居中基线
        if (fixed) canvas.clipRect(left, 0f, left + slotWidth, bitmapHeight.toFloat())
        val startX = left + (slotWidth - exactVisualTextWidth) / 2f
        val verticalOffsetPx = config.standaloneTypeVerticalOffsetDp * density
        val centerY = (bitmapHeight / 2f) + verticalOffsetPx
        // Baseline 公式：中心点 Y 减去 (上浮与下沉的平均偏差)
        val baselineY = centerY - (fontMetrics.descent + fontMetrics.ascent) / 2f

        // 8. 绘制文本
        if (isSpecialOpt) {
            // 第一步：用基础字号画主文本
            textPaint.textSize = baseTextSize
            canvas.drawText(mainText, startX, baselineY, textPaint)
            // 第二步：缩小字号，画角标 ("+", "A")
            textPaint.textSize = subTextSize
            // 巧用系统特性：共用同一个 baselineY，所以 "G" 和 "+" 的底部天生平齐！
            // X 坐标为主文本起笔点 + 主文本宽度
            canvas.drawText(subText, startX + mainWidth, baselineY, textPaint)
        } else {
            // 普通场景：直接画完整文本
            canvas.drawText(type, startX, baselineY, textPaint)
        }

        // 9. 包装并缓存
        val icon = Icon.createWithBitmap(bitmap)
        standaloneTypeIconCache[cacheKey] = icon

        return icon
    }

    private fun composeSignalAndType(
        signalBitmap: Bitmap,
        netType: String,
        centerPercent: PointF?,
        isRtl: Boolean,
        widthDp: Float,
    ): Bitmap {
        val contentBitmap = composeSignalAndTypeContent(signalBitmap, netType, centerPercent)
        val paddingStartPx = (config.signalPaddingStartDp * currentDensity).roundToInt()
        val paddingEndPx = (config.signalPaddingEndDp * currentDensity).roundToInt()
        val paddingLeftPx = if (isRtl) paddingEndPx else paddingStartPx
        val paddingRightPx = if (isRtl) paddingStartPx else paddingEndPx
        val bitmapHeight = currentIconHeightPx
        val slotWidth = if (widthDp > 0f) {
            (widthDp * currentDensity).roundToInt().coerceAtLeast(1)
        } else contentBitmap.width
        val bitmapWidth = slotWidth + paddingLeftPx + paddingRightPx
        if (bitmapHeight <= 0 || bitmapWidth <= 0) return contentBitmap

        return createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ALPHA_8).also { bitmap ->
            val canvas = Canvas(bitmap)
            if (widthDp > 0f) {
                canvas.clipRect(paddingLeftPx, 0, paddingLeftPx + slotWidth, bitmapHeight)
            }
            canvas.drawBitmap(
                contentBitmap,
                paddingLeftPx + (slotWidth - contentBitmap.width) / 2f,
                (bitmapHeight - contentBitmap.height) / 2f,
                null
            )
        }
    }

    private fun composeSignalAndTypeContent(
        signalBitmap: Bitmap,
        netType: String,
        centerPercent: PointF?
    ): Bitmap {
        if (netType.isEmpty() || centerPercent == null) {
            return signalBitmap
        }

        val textBitmap = getL2SmallTypeBitmap(netType) ?: return signalBitmap

        // 1. 计算锚点在信号底图上的物理坐标
        val anchorX = signalBitmap.width * centerPercent.x
        val anchorY = signalBitmap.height * centerPercent.y

        // 2. 计算文本如果以锚点居中，它的上下左右边界在哪里
        // 注意：这里的边界坐标可能是负数（超出了左/上），也可能大于底图宽高（超出了右/下）
        val textLeft = anchorX - (textBitmap.width / 2f)
        val textRight = anchorX + (textBitmap.width / 2f)
        val textTop = anchorY - (textBitmap.height / 2f)

        // 3. 🌟 计算极值，得出最终的超级包围盒 (Bounding Box)
        // 信号底图的边界固定是 (0, 0, width, height)
        val minX = min(0f, textLeft)
        val maxX = max(signalBitmap.width.toFloat(), textRight)

        // 4. 根据极值，推算出新画布的绝对宽高 (向上取整防精度丢失导致边缘一像素被裁)
        val newWidth = ceil(maxX - minX).toInt()
        val newHeight = signalBitmap.height

        // 5. 创建能容纳万物的扩展画布
        val compositeBitmap = createBitmap(newWidth, newHeight, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(compositeBitmap)

        // 6. 🌟 计算画布偏移量 (Canvas Offset)
        // 因为 Canvas 的原点永远是 (0,0)。如果 minX 是 -10，说明文本往左突出了 10px。
        // 我们必须把整个世界往右推 10px，所以 offsetX = -minX (即 +10)
        val offsetX = -minX

        // 7. 画上底图 (加上偏移量)
        canvas.drawBitmap(signalBitmap, offsetX, 0f, null)

        // 8. 画上文本 (文本原本的起笔点 + 偏移量)
        canvas.drawBitmap(textBitmap, textLeft + offsetX, textTop, null)

        return compositeBitmap
    }

    private fun getL2SignalBitmap(key: String): Bitmap? {
        val cacheKey = "$key@${config.signalScale}"
        signalBitmapCache[cacheKey]?.let { return it }
        val picture = vectorCache[key] ?: return null
        if (currentIconHeightPx <= 0 || picture.width <= 0 || picture.height <= 0) return null

        val targetHeightPx = max(1, (currentIconHeightPx * config.signalScale).roundToInt())
        val targetWidthPx = max(1, (targetHeightPx * (picture.width.toFloat() / picture.height.toFloat())).roundToInt())

        val bitmap = createBitmap(targetWidthPx, targetHeightPx, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bitmap)
        canvas.scale(targetWidthPx.toFloat() / picture.width.toFloat(), targetHeightPx.toFloat() / picture.height.toFloat())
        canvas.drawPicture(picture)

        signalBitmapCache[cacheKey] = bitmap
        return bitmap
    }

    private fun getL2SmallTypeBitmap(text: String): Bitmap? {
        val cacheKey = "$text@${config.signalScale}"
        smallTypeBitmapCache[cacheKey]?.let { return it }

        // 简单的文字绘制，无需外边距，因为我们要通过中心对齐把它嵌进去
        val density = currentDensity
        val textSizePx = config.smallTypeSizeDp * density * config.signalScale
        val isCondensed = isStandaloneTypeAutoSpecialOpt && text.length > 2
        val targetTypeface = if (isCondensed) typefaceSmallTypeCondensed else typefaceSmallTypeNormal
//        val targetLetterSpacing = if (isCondensed) 0.02f else 0f // 压缩字体给 2% (0.02f) 的呼吸空间，Normal 保持 0% (0f)

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE // 系统 Tint 必须是白底
            textSize = textSizePx
            typeface = targetTypeface
            textAlign = Paint.Align.LEFT
        }
        val textWidth = textPaint.measureText(text)
        val fontMetrics = textPaint.fontMetrics
        // 文本的实际绝对高度
        val textHeight = fontMetrics.descent - fontMetrics.ascent

        if (textWidth <= 0 || textHeight <= 0) return null

        val bitmap = createBitmap(textWidth.toInt() + 2, textHeight.toInt() + 2, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bitmap)
        // 把文字在自己的极小 Bitmap 里完美居中画出
        val startY = (bitmap.height / 2f) - ((fontMetrics.descent + fontMetrics.ascent) / 2f)
        canvas.drawText(text, 1f, startY, textPaint) // 1f 留出防裁切余量

        smallTypeBitmapCache[cacheKey] = bitmap
        return bitmap
    }
}
