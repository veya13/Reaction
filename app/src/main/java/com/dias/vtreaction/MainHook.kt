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

        // 7 fungsi: Latar belakang, Wajah, Rona warna, Pembingkaian otomatis, Reaksi, Tampilkan saya saja, Menyala
        private val DESIRED_SEVEN_NAMES = setOf(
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
        hookVtCameraFunctions(lpparam)
    }

    private fun isNegativeMethod(name: String): Boolean {
        return name.contains("Disable", true) ||
            name.contains("Block", true) ||
            name.contains("Black", true) ||
            name.contains("Restrict", true) ||
            name.contains("Exclude", true) ||
            name.contains("Hide", true)
    }

    @Suppress("DEPRECATION")
    private fun hookVtCameraFunctions(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)
        if (pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: PackageAllowedFunctionKey not found!")
            return
        }

        // Gunakan Enum.name (bukan toString()) agar ke-7 konstanta cocok 100%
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
                // Jangan hook method internal milik Enum PackageAllowedFunctionKey itu sendiri (a, b, values, valueOf)
                if (clazz == pkgFuncKeyClass) continue

                val isVsetOrFeatureClass = clazz.simpleName.contains("VSET", ignoreCase = true) ||
                    clazz.simpleName.contains("Feature", ignoreCase = true) ||
                    clazz.simpleName.contains("Allowed", ignoreCase = true) ||
                    clazz.simpleName.contains("Support", ignoreCase = true)

                for (method in clazz.declaredMethods) {
                    val retType = method.returnType
                    val params = method.parameterTypes
                    val mName = method.name
                    val isBoolReturn = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java

                    // 1. Hook SEMUA method di kelas lain yang menerima PackageAllowedFunctionKey & mengembalikan Boolean
                    val enumParamIdx = params.indexOf(pkgFuncKeyClass)
                    if (enumParamIdx >= 0 && isBoolReturn && !isNegativeMethod(mName)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumObj = param.args.getOrNull(enumParamIdx) as? Enum<*> ?: return
                                logOnce(
                                    "enum_chk_${clazz.simpleName}_${mName}_${enumObj.name}",
                                    "[VT] ${clazz.simpleName}.$mName(${enumObj.name}) orig=${param.result}"
                                )
                                if (enumObj.name in DESIRED_SEVEN_NAMES) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 2. Hook SEMUA method yang mengembalikan Collection (List/Set) dan sisipkan ke-7 kunci fungsi
                    if (Collection::class.java.isAssignableFrom(retType)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val res = param.result as? Collection<*> ?: return
                                val hasFuncKey = res.any { pkgFuncKeyClass.isInstance(it) }
                                val hasTargetPkgArg = param.args.any { it is String && it in TARGET_APPS }

                                if (hasFuncKey || (hasTargetPkgArg && res.isNotEmpty())) {
                                    logOnce(
                                        "col_before_${clazz.simpleName}_$mName",
                                        "[VT] Collection ${clazz.simpleName}.$mName(${param.args.toList()}) orig=$res"
                                    )
                                    if (hasFuncKey) {
                                        val merged = LinkedHashSet<Any>(res.filterNotNull())
                                        merged.addAll(sevenDesiredKeys)
                                        param.result = if (res is Set<*>) merged else ArrayList(merged)
                                        logOnce(
                                            "col_after_${clazz.simpleName}_$mName",
                                            "[VT] Expanded ${clazz.simpleName}.$mName -> ${merged.size} functions"
                                        )
                                    }
                                }
                            }
                        })
                    }

                    // 3. Hook SEMUA method yang mengembalikan Map (misal Map<String, List<PackageAllowedFunctionKey>>)
                    if (Map::class.java.isAssignableFrom(retType)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val map = param.result as? Map<*, *> ?: return
                                if (map.isEmpty()) return

                                val hasTargetPkgKey = map.keys.any { it is String && it in TARGET_APPS }
                                val hasFuncKeyVal = map.values.any { v ->
                                    (v is Collection<*> && v.any { pkgFuncKeyClass.isInstance(it) }) ||
                                        pkgFuncKeyClass.isInstance(v)
                                }

                                if (hasTargetPkgKey || hasFuncKeyVal) {
                                    logOnce(
                                        "map_${clazz.simpleName}_$mName",
                                        "[VT] Map ${clazz.simpleName}.$mName -> keys=${map.keys.take(10)}"
                                    )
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
                                }
                            }
                        })
                    }

                    // 4. Pantau & buka kunci cek paket/fitur untuk WhatsApp, Instagram, TikTok
                    if (params.any { it == String::class.java } && !isNegativeMethod(mName)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val pkgArg = param.args.firstOrNull { it is String && it in TARGET_APPS } as? String
                                    ?: return
                                logOnce(
                                    "pkg_call_${clazz.simpleName}_${mName}_$pkgArg",
                                    "[VT] PkgCall ${clazz.simpleName}.$mName($pkgArg) = ${param.result}"
                                )
                                if (isBoolReturn && params.size == 1) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 5. Log cek fitur/hardware pada kelas VSET* / Feature* / Support*
                    if (isVsetOrFeatureClass && isBoolReturn && params.isEmpty()) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                logOnce(
                                    "vset_${clazz.simpleName}_$mName",
                                    "[VT][VSET] ${clazz.simpleName}.$mName() = ${param.result}"
                                )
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
