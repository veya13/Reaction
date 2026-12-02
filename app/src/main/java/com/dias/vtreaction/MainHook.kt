package com.dias.vtreaction

import dalvik.system.DexFile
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

        private val TARGET_APPS = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically"
        )

        private val DESIRED_SEVEN_FUNC_KEYS = setOf(
            "PACKAGE_AVAILABLE_FUNCTION_BACKGROUND",
            "PACKAGE_AVAILABLE_FUNCTION_BEAUTY",
            "PACKAGE_AVAILABLE_FUNCTION_COLOR_TONE",
            "PACKAGE_AVAILABLE_FUNCTION_AUTO_FRAMING",
            "PACKAGE_AVAILABLE_FUNCTION_REACTION",
            "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME",
            "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP"
        )

        private val DESIRED_FUNC_STRINGS = listOf(
            "background",
            "beauty",
            "colorTone",
            "autoFraming",
            "reaction",
            "legacyOnlyMe",
            "lightup"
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
        hookFeatureManagerAndCallers(lpparam)
    }

    @Suppress("DEPRECATION")
    private fun hookFeatureManagerAndCallers(lpparam: XC_LoadPackage.LoadPackageParam) {
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, lpparam.classLoader)
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)

        if (booleanKeyClass == null || pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: Enum classes missing")
            return
        }

        val allFuncConstants = pkgFuncKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenDesiredKeys = allFuncConstants.filter { it.name in DESIRED_SEVEN_FUNC_KEYS }

        // Pantau panggilan lookup ke PackageAllowedFunctionKey (read-only) untuk melihat sumber daftar fungsi
        for (method in pkgFuncKeyClass.declaredMethods) {
            if (method.name in IGNORED_METHODS) continue
            if (method.parameterTypes.size == 1 && method.parameterTypes[0] == String::class.java) {
                runCatching {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val arg = param.args[0] as? String ?: return
                            logOnce(
                                "fkey_lookup_$arg",
                                "[VT][FKeyLookup] PackageAllowedFunctionKey.${method.name}($arg) -> ${param.result}"
                            )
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

            var featurePkgName: String? = null

            for (clazz in allAppClasses) {
                if (clazz == booleanKeyClass || clazz == pkgFuncKeyClass) continue

                for (method in clazz.declaredMethods) {
                    val mName = method.name
                    if (mName in IGNORED_METHODS) continue

                    val retType = method.returnType
                    val params = method.parameterTypes
                    val isBoolReturn = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java

                    // 1. Hook evaluator BooleanKey (s4.e.c) dan rekam caller stack trace-nya
                    val bKeyIdx = params.indexOf(booleanKeyClass)
                    if (bKeyIdx >= 0 && isBoolReturn) {
                        featurePkgName = clazz.`package`?.name
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val keyEnum = param.args.getOrNull(bKeyIdx) as? Enum<*> ?: return
                                    logOnce(
                                        "bkey_${clazz.name}_${mName}_${keyEnum.name}",
                                        "[VT][BKey] ${clazz.name}.$mName(${keyEnum.name}) orig=${param.result}"
                                    )
                                    logOnce("caller_trace_${clazz.name}_$mName", buildString {
                                        append("[VT][Caller] Stack for ${clazz.name}.$mName:\n")
                                        Throwable().stackTrace
                                            .filter {
                                                !it.className.startsWith("de.robv.") &&
                                                    !it.className.startsWith("java.") &&
                                                    !it.className.startsWith("android.") &&
                                                    !it.className.startsWith("com.android.") &&
                                                    !it.className.startsWith("com.dias.")
                                            }
                                            .take(8)
                                            .forEach { append("    at ${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})\n") }
                                    })
                                    if (keyEnum.name in TARGET_BOOLEAN_KEYS) {
                                        param.result = true
                                    }
                                }
                            })
                        }
                    }

                    // 2. Tangkap Collection<String> atau Collection<Enum> yang berisi daftar efek ("background", "autoFraming", "beauty")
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
                                    } else if (res.contains("background") || res.contains("autoFraming") || res.contains("beauty")) {
                                        val merged = LinkedHashSet<Any>(res.filterNotNull())
                                        merged.addAll(DESIRED_FUNC_STRINGS)
                                        param.result = if (res is Set<*>) merged else ArrayList(merged)
                                        logOnce(
                                            "col_str_${clazz.name}_$mName",
                                            "[VT][ColStr] ${clazz.name}.$mName -> $merged"
                                        )
                                    }
                                }
                            })
                        }
                    }

                    // 3. Tangkap String[] atau Object[] yang berisi daftar efek
                    if (retType.isArray && !retType.componentType!!.isPrimitive) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val arr = param.result as? Array<*> ?: return
                                    if (arr.isEmpty()) return

                                    if (arr.any { pkgFuncKeyClass.isInstance(it) }) {
                                        val merged = LinkedHashSet<Any>(arr.filterNotNull())
                                        merged.addAll(sevenDesiredKeys)
                                        val newArr = java.lang.reflect.Array.newInstance(
                                            retType.componentType!!,
                                            merged.size
                                        ) as Array<Any?>
                                        merged.forEachIndexed { idx, item -> newArr[idx] = item }
                                        param.result = newArr
                                        logOnce(
                                            "arr_enum_${clazz.name}_$mName",
                                            "[VT][ArrEnum] ${clazz.name}.$mName -> ${merged.size}"
                                        )
                                    } else if (arr.contains("background") || arr.contains("autoFraming")) {
                                        val merged = LinkedHashSet<Any>(arr.filterNotNull())
                                        merged.addAll(DESIRED_FUNC_STRINGS)
                                        val newArr = java.lang.reflect.Array.newInstance(
                                            retType.componentType!!,
                                            merged.size
                                        ) as Array<Any?>
                                        merged.forEachIndexed { idx, item -> newArr[idx] = item }
                                        param.result = newArr
                                        logOnce(
                                            "arr_str_${clazz.name}_$mName",
                                            "[VT][ArrStr] ${clazz.name}.$mName -> $merged"
                                        )
                                    }
                                }
                            })
                        }
                    }

                    // 4. Tangkap Map konfigurasi paket (WhatsApp, Instagram, TikTok)
                    if (Map::class.java.isAssignableFrom(retType)) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val map = param.result as? Map<*, *> ?: return
                                    if (map.isEmpty()) return

                                    val hasTargetPkgKey = map.keys.any { it is String && it in TARGET_APPS }
                                    val hasFuncVal = map.values.any { v ->
                                        v is Collection<*> && (
                                            v.any { pkgFuncKeyClass.isInstance(it) } ||
                                                v.contains("background") ||
                                                v.contains("autoFraming")
                                            )
                                    }

                                    if (hasTargetPkgKey || hasFuncVal) {
                                        logOnce(
                                            "map_${clazz.name}_$mName",
                                            "[VT][Map] ${clazz.name}.$mName sample=${map.entries.take(3)}"
                                        )
                                    }
                                }
                            })
                        }
                    }
                }
            }

            // 5. Jika paket fitur ditemukan (misal s4.*), pantau semua method di seluruh kelas paket tersebut
            if (!featurePkgName.isNullOrEmpty()) {
                val pkgClasses = allAppClasses.filter { it.`package`?.name == featurePkgName }
                XposedBridge.log("$TAG [VT] Feature package '$featurePkgName' classes: ${pkgClasses.map { it.name }}")

                for (cls in pkgClasses) {
                    for (f in cls.declaredFields) {
                        if (Modifier.isStatic(f.modifiers)) {
                            runCatching {
                                f.isAccessible = true
                                val v = f.get(null)
                                XposedBridge.log("$TAG [VT][PkgField] ${cls.name}.${f.name} = $v")
                            }
                        }
                    }
                    for (m in cls.declaredMethods) {
                        if (m.name in IGNORED_METHODS) continue
                        runCatching {
                            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val argsStr = param.args?.joinToString(", ") ?: ""
                                    logOnce(
                                        "fpkg_${cls.name}_${m.name}_$argsStr",
                                        "[VT][FPkg] ${cls.name}.${m.name}($argsStr) = ${param.result}"
                                    )
                                }
                            })
                        }
                    }
                }
            }
        }.onFailure {
            XposedBridge.log("$TAG [VT] Scan error: ${it.message}")
        }
    }
}
