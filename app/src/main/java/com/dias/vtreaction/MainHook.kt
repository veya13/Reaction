package com.dias.vtreaction

import android.view.View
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

        private val DESIRED_FUNC_STRING_IDS = setOf(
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
    }

    private fun logOnce(key: String, msg: String) {
        if (loggedKeys.add(key)) {
            XposedBridge.log("$TAG $msg")
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != VT_PKG) return

        XposedBridge.log("$TAG >>> VT Camera Process Started <<<")
        hookKotlinErasedFeatureChecks(lpparam)
        hookViews(lpparam)
    }

    @Suppress("DEPRECATION")
    private fun hookKotlinErasedFeatureChecks(lpparam: XC_LoadPackage.LoadPackageParam) {
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, lpparam.classLoader)
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)

        if (booleanKeyClass == null || pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: Enum classes missing")
            return
        }

        val bInterfaces = booleanKeyClass.interfaces.toList()
        val fInterfaces = pkgFuncKeyClass.interfaces.toList()
        XposedBridge.log("$TAG [VT] BooleanKey interfaces: ${bInterfaces.map { it.name }}")
        XposedBridge.log("$TAG [VT] PkgFuncKey interfaces: ${fInterfaces.map { it.name }}")

        // Tipe parameter yang dapat menerima BooleanKey atau PackageAllowedFunctionKey (termasuk interface Kotlin)
        val assignableKeyParamTypes = buildSet<Class<*>> {
            add(booleanKeyClass)
            add(pkgFuncKeyClass)
            add(Enum::class.java)
            addAll(bInterfaces)
            addAll(fInterfaces)
        }

        val allFuncConstants = pkgFuncKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenDesiredKeys = allFuncConstants.filter { it.name in DESIRED_SEVEN_FUNC_KEYS }

        // Hook method internal pada BooleanKey sendiri (jika nilai boolean disimpan di dalam enum)
        for (method in booleanKeyClass.declaredMethods) {
            if (method.name in IGNORED_METHODS || Modifier.isStatic(method.modifiers)) continue
            val ret = method.returnType
            if (ret == Boolean::class.javaPrimitiveType || ret == Boolean::class.java || ret == Any::class.java) {
                runCatching {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val keyEnum = param.thisObject as? Enum<*> ?: return
                            if (param.result is Boolean) {
                                logOnce(
                                    "bkey_self_${method.name}_${keyEnum.name}",
                                    "[VT][BKeySelf] ${keyEnum.name}.${method.name}() = ${param.result}"
                                )
                                if (keyEnum.name in TARGET_BOOLEAN_KEYS) {
                                    param.result = true
                                }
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

            var hookedCount = 0

            for (clazz in vtClasses) {
                if (clazz == booleanKeyClass || clazz == pkgFuncKeyClass) continue

                for (method in clazz.declaredMethods) {
                    val mName = method.name
                    if (mName in IGNORED_METHODS) continue

                    val retType = method.returnType
                    val params = method.parameterTypes

                    // 1. Tangkap evaluasi BooleanKey & PackageAllowedFunctionKey (termasuk yang return Object karena generics Kotlin)
                    val acceptsKeyInterface = params.any { it in assignableKeyParamTypes }
                    val canReturnBoolean = retType == Boolean::class.javaPrimitiveType ||
                        retType == Boolean::class.java ||
                        retType == Any::class.java

                    if (acceptsKeyInterface && canReturnBoolean) {
                        runCatching {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    val res = param.result
                                    if (res !is Boolean) return

                                    val args = param.args ?: return
                                    for (arg in args) {
                                        if (arg == null) continue
                                        if (booleanKeyClass.isInstance(arg)) {
                                            val keyName = (arg as Enum<*>).name
                                            logOnce(
                                                "bkey_eval_${clazz.simpleName}_${mName}_$keyName",
                                                "[VT][BKeyEval] ${clazz.simpleName}.$mName($keyName) orig=$res"
                                            )
                                            if (keyName in TARGET_BOOLEAN_KEYS) {
                                                param.result = true
                                            }
                                        } else if (pkgFuncKeyClass.isInstance(arg)) {
                                            val funcName = (arg as Enum<*>).name
                                            logOnce(
                                                "fkey_eval_${clazz.simpleName}_${mName}_$funcName",
                                                "[VT][FKeyEval] ${clazz.simpleName}.$mName($funcName) orig=$res"
                                            )
                                            if (funcName in DESIRED_SEVEN_FUNC_KEYS) {
                                                param.result = true
                                            }
                                        }
                                    }
                                }
                            })
                            hookedCount++
                        }
                    }

                    // 2. Tangkap Collection yang mengembalikan PackageAllowedFunctionKey atau ID string ("background", "beauty", dst.)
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
                                            "col_enum_${clazz.simpleName}_$mName",
                                            "[VT][ColEnum] ${clazz.simpleName}.$mName -> ${merged.size}"
                                        )
                                    } else if (res.contains("background") && res.contains("autoFraming")) {
                                        val merged = LinkedHashSet<Any>(res.filterNotNull())
                                        merged.addAll(DESIRED_FUNC_STRING_IDS)
                                        param.result = if (res is Set<*>) merged else ArrayList(merged)
                                        logOnce(
                                            "col_str_${clazz.simpleName}_$mName",
                                            "[VT][ColStr] ${clazz.simpleName}.$mName -> $merged"
                                        )
                                    }
                                }
                            })
                        }
                    }

                    // 3. Tangkap Array PackageAllowedFunctionKey[]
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
                                        "arr_${clazz.simpleName}_$mName",
                                        "[VT][Array] ${clazz.simpleName}.$mName -> ${merged.size}"
                                    )
                                }
                            })
                        }
                    }

                    // 4. Tangkap Map konfigurasi aplikasi (WhatsApp, Instagram, TikTok)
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
                                            "map_${clazz.simpleName}_$mName",
                                            "[VT][Map] Expanded ${clazz.simpleName}.$mName"
                                        )
                                    }
                                }
                            })
                        }
                    }
                }
            }

            XposedBridge.log("$TAG [VT] Hooked $hookedCount erased feature evaluation methods")
        }.onFailure {
            XposedBridge.log("$TAG [VT] Scan error: ${it.message}")
        }
    }

    private fun hookViews(lpparam: XC_LoadPackage.LoadPackageParam) {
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

                        if (entryName.startsWith("popup_view_") || entryName.contains("menu", true)) {
                            val vis = param.args[0] as? Int ?: return
                            logOnce("view_${entryName}_$vis", "[VT][View] $entryName.setVisibility($vis)")
                        }
                    }
                }
            )
        }
    }
}
