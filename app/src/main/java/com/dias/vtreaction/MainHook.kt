package com.dias.vtreaction

import dalvik.system.DexFile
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
        private const val PKG_FUNC_ENUM =
            "com.samsung.android.vtcamerasettings.feature.PackageAllowedFunctionKey"

        private val loggedKeys = ConcurrentHashMap.newKeySet<String>()

        private val TARGET_APPS = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically"
        )

        // 7 menu: Background, Face, Color tone, Auto framing, Reaction, Show me only, Light up
        private val DESIRED_SEVEN_NAMES = setOf(
            "PACKAGE_AVAILABLE_FUNCTION_BACKGROUND",
            "PACKAGE_AVAILABLE_FUNCTION_BEAUTY",
            "PACKAGE_AVAILABLE_FUNCTION_COLOR_TONE",
            "PACKAGE_AVAILABLE_FUNCTION_AUTO_FRAMING",
            "PACKAGE_AVAILABLE_FUNCTION_REACTION",
            "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME",
            "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP"
        )

        private val ENABLED_FLOATING_TAGS = listOf(
            "VIDEO_CALL_EFFECT",
            "VTCAMERA",
            "AUTO_FRAMING",
            "BACKGROUND_EFFECT",
            "CUSTOM_BACKGROUND",
            "FACE_EFFECT",
            "COLOR_TONE",
            "REACTION",
            "GESTURE",
            "SHOW_ME_ONLY",
            "LIGHT_UP",
            "STUDIO_LIGHTING"
        )
    }

    private fun logOnce(key: String, msg: String) {
        if (loggedKeys.add(key)) {
            XposedBridge.log("$TAG $msg")
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        hookSemFloatingFeature(lpparam)

        if (lpparam.packageName != VT_PKG) return

        XposedBridge.log("$TAG >>> VT Camera Process Started <<<")
        hookVtCameraFunctions(lpparam)
    }

    private fun isTrapOrNegativeMethod(name: String): Boolean {
        val lower = name.lowercase()
        // Hindari method jebakan seperti isBackgroundOnly() yang menyembunyikan 6 efek lain
        if (lower.contains("background") && lower.contains("only")) return true
        return lower.contains("disable") ||
            lower.contains("block") ||
            lower.contains("black") ||
            lower.contains("restrict") ||
            lower.contains("exclude") ||
            lower.contains("hide") ||
            lower.contains("single") ||
            lower.contains("basic") ||
            lower.contains("lite") ||
            lower.contains("low") ||
            lower.contains("legacy") ||
            lower.contains("fallback") ||
            lower.contains("limit") ||
            lower.contains("off")
    }

    private fun isSafeFeatureSupportMethod(className: String, methodName: String): Boolean {
        if (isTrapOrNegativeMethod(methodName)) return false

        val isFeatureHolder = className.contains(".feature.", true) ||
            className.contains("VSET", true) ||
            className.contains("Feature", true) ||
            className.contains("Support", true)
        if (!isFeatureHolder) return false

        val hasGetterPrefix = methodName.startsWith("is", true) ||
            methodName.startsWith("has", true) ||
            methodName.startsWith("can", true) ||
            methodName.startsWith("support", true)
        if (!hasGetterPrefix) return false

        val positiveTargets = listOf(
            "Reaction",
            "ColorTone",
            "LightUp",
            "ShowOnlyMe",
            "ShowMe",
            "OnlyMe",
            "AutoFraming",
            "Beauty",
            "Gesture",
            "VideoCallEffect",
            "VtCamera"
        )
        return positiveTargets.any { methodName.contains(it, ignoreCase = true) }
    }

    private fun hookSemFloatingFeature(lpparam: XC_LoadPackage.LoadPackageParam) {
        val floatingClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.feature.SemFloatingFeature",
            lpparam.classLoader
        ) ?: return

        runCatching {
            XposedBridge.hookAllMethods(floatingClass, "getBoolean", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    val upper = tag.uppercase()
                    if (!upper.contains("DISABLE") && ENABLED_FLOATING_TAGS.any { upper.contains(it) }) {
                        param.result = true
                    }
                }
            })

            XposedBridge.hookAllMethods(floatingClass, "getString", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    val upper = tag.uppercase()
                    if (upper.contains("CONFIG_VIDEO_CALL_EFFECT")) {
                        param.result = "V4"
                    } else if (!upper.contains("DISABLE") && ENABLED_FLOATING_TAGS.any { upper.contains(it) }) {
                        val cur = param.result as? String
                        if (cur.isNullOrEmpty() || cur.equals("FALSE", true) ||
                            cur.equals("V1", true) || cur.equals("V2", true) || cur.equals("V3", true)
                        ) {
                            param.result = "TRUE"
                        }
                    }
                }
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun hookVtCameraFunctions(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)
        if (pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: PackageAllowedFunctionKey not found!")
            return
        }

        val allConstants = pkgFuncKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenDesiredKeys = allConstants.filter { it.name in DESIRED_SEVEN_NAMES }
        XposedBridge.log("$TAG [VT] Target 7 keys (${sevenDesiredKeys.size}): ${sevenDesiredKeys.map { it.name }}")

        val apkPaths = buildList {
            lpparam.appInfo?.sourceDir?.let { add(it) }
            lpparam.appInfo?.splitSourceDirs?.let { addAll(it) }
        }

        runCatching {
            val vtClasses = mutableListOf<Class<*>>()
            for (path in apkPaths) {
                val dexFile = DexFile(path)
                val entries = dexFile.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement()
                    if (name.startsWith("$VT_PKG.")) {
                        XposedHelpers.findClassIfExists(name, lpparam.classLoader)?.let {
                            vtClasses.add(it)
                        }
                    }
                }
                dexFile.close()
            }

            for (clazz in vtClasses) {
                if (clazz == pkgFuncKeyClass) continue

                for (method in clazz.declaredMethods) {
                    val retType = method.returnType
                    val params = method.parameterTypes
                    val mName = method.name
                    val isBoolReturn = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java

                    // 1. Hook cek dukungan fitur spesifik (Reaction, ColorTone, LightUp, ShowOnlyMe)
                    if (isBoolReturn && isSafeFeatureSupportMethod(clazz.name, mName)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                logOnce(
                                    "feat_ok_${clazz.simpleName}_$mName",
                                    "[VT][Support] ${clazz.simpleName}.$mName(${param.args.toList()}) orig=${param.result} -> true"
                                )
                                param.result = true
                            }
                        })
                    }

                    // 2. Hook method yang menerima PackageAllowedFunctionKey & mengembalikan Boolean
                    val enumParamIdx = params.indexOf(pkgFuncKeyClass)
                    if (enumParamIdx >= 0 && isBoolReturn && !isTrapOrNegativeMethod(mName)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumObj = param.args.getOrNull(enumParamIdx) as? Enum<*> ?: return
                                logOnce(
                                    "enum_chk_${clazz.simpleName}_${mName}_${enumObj.name}",
                                    "[VT][KeyBool] ${clazz.simpleName}.$mName(${enumObj.name}) orig=${param.result}"
                                )
                                if (enumObj.name in DESIRED_SEVEN_NAMES) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 3. Sisipkan ke-7 kunci fungsi ke Collection<PackageAllowedFunctionKey>
                    if (Collection::class.java.isAssignableFrom(retType)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val res = param.result as? Collection<*> ?: return
                                val hasFuncKey = res.any { pkgFuncKeyClass.isInstance(it) }
                                if (hasFuncKey) {
                                    val merged = LinkedHashSet<Any>(res.filterNotNull())
                                    merged.addAll(sevenDesiredKeys)
                                    param.result = if (res is Set<*>) merged else ArrayList(merged)
                                    logOnce(
                                        "col_${clazz.simpleName}_$mName",
                                        "[VT][Expanded] ${clazz.simpleName}.$mName(${param.args.toList()}) -> ${merged.size} keys"
                                    )
                                }
                            }
                        })
                    }

                    // 4. Sisipkan ke-7 kunci fungsi ke Map per-paket (WhatsApp, Instagram, TikTok)
                    if (Map::class.java.isAssignableFrom(retType)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val map = param.result as? Map<*, *> ?: return
                                if (map.isEmpty()) return

                                val hasTargetPkgKey = map.keys.any { it is String && it in TARGET_APPS }
                                val hasFuncKeyVal = map.values.any { v ->
                                    v is Collection<*> && v.any { pkgFuncKeyClass.isInstance(it) }
                                }

                                if (hasTargetPkgKey || hasFuncKeyVal) {
                                    val mutableMap = LinkedHashMap<Any?, Any?>()
                                    for ((k, v) in map) {
                                        if (v is Collection<*> && v.any { pkgFuncKeyClass.isInstance(it) }) {
                                            val merged = LinkedHashSet<Any>(v.filterNotNull())
                                            merged.addAll(sevenDesiredKeys)
                                            mutableMap[k] = if (v is Set<*>) merged else ArrayList(merged)
                                        } else {
                                            mutableMap[k] = v
                                        }
                                    }
                                    for (pkg in TARGET_APPS) {
                                        val existing = mutableMap[pkg]
                                        if (existing == null || existing is Collection<*>) {
                                            val merged = LinkedHashSet<Any>()
                                            if (existing is Collection<*>) merged.addAll(existing.filterNotNull())
                                            merged.addAll(sevenDesiredKeys)
                                            mutableMap[pkg] = if (existing is Set<*>) merged else ArrayList(merged)
                                        }
                                    }
                                    param.result = mutableMap
                                    logOnce(
                                        "map_${clazz.simpleName}_$mName",
                                        "[VT][Map] Expanded ${clazz.simpleName}.$mName"
                                    )
                                }
                            }
                        })
                    }

                    // 5. Log semua panggilan String yang menyebut WA/IG/TikTok untuk diagnostik
                    if (params.any { it == String::class.java } && !isTrapOrNegativeMethod(mName)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val pkgArg = param.args.firstOrNull { it is String && it in TARGET_APPS } as? String
                                    ?: return
                                logOnce(
                                    "pkg_${clazz.simpleName}_${mName}_$pkgArg",
                                    "[VT][Pkg] ${clazz.simpleName}.$mName($pkgArg) = ${param.result}"
                                )
                                if (isBoolReturn && params.size == 1) {
                                    param.result = true
                                }
                            }
                        })
                    }
                }
            }
        }.onFailure {
            XposedBridge.log("$TAG [VT] Hook error: ${it.message}")
        }
    }
}
