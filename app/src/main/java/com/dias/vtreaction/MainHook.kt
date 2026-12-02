package com.dias.vtreaction

import android.content.ContentResolver
import android.provider.Settings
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
        private val DESIRED_SEVEN_NAMES = setOf(
            "PACKAGE_AVAILABLE_FUNCTION_BACKGROUND",
            "PACKAGE_AVAILABLE_FUNCTION_BEAUTY",
            "PACKAGE_AVAILABLE_FUNCTION_COLOR_TONE",
            "PACKAGE_AVAILABLE_FUNCTION_AUTO_FRAMING",
            "PACKAGE_AVAILABLE_FUNCTION_REACTION",
            "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME",
            "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP"
        )

        private val POSITIVE_BOOLEAN_KEY_WORDS = listOf(
            "REACTION",
            "COLOR_TONE",
            "TONE",
            "LIGHT_UP",
            "LIGHTUP",
            "LOW_LIGHT",
            "SHOW_ONLY_ME",
            "ONLY_ME",
            "SHOW_ME",
            "AUTO_FRAMING",
            "FRAMING",
            "BEAUTY",
            "FACE",
            "BACKGROUND",
            "EFFECT",
            "GESTURE",
            "VTCAMERA",
            "VIDEO_CALL"
        )

        private val NEGATIVE_BOOLEAN_KEY_WORDS = listOf(
            "DISABLE",
            "NOT_SUPPORT",
            "UNSUPPORT",
            "BLOCK",
            "HIDE",
            "ONLY_BG",
            "BACKGROUND_ONLY",
            "LOW_END",
            "LITE",
            "LEGACY",
            "FOLD",
            "TABLET",
            "TASKBAR",
            "DEX"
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
        hookBooleanKeyAndFunctions(lpparam)
        hookSettingsAndViews(lpparam)
    }

    private fun shouldEnableBooleanKey(keyName: String): Boolean {
        val upper = keyName.uppercase()
        if (NEGATIVE_BOOLEAN_KEY_WORDS.any { upper.contains(it) }) return false
        return POSITIVE_BOOLEAN_KEY_WORDS.any { upper.contains(it) }
    }

    @Suppress("DEPRECATION")
    private fun hookBooleanKeyAndFunctions(lpparam: XC_LoadPackage.LoadPackageParam) {
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, lpparam.classLoader)
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)

        if (booleanKeyClass != null) {
            val bConstants = booleanKeyClass.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
            XposedBridge.log("$TAG [VT] BooleanKey (${bConstants.size}): ${bConstants.map { it.name }}")
        } else {
            XposedBridge.log("$TAG [VT] WARNING: BooleanKey class not found")
        }

        val allFuncConstants = pkgFuncKeyClass?.enumConstants?.filterIsInstance<Enum<*>>().orEmpty()
        val sevenDesiredKeys = allFuncConstants.filter { it.name in DESIRED_SEVEN_NAMES }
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

                    // 1. Hook method pada kelas BooleanKey yang mengembalikan boolean (misal BooleanKey.isSupported())
                    if (booleanKeyClass != null && clazz == booleanKeyClass && isBoolReturn &&
                        !Modifier.isStatic(method.modifiers) && params.isEmpty()
                    ) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val keyEnum = param.thisObject as? Enum<*> ?: return
                                val enable = shouldEnableBooleanKey(keyEnum.name)
                                logOnce(
                                    "bkey_inst_${mName}_${keyEnum.name}",
                                    "[VT][BKey] ${keyEnum.name}.$mName() orig=${param.result} -> ${if (enable) true else param.result}"
                                )
                                if (enable) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 2. Hook SEMUA method di kelas mana pun yang menerima BooleanKey & mengembalikan boolean
                    val bKeyIdx = if (booleanKeyClass != null) params.indexOf(booleanKeyClass) else -1
                    if (bKeyIdx >= 0 && isBoolReturn) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val keyEnum = param.args.getOrNull(bKeyIdx) as? Enum<*> ?: return
                                val enable = shouldEnableBooleanKey(keyEnum.name)
                                logOnce(
                                    "bkey_arg_${clazz.simpleName}_${mName}_${keyEnum.name}",
                                    "[VT][BKeyArg] ${clazz.simpleName}.$mName(${keyEnum.name}) orig=${param.result} -> ${if (enable) true else param.result}"
                                )
                                if (enable) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 3. Hook method yang menerima PackageAllowedFunctionKey & mengembalikan boolean
                    val funcIdx = if (pkgFuncKeyClass != null) params.indexOf(pkgFuncKeyClass) else -1
                    if (funcIdx >= 0 && isBoolReturn) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumObj = param.args.getOrNull(funcIdx) as? Enum<*> ?: return
                                logOnce(
                                    "fkey_bool_${clazz.simpleName}_${mName}_${enumObj.name}",
                                    "[VT][FKeyBool] ${clazz.simpleName}.$mName(${enumObj.name}) orig=${param.result}"
                                )
                                if (enumObj.name in DESIRED_SEVEN_NAMES) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 4. Sisipkan ke-7 kunci fungsi ke Collection<PackageAllowedFunctionKey>
                    if (pkgFuncKeyClass != null && Collection::class.java.isAssignableFrom(retType)) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val res = param.result as? Collection<*> ?: return
                                if (res.any { pkgFuncKeyClass.isInstance(it) }) {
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

                    // 5. Sisipkan ke-7 kunci fungsi ke Array PackageAllowedFunctionKey[]
                    if (pkgFuncKeyClass != null && retType.isArray && retType.componentType == pkgFuncKeyClass) {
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

                    // 6. Sisipkan ke-7 kunci fungsi ke Map per-paket (WhatsApp, Instagram, TikTok)
                    if (pkgFuncKeyClass != null && Map::class.java.isAssignableFrom(retType)) {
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

    private fun hookSettingsAndViews(lpparam: XC_LoadPackage.LoadPackageParam) {
        val settingsHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val key = param.args.getOrNull(1) as? String ?: return
                if (key.contains("MENU", true) || key.contains("VT", true) ||
                    key.contains("EFFECT", true) || key.contains("REACTION", true) ||
                    key.contains("LIGHT", true) || key.contains("TONE", true) ||
                    key.contains("ONLY_ME", true) || key.contains("FRAMING", true)
                ) {
                    logOnce("set_${key}_${param.result}", "[VT][Setting] $key = ${param.result}")
                }
            }
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Settings.System::class.java,
                "getInt",
                ContentResolver::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                settingsHook
            )
            XposedHelpers.findAndHookMethod(
                Settings.Global::class.java,
                "getInt",
                ContentResolver::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                settingsHook
            )
        }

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

                        val vis = param.args[0] as? Int ?: return
                        logOnce("view_${entryName}_$vis", "[VT][View] $entryName.setVisibility($vis)")
                    }
                }
            )
        }
    }
}
