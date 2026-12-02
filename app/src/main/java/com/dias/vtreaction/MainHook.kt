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

    private fun appendFeatureToString(raw: String, extra: String): String {
        if (raw.indexOf(extra) >= 0) return raw
        val trimmed: String = raw.trim()
        return if (trimmed.endsWith("]")) {
            val prefix: String = trimmed.substring(0, trimmed.length - 1)
            "$prefix,\"$extra\"]"
        } else if (trimmed.isEmpty()) {
            extra
        } else {
            "$trimmed,$extra"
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

        // 3. Hook s4.e dan cetak pemanggilnya dalam 1 baris agar tidak terlipat di Vector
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
                                        logStackSingleLine("caller_s4e_$mName", "Caller of s4.e.$mName")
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

        // 4. Hook DAO n3.f (dan seluruh kelas di paket n3.*) yang memegang tabel AllowedAppInfo
        val n3fClass = XposedHelpers.findClassIfExists("n3.f", cl)
        if (n3fClass != null) {
            hookDaoClass(n3fClass, pkgFuncKeyClass, sevenFuncKeys, booleanKeyClass, sevenBoolKeys)
        }

        // 5. Hook s4.l (RoomDatabase) & pantau hasil s4.l.k(Map, boolean, PackageAllowedFunctionKey)
        val s4lClass = XposedHelpers.findClassIfExists("s4.l", cl)
        if (s4lClass != null) {
            for (method in s4lClass.declaredMethods) {
                val mName: String = method.name ?: continue
                if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
                if (Modifier.isAbstract(method.modifiers)) continue

                try {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val args = param.args
                            val res = param.result

                            // Jika return value adalah objek DAO dari paket n3.*, langsung hook kelasnya
                            if (res != null) {
                                val rClsName: String = res.javaClass.name ?: ""
                                if (rClsName.startsWith("n3.")) {
                                    hookDaoClass(
                                        res.javaClass,
                                        pkgFuncKeyClass,
                                        sevenFuncKeys,
                                        booleanKeyClass,
                                        sevenBoolKeys
                                    )
                                }
                            }

                            // Pantau semua pemanggilan s4.l.k dan isi Map argumen pertamanya
                            if (mName == "k" && args != null && args.isNotEmpty()) {
                                val firstArg = args[0]
                                val thirdArg = if (args.size >= 3) args[2] else null
                                logOnce(
                                    "s4lk_${thirdArg}_${firstArg?.javaClass?.simpleName}",
                                    "[VT][S4LK] arg0=$firstArg | arg2=$thirdArg | res=$res"
                                )
                            }

                            val patched = patchReturnValue(
                                res,
                                pkgFuncKeyClass,
                                sevenFuncKeys,
                                booleanKeyClass,
                                sevenBoolKeys,
                                "s4.l.$mName"
                            )
                            if (patched !== res) {
                                param.result = patched
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun hookDaoClass(
        daoClass: Class<*>,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Any>
    ) {
        val dName: String = daoClass.name ?: return
        if (!loggedKeys.add("hook_dao_$dName")) return
        XposedBridge.log("$TAG [VT][DAO] Hooking $dName")

        for (method in daoClass.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val res = param.result ?: return
                        val argsStr = param.args?.toList()?.toString() ?: "[]"
                        logOnce("dao_${dName}_${mName}_$argsStr", "[VT][DAORes] $dName.$mName($argsStr) -> $res")

                        val patched = patchReturnValue(
                            res,
                            pkgFuncKeyClass,
                            sevenFuncKeys,
                            booleanKeyClass,
                            sevenBoolKeys,
                            "$dName.$mName"
                        )
                        if (patched !== res) {
                            param.result = patched
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun patchReturnValue(
        res: Any?,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Any>,
        sourceLabel: String
    ): Any? {
        if (res == null) return null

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
                    if (item == "background" || item == "beauty" || item == "autoFraming") isStrList = true
                    patchEntityObject(item, pkgFuncKeyClass, sevenFuncKeys)
                }
            }

            if (isFuncEnum || isBoolEnum || isStrList) {
                if (isFuncEnum) merged.addAll(sevenFuncKeys)
                if (isBoolEnum) merged.addAll(sevenBoolKeys)
                if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                logOnce("patch_col_$sourceLabel", "[VT][Patch] Expanded Collection in $sourceLabel -> ${merged.size}")
                return if (res is Set<*>) merged else ArrayList(merged)
            }
            return res
        }

        if (res is String) {
            val strVal: String = res
            if (strVal.indexOf("background") >= 0 && (strVal.indexOf("beauty") >= 0 || strVal.indexOf("autoFraming") >= 0)) {
                var updated: String = strVal
                for (extra in EXTRA_FUNC_STRINGS) {
                    updated = appendFeatureToString(updated, extra)
                }
                if (updated != strVal) {
                    logOnce("patch_str_$sourceLabel", "[VT][Patch] Expanded String in $sourceLabel -> $updated")
                    return updated
                }
            }
            return res
        }

        patchEntityObject(res, pkgFuncKeyClass, sevenFuncKeys)
        return res
    }

    private fun patchEntityObject(
        entity: Any,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>
    ) {
        val cls = entity.javaClass
        val clsName: String = cls.name ?: return
        if (cls.isPrimitive || cls.isArray || cls.isEnum) return
        if (clsName.startsWith("android.") || clsName.startsWith("androidx.") ||
            clsName.startsWith("java.") || clsName.startsWith("kotlin.")
        ) {
            return
        }

        for (f in cls.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try {
                f.isAccessible = true
                val fName: String = f.name ?: "f"
                val v = f.get(entity) ?: continue
                logOnce("ent_${clsName}_$fName", "[VT][Entity] $clsName.$fName (${v.javaClass.simpleName}) = $v")

                if (v is String) {
                    val strVal: String = v
                    if (strVal.indexOf("background") >= 0 && (strVal.indexOf("beauty") >= 0 || strVal.indexOf("autoFraming") >= 0)) {
                        var updated: String = strVal
                        for (extra in EXTRA_FUNC_STRINGS) {
                            updated = appendFeatureToString(updated, extra)
                        }
                        if (updated != strVal) {
                            f.set(entity, updated)
                            logOnce("entfix_${clsName}_$fName", "[VT][EntityFix] $clsName.$fName -> $updated")
                        }
                    }
                } else if (v is Collection<*>) {
                    val merged = LinkedHashSet<Any>()
                    var isFuncEnum = false
                    var isStrList = false
                    for (item in v) {
                        if (item != null) {
                            merged.add(item)
                            if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                            if (item == "background" || item == "beauty" || item == "autoFraming") isStrList = true
                        }
                    }
                    if (isFuncEnum || isStrList) {
                        if (isFuncEnum) merged.addAll(sevenFuncKeys)
                        if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                        val replacement: Any = if (v is Set<*>) merged else ArrayList(merged)
                        f.set(entity, replacement)
                        logOnce("entfix_${clsName}_$fName", "[VT][EntityFix] $clsName.$fName -> ${merged.size}")
                    }
                } else if (v is Boolean && !v) {
                    val lower: String = fName.lowercase()
                    if (lower.indexOf("disable") < 0 && lower.indexOf("block") < 0 && lower.indexOf("black") < 0) {
                        f.setBoolean(entity, true)
                        logOnce("entfix_${clsName}_$fName", "[VT][EntityFix] $clsName.$fName -> true")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun logStackSingleLine(key: String, label: String) {
        if (!loggedKeys.add(key)) return
        val stack = Thread.currentThread().stackTrace
        val parts = ArrayList<String>()
        for (el in stack) {
            val cls: String = el.className ?: continue
            if (cls.startsWith("dalvik.") || cls.startsWith("java.") ||
                cls.startsWith("de.robv.") || cls.startsWith("com.dias.")
            ) {
                continue
            }
            parts.add("$cls.${el.methodName}(${el.lineNumber})")
            if (parts.size >= 8) break
        }
        XposedBridge.log("$TAG [VT][Stack] $label: ${parts.joinToString(" <- ")}")
    }
}
