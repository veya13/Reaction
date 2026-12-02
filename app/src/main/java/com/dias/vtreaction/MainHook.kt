package com.dias.vtreaction

import dalvik.system.DexFile
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Array as JavaArray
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

        private val TARGET_APPS = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically"
        )

        // 7 menu: Background, Face, Color tone, Auto framing, Reaction, Show me only, Light up
        private val DESIRED_SEVEN_FUNC_KEYS = setOf(
            "PACKAGE_AVAILABLE_FUNCTION_BACKGROUND",
            "PACKAGE_AVAILABLE_FUNCTION_BEAUTY",
            "PACKAGE_AVAILABLE_FUNCTION_COLOR_TONE",
            "PACKAGE_AVAILABLE_FUNCTION_AUTO_FRAMING",
            "PACKAGE_AVAILABLE_FUNCTION_REACTION",
            "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME",
            "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP"
        )

        private val TARGET_BOOLEAN_KEYS = setOf(
            "SETTINGS_SEGMENTATION_MODE_MENU",
            "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU",
            "SETTINGS_AUTO_FRAMING_MODE_MENU",
            "SETTINGS_BEAUTY_MODE_MENU",
            "SETTINGS_COLOR_TONE_MODE_MENU",
            "SETTINGS_REACTION_MODE_MENU",
            "SETTINGS_LIGHT_UP_MODE_MENU",
            "CAMERA_SUPPORTED_SEGMENTATION_MODE",
            "CAMERA_SUPPORTED_AUTO_FRAMING_MODE",
            "DEVICE_INJECTOR_SUPPORTED"
        )

        private val IGNORED_METHODS = setOf(
            "equals", "hashCode", "toString", "values", "valueOf", "name", "ordinal"
        )

        private val SKIP_PACKAGE_PREFIXES = listOf(
            "android.",
            "androidx.",
            "kotlin.",
            "kotlinx.",
            "com.google.",
            "org.",
            "com.quramsoft.",
            "com.samsung.android.sdk."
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
        hookObfuscatedFeatureEvaluators(lpparam)
    }

    @Suppress("DEPRECATION")
    private fun hookObfuscatedFeatureEvaluators(lpparam: XC_LoadPackage.LoadPackageParam) {
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, lpparam.classLoader)
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)

        if (booleanKeyClass == null || pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: Enum classes missing")
            return
        }

        val allBoolConstants = booleanKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val targetBoolEnums = allBoolConstants.filter { it.name in TARGET_BOOLEAN_KEYS }

        val allFuncConstants = pkgFuncKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenDesiredKeys = allFuncConstants.filter { it.name in DESIRED_SEVEN_FUNC_KEYS }

        // Hook method internal pada BooleanKey jika nilainya disimpan sebagai field di dalam Enum
        for (method in booleanKeyClass.declaredMethods) {
            if (method.name in IGNORED_METHODS || Modifier.isStatic(method.modifiers)) continue
            val ret = method.returnType
            if (method.parameterTypes.isEmpty() &&
                (ret == Boolean::class.javaPrimitiveType || ret == Boolean::class.java)
            ) {
                runCatching {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val keyEnum = param.thisObject as? Enum<*> ?: return
                            logOnce(
                                "bkey_self_${method.name}_${keyEnum.name}",
                                "[VT][BKeySelf] ${keyEnum.name}.${method.name}() = ${param.result}"
                            )
                            if (keyEnum.name in TARGET_BOOLEAN_KEYS) {
                                param.result = true
                            }
                        }
                    })
                }
            }
        }

        val apkPaths = buildList {
            lpparam.appInfo?.sourceDir?.let { add(it) }
            lpparam.appInfo?.splitSourceDirs?.let { addAll(it) }
        }

        runCatching {
            val allAppClasses = mutableListOf<Class<*>>()
            for (path in apkPaths) {
                val dexFile = DexFile(path)
                val entries = dexFile.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement()
                    if (SKIP_PACKAGE_PREFIXES.any { name.startsWith(it) }) continue
                    XposedHelpers.findClassIfExists(name, lpparam.classLoader)?.let {
                        allAppClasses.add(it)
                    }
                }
                dexFile.close()
            }

            var bKeyHooks = 0
            var fKeyHooks = 0
            var colHooks = 0

            for (clazz in allAppClasses) {
                if (clazz == booleanKeyClass || clazz == pkgFuncKeyClass) continue

                for (method in clazz.declaredMethods) {
                    val mName = method.name
                    if (mName in IGNORED_METHODS) continue

                    val retType = method.returnType
                    val params = method.parameterTypes
                    val isBoolReturn = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java

                    // 1. Hook SEMUA method (termasuk di paket pendek hasil R8) yang menerima BooleanKey & mengembalikan boolean
                    val bKeyIdx = params.indexOf(booleanKeyClass)
                    if (bKeyIdx >= 0 && isBoolReturn) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val keyEnum = param.args.getOrNull(bKeyIdx) as? Enum<*> ?: return
                                    logOnce(
                                        "bkey_${clazz.name}_${mName}_${keyEnum.name}",
                                        "[VT][BKey] ${clazz.name}.$mName(${keyEnum.name}) orig=${param.result}"
                                    )
                                    if (keyEnum.name in TARGET_BOOLEAN_KEYS) {
                                        param.result = true
                                    }
                                }
                            })
                            bKeyHooks++
                        }
                    }

                    // 2. Hook SEMUA method yang menerima PackageAllowedFunctionKey & mengembalikan boolean
                    val fKeyIdx = params.indexOf(pkgFuncKeyClass)
                    if (fKeyIdx >= 0 && isBoolReturn) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val funcEnum = param.args.getOrNull(fKeyIdx) as? Enum<*> ?: return
                                    logOnce(
                                        "fkey_${clazz.name}_${mName}_${funcEnum.name}",
                                        "[VT][FKey] ${clazz.name}.$mName(${funcEnum.name}) orig=${param.result}"
                                    )
                                    if (funcEnum.name in DESIRED_SEVEN_FUNC_KEYS) {
                                        param.result = true
                                    }
                                }
                            })
                            fKeyHooks++
                        }
                    }

                    // 3. Sisipkan ke-7 kunci fungsi / BooleanKey ke Collection (List/Set) yang dikembalikan
                    if (Collection::class.java.isAssignableFrom(retType)) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val res = param.result as? Collection<*> ?: return
                                    if (res.isEmpty()) return

                                    if (res.any { pkgFuncKeyClass.isInstance(it) }) {
                                        val merged = LinkedHashSet<Any>(res.filterNotNull())
                                        merged.addAll(sevenDesiredKeys)
                                        param.result = if (res is Set<*>) merged else ArrayList(merged)
                                        logOnce(
                                            "col_fkey_${clazz.name}_$mName",
                                            "[VT][ColFKey] ${clazz.name}.$mName -> ${merged.size}"
                                        )
                                    } else if (res.any { booleanKeyClass.isInstance(it) }) {
                                        val merged = LinkedHashSet<Any>(res.filterNotNull())
                                        merged.addAll(targetBoolEnums)
                                        param.result = if (res is Set<*>) merged else ArrayList(merged)
                                        logOnce(
                                            "col_bkey_${clazz.name}_$mName",
                                            "[VT][ColBKey] ${clazz.name}.$mName -> ${merged.size}"
                                        )
                                    }
                                }
                            })
                            colHooks++
                        }
                    }

                    // 4. Sisipkan ke-7 kunci fungsi ke Array PackageAllowedFunctionKey[]
                    if (retType.isArray && retType.componentType == pkgFuncKeyClass) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val arr = param.result as? Array<*> ?: return
                                    val merged = LinkedHashSet<Any>(arr.filterNotNull())
                                    merged.addAll(sevenDesiredKeys)
                                    val newArr = JavaArray.newInstance(pkgFuncKeyClass, merged.size) as Array<Any?>
                                    merged.forEachIndexed { idx, item -> newArr[idx] = item }
                                    param.result = newArr
                                    logOnce(
                                        "arr_fkey_${clazz.name}_$mName",
                                        "[VT][ArrFKey] ${clazz.name}.$mName -> ${merged.size}"
                                    )
                                }
                            })
                        }
                    }

                    // 5. Sisipkan ke-7 kunci fungsi ke Map per-paket (WhatsApp, Instagram, TikTok)
                    if (Map::class.java.isAssignableFrom(retType)) {
                        runCatching {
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
                                            "map_${clazz.name}_$mName",
                                            "[VT][Map] Expanded ${clazz.name}.$mName"
                                        )
                                    }
                                }
                            })
                        }
                    }
                }
            }

            XposedBridge.log("$TAG [VT] Hooks installed -> BKey=$bKeyHooks, FKey=$fKeyHooks, Col=$colHooks")
        }.onFailure {
            XposedBridge.log("$TAG [VT] Scan error: ${it.message}")
        }
    }
}
