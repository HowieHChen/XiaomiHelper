package dev.lackluster.mihelper.hook.utils

import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.kavaref.extension.classOf
import com.highcapable.kavaref.extension.makeAccessible
import com.highcapable.kavaref.extension.toClass
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

val clzUnsafe by lazy { "sun.misc.Unsafe".toClass() }
val unsafe by lazy {
    clzUnsafe.resolve().firstFieldOrNull {
        name = "theUnsafe"
    }?.self?.apply {
        makeAccessible()
    }?.get(null)
}
private val fieldOffsetMethod by lazy { classOf<Field>().getMethod("getOffset") }
private val putMethods = ConcurrentHashMap<Class<*>, Method>()

/**
 * Writes a static final field using Android ART's class-relative field offset.
 * Primitive values must use the exact boxed type. Reference fields accept assignable values and null.
 */
internal fun Field.setStaticFinalWithUnsafe(value: Any?) {
    require(Modifier.isStatic(modifiers) && Modifier.isFinal(modifiers)) {
        "Expected a static final field: $this"
    }

    val fieldType = type
    val valueType = if (fieldType.isPrimitive) fieldType.kotlin.javaObjectType else fieldType
    require(if (value == null) !fieldType.isPrimitive else valueType.isInstance(value)) {
        "Expected ${fieldType.typeName} for $this, got ${value?.javaClass?.typeName ?: "null"}"
    }

    val owner = declaringClass
    // Initialize the class before writing, so its static initializer cannot overwrite the value.
    owner.name.toClass(owner.classLoader, true)
    val offset = (fieldOffsetMethod.invoke(this) as Int).toLong()
    val parameterType = if (fieldType.isPrimitive) fieldType else classOf<Any>()
    val put = putMethods.computeIfAbsent(parameterType) {
        val methodName = when (it) {
            java.lang.Boolean.TYPE -> "putBoolean"
            java.lang.Byte.TYPE -> "putByte"
            java.lang.Character.TYPE -> "putChar"
            java.lang.Short.TYPE -> "putShort"
            java.lang.Integer.TYPE -> "putInt"
            java.lang.Long.TYPE -> "putLong"
            java.lang.Float.TYPE -> "putFloat"
            java.lang.Double.TYPE -> "putDouble"
            else -> "putObject"
        }
        clzUnsafe.getMethod(methodName, classOf<Any>(), java.lang.Long.TYPE, it)
    }
    put.invoke(unsafe, owner, offset, value)
}