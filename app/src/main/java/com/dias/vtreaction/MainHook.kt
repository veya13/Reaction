package com.dias.vtreaction

import android.view.View
import android.widget.ImageView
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

        private val TARGET_APPS = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically"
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

    private fun isAppInternalClass(cls: Class<*>): Boolean {
        val name: String = cls.name ?: return false
        if (cls.isPrimitive || cls.isArray || cls.isEnum) return false
        if (name.startsWith("android.") || name.startsWith("androidx.")) return false
        if (name.startsWith("java.") || name.startsWith("javax.")) return false
        if (name.startsWith("kotlin.") || name.startsWith("kotlinx.")) return false
        if (name.startsWith("com.google.")) return false
        return true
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

        // 3. Hook seluruh kelas pengelola fitur & database (s4.*, f4.*, a4.*, floating.view.h/s)
        val candidateNames = listOf(
            "s4.b", "s4.c", "s4.d", "s4.e", "s4.f", "s4.g", "s4.h", "s4.i", "s4.j", "s4.l",
            "f4.p", "a4.b", "i4.a", "q4.a",
            "com.samsung.android.vtcamerasettings.floating.view.h",
            "com.samsung.android.vtcamerasettings.floating.view.s"
        )

        for (cName in candidateNames) {
            val clazz = XposedHelpers.findClassIfExists(cName, cl) ?: continue
            hookCandidateClass(clazz, pkgFuncKeyClass, sevenFuncKeys, booleanKeyClass, sevenBoolKeys)
        }
    }

    private fun hookCandidateClass(
        clazz: Class<*>,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>,
        booleanKeyClass: Class<*>,
        sevenBoolKeys: List<Any>
    ) {
        val cName: String = clazz.name ?: return
        for (method in clazz.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val res = param.result ?: return
                        val args = param.args

                        // Cek apakah pemanggilan berhubungan dengan WhatsApp/IG/TikTok atau mengembalikan data fitur
                        var hasTargetPkgArg = false
                        if (args != null) {
                            for (a in args) {
                                if (a is String && a in TARGET_APPS) {
                                    hasTargetPkgArg = true
                                }
                            }
                        }

                        if (hasTargetPkgArg) {
                            logOnce("pkgcall_${cName}_$mName", "[VT][PkgCall] $cName.$mName(${args?.toList()}) -> $res")
                        }

                        // Jika mengembalikan boolean untuk BooleanKey / PackageAllowedFunctionKey
                        if (res is Boolean && args != null) {
                            for (a in args) {
                                val eName = enumName(a)
                                if (eName != null) {
                                    logOnce("eval_${cName}_${mName}_$eName", "[VT][Eval] $cName.$mName($eName) = $res")
                                    if (eName in TARGET_BOOLEAN_KEYS || eName in TARGET_FUNC_KEYS) {
                                        param.result = true
                                    }
                                }
                            }
                        }

                        // Jika mengembalikan Collection (misal List<AllowedAppInfo> atau List<FunctionKey>)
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
                                    if (isAppInternalClass(item.javaClass)) {
                                        inspectAndPatchEntity(item, pkgFuncKeyClass, sevenFuncKeys)
                                    }
                                }
                            }

                            if (isFuncEnum || isBoolEnum || isStrList) {
                                if (isFuncEnum) merged.addAll(sevenFuncKeys)
                                if (isBoolEnum) merged.addAll(sevenBoolKeys)
                                if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                                param.result = if (res is Set<*>) merged else ArrayList(merged)
                                logOnce("col_${cName}_$mName", "[VT][Col] $cName.$mName -> ${merged.size}")
                            }
                        } else if (isAppInternalClass(res.javaClass)) {
                            // Jika mengembalikan objek DAO atau entitas AllowedAppInfo
                            inspectAndPatchEntity(res, pkgFuncKeyClass, sevenFuncKeys)
                            val rClsName: String = res.javaClass.name ?: ""
                            if (rClsName.startsWith("s4.") || rClsName.startsWith("u4.") || rClsName.startsWith("v4.")) {
                                hookDaoMethods(res.javaClass, pkgFuncKeyClass, sevenFuncKeys)
                            }
                        }

                        // Cek khusus floating.view.h untuk melihat array ImageView[] menu ikon
                        if (cName.endsWith(".floating.view.h")) {
                            val inst = param.thisObject
                            if (inst != null) {
                                logFloatingIcons(inst)
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookDaoMethods(
        daoClass: Class<*>,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>
    ) {
        val dName: String = daoClass.name ?: return
        if (!loggedKeys.add("hooked_dao_$dName")) return
        XposedBridge.log("$TAG [VT][DAO] Hooking Room DAO class: $dName")

        for (m in daoClass.declaredMethods) {
            val mName: String = m.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            try {
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val res = param.result ?: return
                        logOnce("dao_${dName}_$mName", "[VT][DAOCall] $dName.$mName(${param.args?.toList()}) -> $res")
                        if (res is Collection<*>) {
                            for (item in res) {
                                if (item != null && isAppInternalClass(item.javaClass)) {
                                    inspectAndPatchEntity(item, pkgFuncKeyClass, sevenFuncKeys)
                                }
                            }
                        } else if (isAppInternalClass(res.javaClass)) {
                            inspectAndPatchEntity(res, pkgFuncKeyClass, sevenFuncKeys)
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun inspectAndPatchEntity(
        entity: Any,
        pkgFuncKeyClass: Class<*>,
        sevenFuncKeys: List<Any>
    ) {
        val cls = entity.javaClass
        val clsName: String = cls.name ?: return
        val fields = cls.declaredFields
        if (fields.isEmpty()) return

        var hasPackageField = false
        var trueBoolCount = 0
        var falseBoolCount = 0

        for (f in fields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try {
                f.isAccessible = true
                val v = f.get(entity)
                if (v is String && (v in TARGET_APPS || v == "com.android.chrome")) {
                    hasPackageField = true
                } else if (v is Boolean) {
                    if (v) trueBoolCount++ else falseBoolCount++
                }
            } catch (_: Throwable) {
            }
        }

        // Jika objek ini adalah entitas profil aplikasi (punya nama paket atau kombinasi boolean fitur 3 true + beberapa false)
        if (hasPackageField || (trueBoolCount >= 2 && falseBoolCount >= 2)) {
            for (f in fields) {
                if (Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val fName: String = f.name ?: "f"
                    val v = f.get(entity)
                    logOnce("ent_${clsName}_$fName", "[VT][Entity] $clsName.$fName = $v")

                    if (v is Boolean && !v) {
                        val lower: String = fName.lowercase()
                        if (lower.indexOf("disable") < 0 && lower.indexOf("block") < 0 && lower.indexOf("black") < 0) {
                            f.setBoolean(entity, true)
                            logOnce("entfix_${clsName}_$fName", "[VT][EntityFix] $clsName.$fName -> true")
                        }
                    } else if (v is String && v.indexOf("background") >= 0 && v.indexOf("autoFraming") >= 0) {
                        var updated: String = v
                        for (extra in EXTRA_FUNC_STRINGS) {
                            if (updated.indexOf(extra) < 0) {
                                val trimmed: String = updated.trim()
                                updated = if (trimmed.endsWith("]")) {
                                    trimmed.substring(0, trimmed.length - 1) + ",\"$extra\"]"
                                } else {
                                    "$updated,$extra"
                                }
                            }
                        }
                        if (updated != v) {
                            f.set(entity, updated)
                            logOnce("entfix_${clsName}_$fName", "[VT][EntityFix] $clsName.$fName -> $updated")
                        }
                    } else if (v is Collection<*>) {
                        val merged = LinkedHashSet<Any>()
                        var isFuncEnum = false
                        var isStrList = false
                        for (item in v) {
                            if (item != null) {
                                merged.add(item)
                                if (pkgFuncKeyClass.isInstance(item)) isFuncEnum = true
                                if (item == "background" || item == "autoFraming") isStrList = true
                            }
                        }
                        if (isFuncEnum || isStrList) {
                            if (isFuncEnum) merged.addAll(sevenFuncKeys)
                            if (isStrList) merged.addAll(EXTRA_FUNC_STRINGS)
                            val replacement: Any = if (v is Set<*>) merged else ArrayList(merged)
                            f.set(entity, replacement)
                            logOnce("entfix_${clsName}_$fName", "[VT][EntityFix] $clsName.$fName -> ${merged.size}")
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun logFloatingIcons(hObj: Any) {
        for (f in hObj.javaClass.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try {
                f.isAccessible = true
                val v = f.get(hObj)
                if (v is Array<*>) {
                    val fName: String = f.name ?: "arr"
                    val summary = StringBuilder()
                    for (i in v.indices) {
                        val el = v[i]
                        if (el is ImageView) {
                            val vis = el.visibility
                            val desc = el.contentDescription
                            summary.append("[$i:vis=$vis,desc=$desc] ")
                        }
                    }
                    if (summary.isNotEmpty()) {
                        logOnce("h_icons_$fName", "[VT][Icons] floating.view.h.$fName -> $summary")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
