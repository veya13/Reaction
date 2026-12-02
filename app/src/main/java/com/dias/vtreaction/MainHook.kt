package com.dias.vtreaction

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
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
        val s4eClass = XposedHelpers.findClassIfExists("s4.e", lpparam.classLoader)
        val t4fClass = XposedHelpers.findClassIfExists("t4.f", lpparam.classLoader)

        if (booleanKeyClass == null || pkgFuncKeyClass == null || s4aClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: Target classes missing (s4a=${s4aClass != null})")
            return
        }

        val onlyMeBoolKey = booleanKeyClass.enumConstants
            ?.filterIsInstance<Enum<*>>()
            ?.firstOrNull { it.name == "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU" }

        val onlyMeFuncKey = pkgFuncKeyClass.enumConstants
            ?.filterIsInstance<Enum<*>>()
            ?.firstOrNull { it.name == "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME" }

        // 1. Pastikan "legacyOnlyMe" ikut masuk dalam daftar fungsi di t4.f.c
        if (t4fClass != null) {
            runCatching {
                XposedBridge.hookAllMethods(t4fClass, "c", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val arr = param.result as? Array<*> ?: return
                        if (arr.isArrayOf<String>() && arr.contains("background")) {
                            @Suppress("UNCHECKED_CAST")
                            val list = (arr as Array<String>).toMutableList()
                            if (!list.contains("legacyOnlyMe")) {
                                list.add("legacyOnlyMe")
                                param.result = list.toTypedArray()
                                logOnce("t4f_added", "[VT][Fix] Added legacyOnlyMe to t4.f.c")
                            }
                        }
                    }
                })
            }
        }

        // 2. Ubah false -> true pada s4.a.accept(key, isAllowed) & suntikkan Show me only
        runCatching {
            XposedBridge.hookAllMethods(s4aClass, "accept", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args.size < 2) return
                    val keyEnum = param.args[0] as? Enum<*> ?: return
                    val keyName = keyEnum.name

                    if (keyName in TARGET_BOOLEAN_KEYS || keyName in TARGET_FUNC_KEYS) {
                        if (param.args[1] != true) {
                            logOnce(
                                "flip_$keyName",
                                "[VT][Fix] s4.a.accept($keyName, ${param.args[1]} -> true)"
                            )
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
                                    arrayOf(onlyMeBoolKey, true)
                                )
                                logOnce("inj_bool", "[VT][Fix] Injected SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU = true")
                            } finally {
                                isInjectingOnlyMe.set(false)
                            }
                        } else if (keyName == "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP" && onlyMeFuncKey != null) {
                            isInjectingOnlyMe.set(true)
                            try {
                                XposedBridge.invokeOriginalMethod(
                                    param.method,
                                    param.thisObject,
                                    arrayOf(onlyMeFuncKey, true)
                                )
                                logOnce("inj_func", "[VT][Fix] Injected PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME = true")
                            } finally {
                                isInjectingOnlyMe.set(false)
                            }
                        }
                    }
                }
            })
            XposedBridge.log("$TAG [VT] Hooked s4.a.accept successfully")
        }.onFailure {
            XposedBridge.log("$TAG [VT] Failed hooking s4.a.accept: ${it.message}")
        }

        // 3. Pastikan evaluator s4.e mengembalikan true saat menu ditekan/diaktifkan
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
}
