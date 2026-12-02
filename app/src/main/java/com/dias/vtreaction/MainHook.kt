package com.dias.vtreaction

import dalvik.system.DexFile
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Array as JavaArray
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

        private val DESIRED_SEVEN_NAMES = setOf(
            "PACKAGE_AVAILABLE_FUNCTION_BACKGROUND",
            "PACKAGE_AVAILABLE_FUNCTION_AUTO_FRAMING",
            "PACKAGE_AVAILABLE_FUNCTION_BEAUTY",
            "PACKAGE_AVAILABLE_FUNCTION_COLOR_TONE",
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
        hookPackageAllowedFunctions(lpparam)
    }

    private fun isNegativeOrFallbackMethod(name: String): Boolean {
        return name.contains("Disable", true) ||
            name.contains("Block", true) ||
            name.contains("Black", true) ||
            name.contains("Restrict", true) ||
            name.contains("Exclude", true) ||
            name.contains("Hide", true) ||
            name.contains("Only", true) ||
            name.contains("Low", true) ||
            name.contains("Lite", true) ||
            name.contains("Legacy", true) ||
            name.contains("Basic", true) ||
            name.contains("Limit", true)
    }

    private fun isExplicitPositiveFeatureMethod(name: String): Boolean {
        val hasPrefix = name.startsWith("is", true) ||
            name.startsWith("has", true) ||
            name.startsWith("can", true) ||
            name.startsWith("support", true)
        if (!hasPrefix) return false

        val positiveKeywords = listOf(
            "Reaction",
            "ColorTone",
            "LightUp",
            "ShowOnlyMe",
            "ShowMe",
            "AutoFraming",
            "Beauty",
            "Gesture"
        )
        return positiveKeywords.any { name.contains(it, ignoreCase = true) }
    }

    @Suppress("DEPRECATION")
    private fun hookPackageAllowedFunctions(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)
        if (pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: PackageAllowedFunctionKey not found!")
            return
        }

        val allFunctionKeys = pkgFuncKeyClass.enumConstants?.toList().orEmpty()
        val sevenDesiredKeys = allFunctionKeys.filter { it.toString() in DESIRED_SEVEN_NAMES }
        XposedBridge.log("$TAG [VT] Target 7 keys (${sevenDesiredKeys.size}): $sevenDesiredKeys")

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
                val isFeaturePkg = clazz.name.startsWith("$VT_PKG.feature.")

                for (method in clazz.declaredMethods) {
                    val retType = method.returnType
                    val params = method.parameterTypes
                    val mName = method.name
                    val isBoolReturn = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java

                    // 1. Hook method yang menerima PackageAllowedFunctionKey & mengembalikan Boolean
                    val enumParamIdx = params.indexOf(pkgFuncKeyClass)
                    if (enumParamIdx >= 0 && isBoolReturn && !isNegativeOrFallbackMethod(mName)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumVal = param.args.getOrNull(enumParamIdx)?.toString() ?: return
                                logOnce(
                                    "key_bool_${clazz.simpleName}_${mName}_$enumVal",
                                    "[VT] ${clazz.simpleName}.$mName($enumVal) orig=${param.result}"
                                )
                                if (enumVal in DESIRED_SEVEN_NAMES) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 2. Hook method yang mengembalikan Collection<PackageAllowedFunctionKey>
                    if (Collection::class.java.isAssignableFrom(retType)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val res = param.result as? Collection<*> ?: return
                                val hasKey = res.any { pkgFuncKeyClass.isInstance(it) }
                                val pkgArg = param.args.firstOrNull { it is String } as? String
                                val isTargetPkgQuery = pkgArg != null && pkgArg in TARGET_APPS &&
                                    (mName.contains("Function", true) || mName.contains("Allow", true) || mName.contains("Available", true))

                                if (hasKey || isTargetPkgQuery) {
                                    val merged = LinkedHashSet<Any>(res.filterNotNull())
                                    merged.addAll(sevenDesiredKeys)
                                    param.result = if (res is Set<*>) merged else ArrayList(merged)
                                    logOnce(
                                        "col_${clazz.simpleName}_$mName",
                                        "[VT] Expanded Collection ${clazz.simpleName}.$mName(${param.args.toList()}) -> ${merged.size} keys"
                                    )
                                }
                            }
                        })
                    }

                    // 3. Hook method yang mengembalikan Array PackageAllowedFunctionKey[]
                    if (retType.isArray && retType.componentType == pkgFuncKeyClass) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val arr = param.result as? Array<*> ?: return
                                val merged = LinkedHashSet<Any>(arr.filterNotNull())
                                merged.addAll(sevenDesiredKeys)
                                val newArr = JavaArray.newInstance(pkgFuncKeyClass, merged.size) as Array<Any?>
                                merged.forEachIndexed { idx, item -> newArr[idx] = item }
                                param.result = newArr
                                logOnce(
                                    "arr_${clazz.simpleName}_$mName",
                                    "[VT] Expanded Array ${clazz.simpleName}.$mName(${param.args.toList()}) -> ${merged.size} keys"
                                )
                            }
                        })
                    }

                    // 4. Pantau semua Boolean di paket .feature.* tanpa memaksa true secara buta
                    if (isFeaturePkg && isBoolReturn) {
                        val forceTrue = !isNegativeOrFallbackMethod(mName) &&
                            isExplicitPositiveFeatureMethod(mName)
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                logOnce(
                                    "feat_${clazz.simpleName}_$mName",
                                    "[VT][Feat] ${clazz.simpleName}.$mName(${param.args.toList()}) = ${param.result} (forced=$forceTrue)"
                                )
                                if (forceTrue) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 5. Whitelist package khusus WhatsApp, Instagram, TikTok
                    if (params.size == 1 && params[0] == String::class.java &&
                        isBoolReturn && !isNegativeOrFallbackMethod(mName)
                    ) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun beforeHookedMethod(param: MethodHookParam) {
                                val pkgArg = param.args[0] as? String ?: return
                                if (pkgArg in TARGET_APPS) {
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
