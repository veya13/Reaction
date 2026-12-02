package com.dias.vtreaction

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Modifier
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
        private val isInjectingOnlyMe = ThreadLocal.withInitial { false }

        // 7 menu: Background, Face, Color tone, Auto framing, Reaction, Show me only, Light up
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

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != VT_PKG) return

        XposedBridge.log("$TAG >>> VT Camera Process Started <<<")
        hookS4FeaturePipeline(lpparam)
    }

    private fun hookS4FeaturePipeline(lpparam: XC_LoadPackage.LoadPackageParam) {
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, lpparam.classLoader)
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)
        val s4aClass = XposedHelpers.findClassIfExists("s4.a", lpparam.classLoader)
        val s4cClass = XposedHelpers.findClassIfExists("s4.c", lpparam.classLoader)
        val s4eClass = XposedHelpers.findClassIfExists("s4.e", lpparam.classLoader)
        val t4fClass = XposedHelpers.findClassIfExists("t4.f", lpparam.classLoader)

        if (booleanKeyClass == null || pkgFuncKeyClass == null || s4aClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: Target classes missing")
            return
        }

        val allBoolConstants = booleanKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenBoolKeys = allBoolConstants.filter { it.name in TARGET_BOOLEAN_KEYS }
        val onlyMeBoolKey = sevenBoolKeys.firstOrNull { it.name == "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU" }

        val allFuncConstants = pkgFuncKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenFuncKeys = allFuncConstants.filter { it.name in TARGET_FUNC_KEYS }
        val onlyMeFuncKey = sevenFuncKeys.firstOrNull { it.name == "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME" }

        // 1. Tambahkan "legacyOnlyMe" ke array fungsi t4.f.c
        if (t4fClass != null) {
            runCatching {
                XposedBridge.hookAllMethods(t4fClass, "c", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val arr = param.result as? Array<*> ?: return
                        if (arr.any { it == "background" }) {
                            val list = arr.filterIsInstance<String>().toMutableList()
                            if (!list.contains("legacyOnlyMe")) {
                                list.add("legacyOnlyMe")
                                param.result = list.toTypedArray()
                            }
                        }
                    }
                })
            }
        }

        // 2. Ubah false -> true pada s4.a.accept & suntikkan Show me only
        runCatching {
            XposedBridge.hookAllMethods(s4aClass, "accept", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args.size < 2) return
                    val keyEnum = param.args[0] as? Enum<*> ?: return
                    val keyName = keyEnum.name

                    if (keyName in TARGET_BOOLEAN_KEYS || keyName in TARGET_FUNC_KEYS) {
                        if (param.args[1] != true) {
                            param.args[1] = true
                        }
                    }

                    if (isInjectingOnlyMe.get() != true) {
                        if (keyName == "SETTINGS_LIGHT_UP_MODE_MENU" && onlyMeBoolKey != null) {
                            isInjectingOnlyMe.set(true)
                            try {
                                XposedBridge.invokeOriginalMethod(
                                    param.method,
                                    param.thisObject,
                                    arrayOf<Any>(onlyMeBoolKey, true)
                                )
                            } finally {
                                isInjectingOnlyMe.set(false)
                            }
                        } else if (keyName == "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP" && onlyMeFuncKey != null) {
                            isInjectingOnlyMe.set(true)
                            try {
                                XposedBridge.invokeOriginalMethod(
                                    param.method,
                                    param.thisObject,
                                    arrayOf<Any>(onlyMeFuncKey, true)
                                )
                            } finally {
                                isInjectingOnlyMe.set(false)
                            }
                        }
                    }
                }
            })
        }

        // 3. Perluas profil aplikasi dari database (i4.b) sebelum diproses s4.c.accept
        if (s4cClass != null) {
            runCatching {
                XposedBridge.hookAllMethods(s4cClass, "accept", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val appInfoObj = param.args.firstOrNull() ?: return
                        expandAppProfileObject(
                            appInfoObj,
                            pkgFuncKeyClass,
                            sevenFuncKeys,
                            booleanKeyClass,
                            sevenBoolKeys
                        )
                    }
                })
                XposedBridge.log("$TAG [VT] Hooked s4.c.accept (AllowedAppInfo override)")
            }
        }

        // 4. Pastikan evaluator s4.e mengembalikan true dan catat kunci yang dibaca UI
        if (s4eClass != null) {
            for (method in s4eClass.declaredMethods) {
                val ret = method.returnType
                val params = method.parameterTypes
                val isBool = ret == Boolean::class.javaPrimitiveType || ret == Boolean::class.java
                if (!isBool) continue

                if (params.contains(booleanKeyClass) || params.contains(pkgFuncKeyClass)) {
                    runCatching {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumArg = param.args.firstOrNull { it is Enum<*> } as? Enum<*> ?: return
                                logOnce(
                                    "s4e_${method.name}_${enumArg.name}",
                                    "[VT][Eval] s4.e.${method.name}(${enumArg.name}) orig=${param.result}"
                                )
                                if (enumArg.name in TARGET_BOOLEAN_KEYS || enumArg.name in TARGET_FUNC_KEYS) {
                                    param.result = true
                                }
                            }
                        })
                    }
                }
            }
        }
    }

    private fun expandAppProfileObject(
        obj: Any,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Enum<*>>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Enum<*>>
    ) {
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java) {
            for (field in cls.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                runCatching {
                    field.isAccessible = true
                    val value = field.get(obj)
                    logOnce(
                        "appinfo_${cls.name}_${field.name}",
                        "[VT][AppInfo] ${cls.name}.${field.name} (${field.type.simpleName}) = $value"
                    )

                    when (value) {
                        is Collection<*> -> {
                            if (value.any { pkgFuncKeyClass.isInstance(it) }) {
                                val merged = LinkedHashSet<Any>(value.filterNotNull())
                                merged.addAll(sevenFuncKeys)
                                field.set(obj, if (value is Set<*>) merged else ArrayList<Any>(merged))
                                logOnce("fix_col_f_${field.name}", "[VT][AppInfoFix] Expanded ${field.name} -> ${merged.size} keys")
                            } else if (value.any { booleanKeyClass.isInstance(it) }) {
                                val merged = LinkedHashSet<Any>(value.filterNotNull())
                                merged.addAll(sevenBoolKeys)
                                field.set(obj, if (value is Set<*>) merged else ArrayList<Any>(merged))
                                logOnce("fix_col_b_${field.name}", "[VT][AppInfoFix] Expanded ${field.name} -> ${merged.size} keys")
                            } else if (value.any { it == "background" || it == "autoFraming" }) {
                                val merged = LinkedHashSet<Any>(value.filterNotNull())
                                merged.addAll(EXTRA_FUNC_STRINGS)
                                field.set(obj, if (value is Set<*>) merged else ArrayList<Any>(merged))
                                logOnce("fix_col_s_${field.name}", "[VT][AppInfoFix] Expanded ${field.name} -> $merged")
                            }
                        }

                        is String -> {
                            if (value.contains("background") && value.contains("autoFraming")) {
                                var updated = value
                                for (extra in EXTRA_FUNC_STRINGS) {
                                    if (!updated.contains(extra)) {
                                        updated = if (updated.trimEnd().endsWith("]")) {
                                            updated.trimEnd().dropLast(1) + ",\"$extra\"]"
                                        } else {
                                            "$updated,$extra"
                                        }
                                    }
                                }
                                if (updated != value) {
                                    field.set(obj, updated)
                                    logOnce("fix_str_${field.name}", "[VT][AppInfoFix] Updated ${field.name} -> $updated")
                                }
                            }
                        }

                        is Boolean -> {
                            val lower = field.name.lowercase()
                            if (!value && !lower.contains("disable") && !lower.contains("block") && !lower.contains("restrict")) {
                                field.setBoolean(obj, true)
                                logOnce("fix_bool_${field.name}", "[VT][AppInfoFix] Flipped ${field.name} -> true")
                            }
                        }
                    }
                }
            }
            cls = cls.superclass
        }
    }
}
