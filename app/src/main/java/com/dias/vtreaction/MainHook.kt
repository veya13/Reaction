package com.dias.vtreaction

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[VTReaction-S21U]"
        private const val VT_PKG = "com.samsung.android.vtcamerasettings"
        private const val BOOLEAN_KEY_CLASS =
            "com.samsung.android.vtcamerasettings.feature.BooleanKey"
        private const val PKG_FUNC_ENUM =
            "com.samsung.android.vtcamerasettings.feature.PackageAllowedFunctionKey"

        private val loggedKeys = ConcurrentHashMap.newKeySet<String>()
        private var injectingOnlyMe = false

        private val TARGET_BOOLEAN_KEYS = setOf(
            "SETTINGS_SEGMENTATION_MODE_MENU",
            "SETTINGS_BEAUTY_MODE_MENU",
            "SETTINGS_COLOR_TONE_MODE_MENU",
            "SETTINGS_AUTO_FRAMING_MODE_MENU",
            "SETTINGS_REACTION_MODE_MENU",
            "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU",
            "SETTINGS_LIGHT_UP_MODE_MENU"
        )

        private val TARGET_FUNC_KEYS = setOf(
            "PACKAGE_AVAILABLE_FUNCTION_BACKGROUND",
            "PACKAGE_AVAILABLE_FUNCTION_BEAUTY",
            "PACKAGE_AVAILABLE_FUNCTION_COLOR_TONE",
            "PACKAGE_AVAILABLE_FUNCTION_AUTO_FRAMING",
            "PACKAGE_AVAILABLE_FUNCTION_REACTION",
            "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME",
            "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP"
        )

        private val EXTRA_FUNC_STRINGS = listOf(
            "colorTone",
            "reaction",
            "legacyOnlyMe",
            "lightup"
        )
    }

    private fun logOnce(key: String, msg: String) {
        if (loggedKeys.add(key)) {
            XposedBridge.log("$TAG $msg")
        }
    }

    private fun enumName(obj: Any?): String? {
        if (obj == null || !obj.javaClass.isEnum) return null
        return try {
            XposedHelpers.callMethod(obj, "name") as? String
        } catch (_: Throwable) {
            null
        }
    }

    private fun appendFeatureToString(raw: String, extra: String): String {
        if (raw.indexOf(extra) >= 0) return raw
        val trimmed = raw.trim()
        return if (trimmed.endsWith("]")) {
            val prefix = trimmed.substring(0, trimmed.length - 1)
            "$prefix,\"$extra\"]"
        } else if (trimmed.isEmpty()) {
            extra
        } else {
            "$trimmed,$extra"
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != VT_PKG) return

        XposedBridge.log("$TAG >>> VT Camera Process Started <<<")

        val cl = lpparam.classLoader
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, cl) ?: return
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, cl) ?: return
        val s4aClass = XposedHelpers.findClassIfExists("s4.a", cl) ?: return
        val s4cClass = XposedHelpers.findClassIfExists("s4.c", cl)
        val s4eClass = XposedHelpers.findClassIfExists("s4.e", cl)
        val t4fClass = XposedHelpers.findClassIfExists("t4.f", cl)
        val r4eClass = XposedHelpers.findClassIfExists("r4.e", cl)

        val sevenBoolKeys = ArrayList<Any>()
        var onlyMeBoolKey: Any? = null
        booleanKeyClass.enumConstants?.forEach { item ->
            if (item != null) {
                val n = enumName(item)
                if (n != null && n in TARGET_BOOLEAN_KEYS) {
                    sevenBoolKeys.add(item)
                    if (n == "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU") {
                        onlyMeBoolKey = item
                    }
                }
            }
        }

        val sevenFuncKeys = ArrayList<Any>()
        var onlyMeFuncKey: Any? = null
        pkgFuncKeyClass.enumConstants?.forEach { item ->
            if (item != null) {
                val n = enumName(item)
                if (n != null && n in TARGET_FUNC_KEYS) {
                    sevenFuncKeys.add(item)
                    if (n == "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME") {
                        onlyMeFuncKey = item
                    }
                }
            }
        }

        // 1. Tambahkan "legacyOnlyMe" ke t4.f.c
        if (t4fClass != null) {
            try {
                XposedBridge.hookAllMethods(t4fClass, "c", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val arr = param.result as? Array<*> ?: return
                        if (arr.any { it == "background" }) {
                            val list = ArrayList<String>()
                            for (item in arr) {
                                if (item is String) list.add(item)
                            }
                            if (!list.contains("legacyOnlyMe")) {
                                list.add("legacyOnlyMe")
                                param.result = list.toTypedArray()
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }

        // 2. Ubah false -> true pada s4.a.accept & suntikkan Show me only
        try {
            XposedBridge.hookAllMethods(s4aClass, "accept", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val args = param.args ?: return
                    if (args.size < 2) return
                    val keyName = enumName(args[0]) ?: return

                    if (keyName in TARGET_BOOLEAN_KEYS || keyName in TARGET_FUNC_KEYS) {
                        if (args[1] != true) {
                            args[1] = true
                        }
                    }

                    val target = param.thisObject ?: return
                    if (!injectingOnlyMe) {
                        val bKey = onlyMeBoolKey
                        val fKey = onlyMeFuncKey
                        if (keyName == "SETTINGS_LIGHT_UP_MODE_MENU" && bKey != null) {
                            injectingOnlyMe = true
                            try {
                                XposedHelpers.callMethod(target, "accept", bKey, true)
                            } catch (_: Throwable) {
                            }
                            injectingOnlyMe = false
                        } else if (keyName == "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP" && fKey != null) {
                            injectingOnlyMe = true
                            try {
                                XposedHelpers.callMethod(target, "accept", fKey, true)
                            } catch (_: Throwable) {
                            }
                            injectingOnlyMe = false
                        }
                    }
                }
            })
        } catch (_: Throwable) {
        }

        // 3. Tembus ke dalam objek i4.b -> r4.e pada s4.c.accept
        if (s4cClass != null) {
            try {
                XposedBridge.hookAllMethods(s4cClass, "accept", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val wrapper = param.args?.firstOrNull() ?: return
                        val visited = IdentityHashMap<Any, Boolean>()
                        patchRecursive(
                            wrapper,
                            0,
                            visited,
                            pkgFuncKeyClass,
                            sevenFuncKeys,
                            booleanKeyClass,
                            sevenBoolKeys
                        )
                    }
                })
            } catch (_: Throwable) {
            }
        }

        // 4. Hook getter pada r4.e untuk membuka daftar fitur yang dibaca dari database
        if (r4eClass != null) {
            for (method in r4eClass.declaredMethods) {
                val mName = method.name
                if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
                try {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val res = param.result
                            logOnce("r4e_m_$mName", "[VT][R4EMethod] r4.e.$mName() = $res")
                            if (res is Collection<*>) {
                                val merged = LinkedHashSet<Any>()
                                var isFuncEnum = false
                                var isStrList = false
                                for (item in res) {
                                    if (item != null) {
                                        merged.add(item)
                                        if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                                        if (item == "background" || item == "autoFraming") isStrList = true
                                    }
                                }
                                if (isFuncEnum || isStrList) {
                                    if (isFuncEnum) merged.addAll(sevenFuncKeys)
                                    if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                                    param.result = if (res is Set<*>) merged else ArrayList(merged)
                                }
                            } else if (res is String && res.indexOf("background") >= 0 && res.indexOf("autoFraming") >= 0) {
                                var updated: String = res
                                for (extra in EXTRA_FUNC_STRINGS) {
                                    updated = appendFeatureToString(updated, extra)
                                }
                                param.result = updated
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }

        // 5. Pastikan evaluator s4.e mengembalikan true
        if (s4eClass != null) {
            for (method in s4eClass.declaredMethods) {
                val ret = method.returnType
                if (ret != Boolean::class.javaPrimitiveType && ret != Boolean::class.java) continue
                val params = method.parameterTypes
                if (params.contains(booleanKeyClass) || params.contains(pkgFuncKeyClass)) {
                    try {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumArg = param.args?.firstOrNull { enumName(it) != null } ?: return
                                val name = enumName(enumArg) ?: return
                                if (name in TARGET_BOOLEAN_KEYS || name in TARGET_FUNC_KEYS) {
                                    param.result = true
                                }
                            }
                        })
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun patchRecursive(
        obj: Any,
        depth: Int,
        visited: IdentityHashMap<Any, Boolean>,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Any>
    ) {
        if (depth > 3 || visited.put(obj, java.lang.Boolean.TRUE) != null) return

        val clsName = obj.javaClass.name
        for (field in obj.javaClass.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            try {
                field.isAccessible = true
                val value = field.get(obj) ?: continue
                val fName = field.name ?: "field"
                logOnce("fld_${clsName}_$fName", "[VT][ObjField] $clsName.$fName (${value.javaClass.simpleName}) = $value")

                if (value is Collection<*>) {
                    val merged = LinkedHashSet<Any>()
                    var isFuncEnum = false
                    var isBoolEnum = false
                    var isStrList = false

                    for (item in value) {
                        if (item != null) {
                            merged.add(item)
                            if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                            if (booleanKeyClass.isInstance(item)) isBoolEnum = true
                            if (item == "background" || item == "autoFraming") isStrList = true
                        }
                    }

                    if (isFuncEnum || isBoolEnum || isStrList) {
                        if (isFuncEnum) merged.addAll(sevenFuncKeys)
                        if (isBoolEnum) merged.addAll(sevenBoolKeys)
                        if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                        val replacement: Any = if (value is Set<*>) merged else ArrayList(merged)
                        field.set(obj, replacement)
                        logOnce("fix_${clsName}_$fName", "[VT][ObjFix] $clsName.$fName -> ${merged.size}")
                    }
                } else if (value is String) {
                    val strVal: String = value
                    if (strVal.indexOf("background") >= 0 && strVal.indexOf("autoFraming") >= 0) {
                        var updated: String = strVal
                        for (extra in EXTRA_FUNC_STRINGS) {
                            updated = appendFeatureToString(updated, extra)
                        }
                        if (updated != strVal) {
                            field.set(obj, updated)
                            logOnce("fix_${clsName}_$fName", "[VT][ObjFix] $clsName.$fName -> $updated")
                        }
                    }
                } else if (value is Boolean) {
                    if (!value && depth > 0) {
                        val lower = fName.lowercase()
                        if (lower.indexOf("disable") < 0 && lower.indexOf("block") < 0 && lower.indexOf("restrict") < 0) {
                            field.setBoolean(obj, true)
                            logOnce("fix_${clsName}_$fName", "[VT][ObjFix] $clsName.$fName -> true")
                        }
                    }
                } else if (!value.javaClass.isPrimitive &&
                    value !is Number &&
                    value !is Map<*, *> &&
                    !value.javaClass.isEnum
                ) {
                    val vPkg = value.javaClass.name
                    if (vPkg.indexOf("android.") != 0 &&
                        vPkg.indexOf("androidx.") != 0 &&
                        vPkg.indexOf("java.") != 0 &&
                        vPkg.indexOf("kotlin.") != 0
                    ) {
                        patchRecursive(
                            value,
                            depth + 1,
                            visited,
                            pkgFuncKeyClass,
                            sevenFuncKeys,
                            booleanKeyClass,
                            sevenBoolKeys
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
