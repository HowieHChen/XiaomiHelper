package dev.lackluster.mihelper.hook.rules.personalassist

import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.core.view.doOnLayout
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.extension.makeAccessible
import dev.lackluster.mihelper.hook.base.BaseHooker
import dev.lackluster.mihelper.hook.utils.DexKit
import dev.lackluster.mihelper.hook.utils.e
import dev.lackluster.mihelper.hook.utils.toTyped
import dev.lackluster.mihelper.utils.MLog.w
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Field
import java.lang.reflect.Modifier

object CustomizePadding : BaseHooker() {
    private val clzCellConfig by lazy {
        DexKit.findClassWithCache("cell_config") {
            matcher {
                addUsingString("CellConfig", StringMatchType.Equals)
                addUsingString("sCellContentPadding", StringMatchType.StartsWith)
            }
        }
    }


    private val metInit by lazy {
        val cellConfig = clzCellConfig ?: return@lazy null
        DexKit.findMethodWithCache("cell_config_init") {
            matcher {
                declaredClass(cellConfig.className)
                modifiers = Modifier.STATIC
                returnType = "void"
                paramTypes("android.content.Context", "com.miui.personalassistant.device.DeviceAdapter")
                addUsingString("sCellContentPadding", StringMatchType.StartsWith)
            }
        }
    }

    private val cellSizeFields by lazy {
        val cellConfig = clzCellConfig ?: return@lazy emptySet()
        DexKit.findFieldsWithCache("cell_config_cell_size_fields") {
            matcher {
                declaredClass(cellConfig.className)
                type = "int"
                modifiers = Modifier.STATIC
                addWriteMethod {
                    declaredClass(cellConfig.className)
                    modifiers = Modifier.STATIC
                    returnType = "void"
                    paramTypes("android.content.Context", "com.miui.personalassistant.device.DeviceAdapter")
                    addUsingString("sCellContentPadding", StringMatchType.StartsWith)
                }
                addReadMethod(
                    "Lcom/miui/personalassistant/homepage/cell/view/CellLayout;->onMeasure(II)V"
                )
                addReadMethod(
                    "Lcom/miui/personalassistant/homepage/cell/view/CellLayout;->onSizeChanged(IIII)V"
                )
            }
        }
    }

    private val clzHeaderManager by lazy {
        DexKit.findClassWithCache("padding_header_base_manager") {
            matcher {
                addUsingString("setHeaderViewVisibleIfCan called", StringMatchType.Equals)
                addUsingString("CTA not grant", StringMatchType.Equals)
            }
        }
    }

    private val headerSizeMethods by lazy {
        val headerManager = clzHeaderManager ?: return@lazy emptySet()
        DexKit.findMethodsWithCache("padding_header_size_methods") {
            matcher {
                declaredClass { superClass(headerManager.className) }
                returnType = "void"
                paramTypes("int")
                addInvoke("Landroid/content/res/Resources;->getDimensionPixelSize(I)I")
                addInvoke("Landroid/view/View;->setPadding(IIII)V")
                addInvoke($$"Landroid/view/View;->setLayoutParams(Landroid/view/ViewGroup$LayoutParams;)V")
            }
        }
    }

    private val headerViewField by lazy {
        val headerManager = clzHeaderManager ?: return@lazy null
        DexKit.findFieldWithCache("padding_header_view_field") {
            matcher {
                declaredClass(headerManager.className)
                type = "android.view.View"
            }
        }
    }

    override fun onInit() {
        updateSelfState(true)
        metInit
        cellSizeFields
        headerSizeMethods
        headerViewField
    }

    override fun onStart() {
        if (cellSizeFields.size != 2) {
            w { "Expected two cell size fields, found ${cellSizeFields.size}; skipping hook" }
            return
        }
        val fields = cellSizeFields.map {
            it.getFieldInstance(classLoader).apply { makeAccessible() }
        }
        val metGetDisplayWidth = "com.miui.personalassistant.device.DeviceAdapter".toClassOrNull()?.resolve()?.firstMethodOrNull {
            name = "getDisplayWidth"
            parameters(Context::class)
        }?.toTyped<Int>()
        metInit?.getMethodInstance(classLoader)?.hook {
            val ori = proceed()
            val context = args[0] as? Context
            val deviceAdapter = args[1]
            if (context != null && deviceAdapter != null) {
                runCatching {
                    metGetDisplayWidth?.invoke(deviceAdapter, context)?.let { screenWidth ->
                        updateCellSize(context, screenWidth, fields)
                    }
                }.onFailure { error ->
                    e(error) { "Failed to update cell size" }
                }
            }
            result(ori)
        }
        hookHeaderSize(fields)
    }

    private fun hookHeaderSize(cellFields: List<Field>) {
        if (headerSizeMethods.size != 2) {
            w { "Expected search and time header size methods, found ${headerSizeMethods.size}; skipping header hooks" }
            return
        }
        val viewField = headerViewField?.getFieldInstance(classLoader)?.apply { makeAccessible() }
            ?: return
        headerSizeMethods.forEach { method ->
            method.getMethodInstance(classLoader).hook {
                val ori = proceed()
                runCatching {
                    val header = viewField.get(thisObject) as? View
                    if (header != null && ResourcesUtils.cell_header != 0 &&
                        header.id == ResourcesUtils.cell_header
                    ) {
                        // The time header uses MATCH_PARENT; wait for the actual width after sizing.
                        header.doOnLayout { alignHeader(it, cellFields) }
                    }
                }.onFailure { error ->
                    e(error) { "Failed to align header" }
                }
                result(ori)
            }
        }
    }

    private fun alignHeader(header: View, cellFields: List<Field>) {
        runCatching {
            val resources = header.resources
            val configuration = resources.configuration
            if (configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
                configuration.smallestScreenWidthDp >= 580
            ) return
            val paddingId = ResourcesUtils.pa_cell_padding
            if (paddingId == 0 || header.width <= 0) return

            val cellSize = cellFields.first().getInt(null)
            if (cellSize <= 0 || cellFields.any { it.getInt(null) != cellSize }) return
            val remaining = header.width.toLong() - cellSize.toLong() * 4
            if (remaining < 0) return
            val cardPadding = resources.getDimensionPixelSize(paddingId)
            val left = (remaining / 2).toInt() + cardPadding
            val right = (remaining - remaining / 2).toInt() + cardPadding
            if (header.paddingLeft != left || header.paddingRight != right) {
                header.setPadding(left, header.paddingTop, right, header.paddingBottom)
            }
        }.onFailure { error ->
            e(error) { "Failed to calculate header padding" }
        }
    }

    private fun updateCellSize(context: Context, screenWidth: Int, fields: List<Field>) {
        val resources = context.resources
        val configuration = resources.configuration
        // Preserve large-screen and landscape layout rules in this first version.
        if (configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
            configuration.smallestScreenWidthDp >= 580
        ) return

        val paddingId = ResourcesUtils.pa_home_content_width_padding_horizontal
        val ratioId = ResourcesUtils.pa_content_width_ratio
        if (paddingId == 0 || ratioId == 0) return

        val ratio = resources.getFloat(ratioId)
        if (!ratio.isFinite() || ratio <= 0f || screenWidth <= 0) return
        val contentWidth = (screenWidth * ratio).toInt()
        val originalPadding = resources.getDimensionPixelOffset(paddingId)
        val originalCellSize = ((contentWidth - originalPadding * 2) / 4f).toInt()
        // Validate the calculation before writing either field; both must be the same grid size.
        if (originalCellSize <= 0 || fields.any { it.getInt(null) != originalCellSize }) {
            w { "Cell size calculation differs from host; skipping update" }
            return
        }

        val padding = (getHorizontalPaddingDp() * resources.displayMetrics.density).toInt()
        val cellSize = ((contentWidth - padding * 2) / 4f).toInt()
        if (cellSize <= 0) return
        fields.forEach { it.setInt(null, cellSize) }
    }

    // Read prefs here when configurable. Called after every host initialization.
    private fun getHorizontalPaddingDp(): Float = 12f
}
