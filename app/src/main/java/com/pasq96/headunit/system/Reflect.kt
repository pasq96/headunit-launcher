package com.pasq96.headunit.system

import android.content.Context
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * The one door to hidden and vendor APIs. Method lookups are cached, misses included: a getter this firmware lacks
 * is searched once, not thrown (with its stack trace) on every poll.
 */
internal object Reflect {
    private class Hit(val method: Method?)
    private val cache = ConcurrentHashMap<String, Hit>()

    /** Vendor framework jars outside the boot classpath: one lazy loader over every jar in the framework dirs. */
    private val vendorLoader: ClassLoader by lazy {
        val jars = listOf("/system/framework", "/system_ext/framework", "/vendor/framework", "/product/framework", "/oem/framework")
            .flatMap { d -> File(d).listFiles { f -> f.name.endsWith(".jar") }?.toList().orEmpty() }
        dalvik.system.PathClassLoader(jars.joinToString(":") { it.path }, Reflect::class.java.classLoader)
    }

    /** Public method of [c] by name and parameter count, or null. */
    fun method(c: Class<*>, name: String, argc: Int = 0): Method? =
        cache.getOrPut("${c.name}#$name/$argc") { Hit(c.methods.firstOrNull { it.name == name && it.parameterCount == argc }) }.method

    /** No-arg getter on [o]; null when it is missing or throws. */
    fun get(o: Any, name: String): Any? = method(o.javaClass, name)?.let { runCatching { it.invoke(o) }.getOrNull() }

    /** `ClassName.getInstance(context)` of a firmware manager, from the boot classpath or else the vendor jars. */
    fun instance(className: String, ctx: Context): Result<Any> {
        fun from(c: Class<*>): Any = c.getMethod("getInstance", Context::class.java).invoke(null, ctx.applicationContext)!!
        return runCatching { from(Class.forName(className)) }.recoverCatching { from(Class.forName(className, true, vendorLoader)) }
    }

    /** `android.os.SystemProperties.get`, empty when unset or unreadable. */
    fun systemProperty(name: String): String = runCatching {
        val c = Class.forName("android.os.SystemProperties")
        method(c, "get", 1)!!.invoke(null, name) as String
    }.getOrDefault("")
}
