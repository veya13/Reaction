package com.dias.vtreaction

import android.content.Context
import android.view.View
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

        private val EFFECT_VIEW_KEYWORDS = listOf(
            "reaction", "tone", "color", "light", "only", "me",
            "framing", "face", "beauty", "bg", "background", "effect", "menu"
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
        hookFloatingPanelViews(lpparam)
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

            val featureClasses = vtClasses.filter { it.name.startsWith("$VT_PKG.feature.") }
            XposedBridge.log("$TAG [VT] Feature classes: ${featureClasses.map { it.simpleName }}")

            for (clazz in vtClasses) {
                if (clazz == pkgFuncKeyClass) continue
                if (clazz.simpleName.contains("Country", ignoreCase = true)) continue

                val isFeaturePkg = clazz.name.startsWith("$VT_PKG.feature.")
                val referencesEnum = clazz.declaredFields.any { it.type == pkgFuncKeyClass } ||
                    clazz.declaredMethods.any {
                        it.returnType == pkgFuncKeyClass ||
                            it.parameterTypes.contains(pkgFuncKeyClass)
                    }

                if (referencesEnum && !isFeaturePkg) {
                    logOnce("ref_enum_${clazz.name}", "[VT] Enum holder class: ${clazz.name}")
                }

                for (method in clazz.declaredMethods) {
                    val retType = method.returnType
                    val params = method.parameterTypes
                    val mName = method.name
                    val isBoolReturn = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java

                    // 1. Hook boolean checks di paket .feature.* yang berparameter () atau (Context)
                    if (isFeaturePkg && isBoolReturn &&
                        (params.isEmpty() || (params.size == 1 && params[0] == Context::class.java))
                    ) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                logOnce(
                                    "feat_chk_${clazz.simpleName}_$mName",
                                    "[VT][Feat] ${clazz.simpleName}.$mName() orig=${param.result} -> true"
                                )
                                param.result = true
                            }
                        })
                    }

                    // 2. Hook method yang menerima PackageAllowedFunctionKey & mengembalikan Boolean
                    val enumParamIdx = params.indexOf(pkgFuncKeyClass)
                    if (enumParamIdx >= 0 && isBoolReturn) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumObj = param.args.getOrNull(enumParamIdx) as? Enum<*> ?: return
                                logOnce(
                                    "enum_bool_${clazz.simpleName}_${mName}_${enumObj.name}",
                                    "[VT][EnumBool] ${clazz.simpleName}.$mName(${enumObj.name}) orig=${param.result}"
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
                                        "[VT][Collection] ${clazz.simpleName}.$mName -> ${merged.size} keys"
                                    )
                                }
                            }
                        })
                    }

                    // 4. Sisipkan ke-7 kunci fungsi ke Array PackageAllowedFunctionKey[]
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
                                    "[VT][Array] ${clazz.simpleName}.$mName -> ${merged.size} keys"
                                )
                            }
                        })
                    }

                    // 5. Sisipkan ke-7 kunci fungsi ke Map per-paket (WhatsApp, Instagram, TikTok)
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
                }
            }
        }.onFailure {
            XposedBridge.log("$TAG [VT] Hook error: ${it.message}")
        }
    }

    private fun hookFloatingPanelViews(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                View::class.java,
                "setVisibility",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val view = param.thisObject as? View ?: return
                        val id = view.id
                        if (id == View.NO_ID || (id ushr 24) != 0x7f) return

                        val entryName = runCatching {
                            view.resources.getResourceEntryName(id)
                        }.getOrNull() ?: return

                        val lower = entryName.lowercase()
                        if (EFFECT_VIEW_KEYWORDS.any { lower.contains(it) }) {
                            val vis = param.args[0] as? Int ?: return
                            logOnce(
                                "view_${entryName}_$vis",
                                "[VT][View] $entryName.setVisibility($vis)"
                            )
                        }
                    }
                }
            )
        }
    }
}
