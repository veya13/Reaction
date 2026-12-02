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

    private fun enumName(obj: Any?): String? {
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

        val cl = lpparam.classLoader
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, cl) ?: return
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, cl) ?: return

        val sevenBoolKeys = ArrayList<Any>()
        var onlyMeBoolKey: Any? = null
        booleanKeyClass.enumConstants?.forEach { item ->
            if (item != null) {
                val n = enumName(item)
                if (n != null && n in TARGET_BOOLEAN_KEYS) {
                    sevenBoolKeys.add(item)
                    if (n == "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU") {
                        onlyMeBoolKey = item
                    }
                }
            }
        }

        val sevenFuncKeys = ArrayList<Any>()
        var onlyMeFuncKey: Any? = null
        pkgFuncKeyClass.enumConstants?.forEach { item ->
            if (item != null) {
                val n = enumName(item)
                if (n != null && n in TARGET_FUNC_KEYS) {
                    sevenFuncKeys.add(item)
                    if (n == "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME") {
                        onlyMeFuncKey = item
                    }
                }
            }
        }

        // 1. Tambahkan "legacyOnlyMe" ke t4.f.c
        val t4fClass = XposedHelpers.findClassIfExists("t4.f", cl)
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
        val s4aClass = XposedHelpers.findClassIfExists("s4.a", cl)
        if (s4aClass != null) {
            try {
                XposedBridge.hookAllMethods(s4aClass, "accept", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val args = param.args ?: return
                        if (args.size < 2) return
                        val keyName = enumName(args[0]) ?: return

                        if (keyName in TARGET_BOOLEAN_KEYS || keyName in TARGET_FUNC_KEYS) {
                            if (args[1] != true) {
                                args[1] = true
                            }
                        }

                        val target = param.thisObject ?: return
                        if (!injectingOnlyMe) {
                            val bKey = onlyMeBoolKey
                            val fKey = onlyMeFuncKey
                            if (keyName == "SETTINGS_LIGHT_UP_MODE_MENU" && bKey != null) {
                                injectingOnlyMe = true
                                try {
                                    XposedHelpers.callMethod(target, "accept", bKey, true)
                                } catch (_: Throwable) {
                                }
                                injectingOnlyMe = false
                            } else if (keyName == "PACKAGE_AVAILABLE_FUNCTION_LIGHT_UP" && fKey != null) {
                                injectingOnlyMe = true
                                try {
                                    XposedHelpers.callMethod(target, "accept", fKey, true)
                                } catch (_: Throwable) {
                                }
                                injectingOnlyMe = false
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }

        // 3. Hook s4.e dan cetak pemanggilnya saat mengecek SETTINGS_SEGMENTATION_MODE_MENU
        val s4eClass = XposedHelpers.findClassIfExists("s4.e", cl)
        if (s4eClass != null) {
            for (method in s4eClass.declaredMethods) {
                val mName: String = method.name ?: continue
                if (Modifier.isAbstract(method.modifiers)) continue
                try {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val args = param.args ?: return
                            for (a in args) {
                                val eName = enumName(a)
                                if (eName != null) {
                                    if (eName == "SETTINGS_SEGMENTATION_MODE_MENU") {
                                        logStackOnce("caller_s4e_$mName", "Caller of s4.e.$mName")
                                    }
                                    if (eName in TARGET_BOOLEAN_KEYS || eName in TARGET_FUNC_KEYS) {
                                        if (param.result is Boolean) {
                                            param.result = true
                                        }
                                    }
                                }
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }

        // 4. Bongkar & perluas seluruh isi pengelola fitur per-aplikasi s4.l
        val s4lClass = XposedHelpers.findClassIfExists("s4.l", cl)
        if (s4lClass != null) {
            for (method in s4lClass.declaredMethods) {
                val mName: String = method.name ?: continue
                if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
                if (Modifier.isAbstract(method.modifiers)) continue

                try {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val inst = param.thisObject
                            if (inst != null) {
                                inspectAndPatchS4L(
                                    inst,
                                    pkgFuncKeyClass,
                                    sevenFuncKeys,
                                    booleanKeyClass,
                                    sevenBoolKeys
                                )
                            }

                            val args = param.args
                            val res = param.result
                            logOnce("s4l_m_$mName", "[VT][S4L] s4.l.$mName(${args?.toList()}) -> $res")

                            // Jika method s4.l mengecek apakah PackageAllowedFunctionKey diizinkan
                            if (res is Boolean && args != null) {
                                for (a in args) {
                                    val eName = enumName(a)
                                    if (eName != null && (eName in TARGET_FUNC_KEYS || eName in TARGET_BOOLEAN_KEYS)) {
                                        param.result = true
                                        logOnce("s4l_bool_$eName", "[VT][S4LFix] s4.l.$mName($eName) -> true")
                                    }
                                }
                            }

                            // Jika method s4.l mengembalikan Collection fitur atau nama fitur
                            if (res is Collection<*>) {
                                val merged = LinkedHashSet<Any>()
                                var isFuncEnum = false
                                var isBoolEnum = false
                                var isStrList = false
                                for (item in res) {
                                    if (item != null) {
                                        merged.add(item)
                                        if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                                        if (booleanKeyClass.isInstance(item)) isBoolEnum = true
                                        if (item == "background" || item == "autoFraming") isStrList = true
                                    }
                                }
                                if (isFuncEnum || isBoolEnum || isStrList) {
                                    if (isFuncEnum) merged.addAll(sevenFuncKeys)
                                    if (isBoolEnum) merged.addAll(sevenBoolKeys)
                                    if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                                    param.result = if (res is Set<*>) merged else ArrayList(merged)
                                    logOnce("s4l_col_$mName", "[VT][S4LFix] s4.l.$mName -> ${merged.size} items")
                                }
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun inspectAndPatchS4L(
        s4lObj: Any,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Any>
    ) {
        for (f in s4lObj.javaClass.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try {
                f.isAccessible = true
                val fName: String = f.name ?: "f"
                val v = f.get(s4lObj) ?: continue
                logOnce("s4l_fld_$fName", "[VT][S4LField] s4.l.$fName (${v.javaClass.simpleName}) = $v")

                if (v is Map<*, *>) {
                    @Suppress("UNCHECKED_CAST")
                    val mutableMap = v as? MutableMap<Any?, Any?> ?: continue
                    var patchedCount = 0
                    for ((k, mapVal) in mutableMap.entries.toList()) {
                        // Kasus 1: Map<PackageAllowedFunctionKey, Boolean>
                        if (k != null && pkgFuncKeyClass.isInstance(k) && mapVal is Boolean && !mapVal) {
                            val kName = enumName(k)
                            if (kName != null && kName in TARGET_FUNC_KEYS) {
                                mutableMap[k] = true
                                patchedCount++
                            }
                        }
                        // Kasus 2: Map<String, Collection<PackageAllowedFunctionKey>>
                        if (mapVal is Collection<*>) {
                            val merged = LinkedHashSet<Any>()
                            var isFuncEnum = false
                            var isStrList = false
                            for (item in mapVal) {
                                if (item != null) {
                                    merged.add(item)
                                    if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                                    if (item == "background" || item == "autoFraming") isStrList = true
                                }
                            }
                            if (isFuncEnum || isStrList) {
                                if (isFuncEnum) merged.addAll(sevenFuncKeys)
                                if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                                mutableMap[k] = if (mapVal is Set<*>) merged else ArrayList(merged)
                                patchedCount++
                            }
                        }
                    }
                    if (patchedCount > 0) {
                        logOnce("s4l_mapfix_$fName", "[VT][S4LFix] Patched Map s4.l.$fName ($patchedCount entries)")
                    }
                } else if (v is Collection<*>) {
                    val merged = LinkedHashSet<Any>()
                    var isFuncEnum = false
                    var isBoolEnum = false
                    var isStrList = false
                    for (item in v) {
                        if (item != null) {
                            merged.add(item)
                            if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                            if (booleanKeyClass.isInstance(item)) isBoolEnum = true
                            if (item == "background" || item == "autoFraming") isStrList = true
                        }
                    }
                    if (isFuncEnum || isBoolEnum || isStrList) {
                        if (isFuncEnum) merged.addAll(sevenFuncKeys)
                        if (isBoolEnum) merged.addAll(sevenBoolKeys)
                        if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                        val replacement: Any = if (v is Set<*>) merged else ArrayList(merged)
                        f.set(s4lObj, replacement)
                        logOnce("s4l_colfix_$fName", "[VT][S4LFix] Patched Collection s4.l.$fName -> ${merged.size}")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun logStackOnce(key: String, label: String) {
        if (!loggedKeys.add(key)) return
        val stack = Thread.currentThread().stackTrace
        val sb = StringBuilder("$TAG [VT][Stack] $label:\n")
        var count = 0
        for (el in stack) {
            val cls: String = el.className ?: continue
            if (cls.startsWith("dalvik.") || cls.startsWith("java.") || cls.startsWith("de.robv.") || cls.startsWith("com.dias.")) {
                continue
            }
            sb.append("   at $cls.${el.methodName}(${el.fileName}:${el.lineNumber})\n")
            count++
            if (count >= 8) break
        }
        XposedBridge.log(sb.toString())
    }
}
