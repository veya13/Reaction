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

    private fun getEnumName(obj: Any?): String? {
        if (obj == null || !obj.javaClass.isEnum) return null
        return try {
            XposedHelpers.callMethod(obj, "name") as? String
        } catch (_: Throwable) {
            null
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

        val sevenBoolKeys = ArrayList<Any>()
        var onlyMeBoolKey: Any? = null
        val rawBoolConsts = booleanKeyClass.enumConstants
        if (rawBoolConsts != null) {
            for (c in rawBoolConsts) {
                if (c != null) {
                    val n = getEnumName(c)
                    if (n != null && TARGET_BOOLEAN_KEYS.contains(n)) {
                        sevenBoolKeys.add(c)
                        if (n == "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU") {
                            onlyMeBoolKey = c
                        }
                    }
                }
            }
        }

        val sevenFuncKeys = ArrayList<Any>()
        var onlyMeFuncKey: Any? = null
        val rawFuncConsts = pkgFuncKeyClass.enumConstants
        if (rawFuncConsts != null) {
            for (c in rawFuncConsts) {
                if (c != null) {
                    val n = getEnumName(c)
                    if (n != null && TARGET_FUNC_KEYS.contains(n)) {
                        sevenFuncKeys.add(c)
                        if (n == "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME") {
                            onlyMeFuncKey = c
                        }
                    }
                }
            }
        }

        // 1. Tambahkan "legacyOnlyMe" ke array fungsi t4.f.c
        if (t4fClass != null) {
            try {
                XposedBridge.hookAllMethods(t4fClass, "c", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val arr = param.result as? Array<*> ?: return
                        var hasBg = false
                        val list = ArrayList<String>()
                        for (item in arr) {
                            if (item is String) {
                                list.add(item)
                                if (item == "background") hasBg = true
                            }
                        }
                        if (hasBg && !list.contains("legacyOnlyMe")) {
                            list.add("legacyOnlyMe")
                            param.result = list.toTypedArray()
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
                    val keyName = getEnumName(args[0]) ?: return

                    if (TARGET_BOOLEAN_KEYS.contains(keyName) || TARGET_FUNC_KEYS.contains(keyName)) {
                        if (args[1] != true) {
                            args[1] = java.lang.Boolean.TRUE
                        }
                    }

                    val targetObj = param.thisObject
                    if (!injectingOnlyMe && targetObj != null) {
                        val bKey = onlyMeBoolKey
                        val fKey = onlyMeFuncKey
                        if (keyName == "SETTINGS_LIGHT_UP_MODE_MENU" && bKey != null) {
                            injectingOnlyMe = true
                            try {
                                XposedHelpers.callMethod(
                                    targetObj,
                                    "accept",
                                    arrayOf<Any>(bKey, java.lang.Boolean.TRUE)
                                )
                            } catch (_: Throwable) {
                            }
                            injectingOnlyMe = false
                        } else if (keyName == "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP" && fKey != null) {
                            injectingOnlyMe = true
                            try {
                                XposedHelpers.callMethod(
                                    targetObj,
                                    "accept",
                                    arrayOf<Any>(fKey, java.lang.Boolean.TRUE)
                                )
                            } catch (_: Throwable) {
                            }
                            injectingOnlyMe = false
                        }
                    }
                }
            })
        } catch (_: Throwable) {
        }

        // 3. Perluas profil aplikasi dari database (i4.b) sebelum diproses s4.c.accept
        if (s4cClass != null) {
            try {
                XposedBridge.hookAllMethods(s4cClass, "accept", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val args = param.args ?: return
                        val appInfoObj = args.firstOrNull() ?: return
                        expandAppProfileObject(
                            appInfoObj,
                            pkgFuncKeyClass,
                            sevenFuncKeys,
                            booleanKeyClass,
                            sevenBoolKeys
                        )
                    }
                })
                XposedBridge.log("$TAG [VT] Hooked s4.c.accept")
            } catch (_: Throwable) {
            }
        }

        // 4. Pastikan evaluator s4.e mengembalikan true
        if (s4eClass != null) {
            for (method in s4eClass.declaredMethods) {
                val ret = method.returnType
                val params = method.parameterTypes
                val isBool = ret == Boolean::class.javaPrimitiveType || ret == Boolean::class.java
                if (!isBool) continue

                if (params.contains(booleanKeyClass) || params.contains(pkgFuncKeyClass)) {
                    try {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val args = param.args ?: return
                                var enumName: String? = null
                                for (a in args) {
                                    val n = getEnumName(a)
                                    if (n != null) {
                                        enumName = n
                                        break
                                    }
                                }
                                if (enumName != null) {
                                    logOnce(
                                        "s4e_${method.name}_$enumName",
                                        "[VT][Eval] s4.e.${method.name}($enumName) orig=${param.result}"
                                    )
                                    if (TARGET_BOOLEAN_KEYS.contains(enumName) ||
                                        TARGET_FUNC_KEYS.contains(enumName)
                                    ) {
                                        param.result = java.lang.Boolean.TRUE
                                    }
                                }
                            }
                        })
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun expandAppProfileObject(
        obj: Any,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Any>
    ) {
        val targetClass = obj.javaClass
        for (field in targetClass.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            try {
                field.isAccessible = true
                val value = field.get(obj)
                logOnce(
                    "appinfo_${targetClass.name}_${field.name}",
                    "[VT][AppInfo] ${targetClass.name}.${field.name} (${field.type.simpleName}) = $value"
                )

                if (value is Collection<*>) {
                    var hasFuncEnum = false
                    var hasBoolEnum = false
                    var hasFuncStr = false
                    val merged = LinkedHashSet<Any>()

                    for (item in value) {
                        if (item != null) {
                            merged.add(item)
                            if (pkgFuncKeyClass.isInstance(item)) hasFuncEnum = true
                            if (booleanKeyClass.isInstance(item)) hasBoolEnum = true
                            if (item == "background" || item == "autoFraming") hasFuncStr = true
                        }
                    }

                    if (hasFuncEnum) {
                        merged.addAll(sevenFuncKeys)
                        setCollectionField(field, obj, value, merged)
                    } else if (hasBoolEnum) {
                        merged.addAll(sevenBoolKeys)
                        setCollectionField(field, obj, value, merged)
                    } else if (hasFuncStr) {
                        merged.addAll(EXTRA_FUNC_STRINGS)
                        setCollectionField(field, obj, value, merged)
                    }
                } else if (value is String) {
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
                } else if (value is Boolean) {
                    val lower = field.name.lowercase()
                    if (!value &&
                        !lower.contains("disable") &&
                        !lower.contains("block") &&
                        !lower.contains("restrict")
                    ) {
                        field.setBoolean(obj, true)
                        logOnce("fix_bool_${field.name}", "[VT][AppInfoFix] Flipped ${field.name} -> true")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun setCollectionField(
        field: java.lang.reflect.Field,
        target: Any,
        original: Collection<*>,
        merged: LinkedHashSet<Any>
    ) {
        if (original is Set<*>) {
            field.set(target, merged)
        } else {
            val list = ArrayList<Any>()
            list.addAll(merged)
            field.set(target, list)
        }
        logOnce("fix_col_${field.name}", "[VT][AppInfoFix] Expanded ${field.name} -> ${merged.size}")
    }
}
