package com.dias.vtreaction

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[VTReaction-S21U]"
        private const val VT_PKG = "com.samsung.android.vtcamerasettings"
        private const val BOOLEAN_KEY_CLASS =
            "com.samsung.android.vtcamerasettings.feature.BooleanKey"
        private const val PKG_FUNC_ENUM =
            "com.samsung.android.vtcamerasettings.feature.PackageAllowedFunctionKey"
        private const val PKG_INFO_CLASS =
            "com.samsung.android.vtcamerasettings.model.entity.PackagesInfo\$PackageInfo"

        private val loggedKeys = ConcurrentHashMap.newKeySet<String>()
        private val hookedClasses = ConcurrentHashMap.newKeySet<String>()
        private val clickTraceCounter = AtomicInteger(0)
        private val inIconClick = ThreadLocal<Boolean>()
        private var injectingOnlyMe = false

        private val TARGET_UI_FEATURE_KEYS = setOf(
            "BACKGROUND",
            "FACE",
            "COLOR_TONE",
            "AUTO_FRAMING",
            "REACTIONS",
            "SHOW_ONLY_ME",
            "LIGHT_UP"
        )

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

    private fun logClick(msg: String) {
        if (clickTraceCounter.incrementAndGet() <= 120) {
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

    private fun formatArg(obj: Any?): String {
        if (obj == null) return "null"
        val eName = enumName(obj)
        if (eName != null) return eName
        return obj.toString()
    }

    private fun isTargetEnumName(name: String): Boolean {
        return name in TARGET_UI_FEATURE_KEYS ||
            name in TARGET_BOOLEAN_KEYS ||
            name in TARGET_FUNC_KEYS
    }

    private fun findEnabledIconState(enumObj: Any): Any? {
        val enumCls = enumObj.javaClass
        if (!enumCls.isEnum) return null
        val constants = enumCls.enumConstants ?: return null

        val allNames = ArrayList<String>()
        for (c in constants) {
            val n = enumName(c)
            if (n != null) allNames.add(n)
        }
        logOnce("icon_enum_${enumCls.name}", "[VT][IconStateEnum] ${enumCls.name} = $allNames")

        val preferred = listOf(
            "ICON_OFF",
            "ICON_ENABLE",
            "ICON_ENABLED",
            "ICON_NORMAL",
            "ICON_DEFAULT",
            "ICON_UNSELECTED"
        )
        for (targetName in preferred) {
            for (c in constants) {
                if (c != null && enumName(c) == targetName) {
                    return c
                }
            }
        }

        for (c in constants) {
            if (c != null) {
                val n = enumName(c) ?: continue
                if (n.indexOf("DISABLE") < 0 && n.indexOf("DIM") < 0 && n.indexOf("ON") < 0 && n.indexOf("SELECT") < 0) {
                    return c
                }
            }
        }
        return null
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != VT_PKG) return

        XposedBridge.log("$TAG >>> VT Camera Process Started <<<")

        val cl = lpparam.classLoader
        val booleanKeyClass = XposedHelpers.findClassIfExists(BOOLEAN_KEY_CLASS, cl) ?: return
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, cl) ?: return

        var onlyMeBoolKey: Any? = null
        booleanKeyClass.enumConstants?.forEach { item ->
            if (item != null && enumName(item) == "SETTINGS_SEGMENTATION_ONLY_ME_MODE_MENU") {
                onlyMeBoolKey = item
            }
        }

        var onlyMeFuncKey: Any? = null
        pkgFuncKeyClass.enumConstants?.forEach { item ->
            if (item != null && enumName(item) == "PACKAGE_AVAILABLE_FUNCTION_SHOW_ONLY_ME") {
                onlyMeFuncKey = item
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

                        if (isTargetEnumName(keyName) && args[1] != true) {
                            args[1] = true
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

        // 3. Pastikan evaluator s4.e mengembalikan true
        val s4eClass = XposedHelpers.findClassIfExists("s4.e", cl)
        if (s4eClass != null) {
            for (method in s4eClass.declaredMethods) {
                if (Modifier.isAbstract(method.modifiers)) continue
                try {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (param.result !is Boolean) return
                            val args = param.args ?: return
                            for (a in args) {
                                val eName = enumName(a)
                                if (eName != null && isTargetEnumName(eName)) {
                                    param.result = true
                                }
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }

        // 4. Kunci n3.f secara presisi: t=true, n=0 (VISIBLE), s=false (ENABLED)
        val n3fClass = XposedHelpers.findClassIfExists("n3.f", cl)
        if (n3fClass != null) {
            hookN3FPrecise(n3fClass)
        }

        val s4lClass = XposedHelpers.findClassIfExists("s4.l", cl)
        if (s4lClass != null) {
            for (method in s4lClass.declaredMethods) {
                if (Modifier.isAbstract(method.modifiers)) continue
                try {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val res = param.result ?: return
                            val rCls: String = res.javaClass.name ?: ""
                            if (rCls.indexOf("n3.") == 0) {
                                hookN3FPrecise(res.javaClass)
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }

        // 5. Buka kunci status ICON_DISABLE pada model tombol l4.* (terutama l4.e)
        for (ch in 'a'..'z') {
            val l4Cls = XposedHelpers.findClassIfExists("l4.$ch", cl) ?: continue
            hookIconItemModel(l4Cls)
        }

        // 6. Hook listener & komponen floating.view.iconView.* (termasuk IconView)
        val iconViewDirect = XposedHelpers.findClassIfExists(
            "com.samsung.android.vtcamerasettings.floating.view.iconView.IconView",
            cl
        )
        if (iconViewDirect != null) {
            hookIconClass(iconViewDirect)
        }
        for (ch in 'a'..'z') {
            val icCls = XposedHelpers.findClassIfExists(
                "com.samsung.android.vtcamerasettings.floating.view.iconView.$ch",
                cl
            ) ?: continue
            hookIconClass(icCls)
        }

        // 7. Pantau controller efek (q4.a, b5.*, s4.*, r4.*, t4.*) saat ikon diketuk
        for (prefix in listOf("q4.", "b5.", "r4.", "t4.", "f4.", "s4.")) {
            for (ch in 'a'..'z') {
                val clsName = "$prefix$ch"
                if (clsName == "s4.a" || clsName == "s4.e" || clsName == "s4.l" || clsName == "t4.f") continue
                val ctrlCls = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
                hookClickFlowLogger(ctrlCls)
            }
        }

        // 8. Perluas daftar fitur pada model PackagesInfo$PackageInfo
        val pkgInfoClass = XposedHelpers.findClassIfExists(PKG_INFO_CLASS, cl)
        if (pkgInfoClass != null) {
            hookPackageInfo(pkgInfoClass)
        }
    }

    private fun hookN3FPrecise(n3fClass: Class<*>) {
        val clsName: String = n3fClass.name ?: return
        if (!hookedClasses.add("n3f_precise_$clsName")) return
        XposedBridge.log("$TAG [VT] Locked $clsName (t=true, n=0, s=false)")

        for (method in n3fClass.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val args = param.args ?: return
                        for (a in args) {
                            val eName = enumName(a)
                            if (eName != null && isTargetEnumName(eName)) {
                                val orig = param.result
                                when (mName) {
                                    "t" -> if (orig is Boolean && !orig) param.result = true
                                    "n" -> if (orig is Int && orig != 0) param.result = 0
                                    "s" -> if (orig is Boolean && orig) param.result = false
                                }
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookIconItemModel(clazz: Class<*>) {
        val cName: String = clazz.name ?: return
        if (!hookedClasses.add(cName)) return

        try {
            XposedBridge.hookAllConstructors(clazz, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val args = param.args ?: return
                    for (i in args.indices) {
                        val a = args[i] ?: continue
                        val eName = enumName(a)
                        if (eName != null && eName.indexOf("DISABLE") >= 0) {
                            val replacement = findEnabledIconState(a)
                            if (replacement != null) {
                                args[i] = replacement
                                logOnce("l4_ctor_$eName", "[VT][L4Unlock] Constructor $eName -> ${enumName(replacement)}")
                            }
                        }
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val inst = param.thisObject ?: return
                    unlockIconItemFields(inst)
                }
            })
        } catch (_: Throwable) {
        }

        for (method in clazz.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val args = param.args ?: return
                        for (i in args.indices) {
                            val a = args[i] ?: continue
                            val eName = enumName(a)
                            if (eName != null && eName.indexOf("DISABLE") >= 0) {
                                val replacement = findEnabledIconState(a)
                                if (replacement != null) {
                                    args[i] = replacement
                                    logOnce("l4_arg_${mName}_$eName", "[VT][L4Unlock] $cName.$mName arg $eName -> ${enumName(replacement)}")
                                }
                            }
                        }
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        val inst = param.thisObject
                        if (inst != null) unlockIconItemFields(inst)

                        val res = param.result ?: return
                        val eName = enumName(res)
                        if (eName != null && eName.indexOf("DISABLE") >= 0) {
                            val replacement = findEnabledIconState(res)
                            if (replacement != null) {
                                param.result = replacement
                                logOnce("l4_ret_${mName}_$eName", "[VT][L4Unlock] $cName.$mName() ret $eName -> ${enumName(replacement)}")
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun unlockIconItemFields(inst: Any) {
        val cls = inst.javaClass
        var featTag = ""
        for (f in cls.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try {
                f.isAccessible = true
                val v = f.get(inst) ?: continue
                val eName = enumName(v) ?: continue
                if (isTargetEnumName(eName)) {
                    featTag = eName
                } else if (eName.indexOf("DISABLE") >= 0) {
                    val replacement = findEnabledIconState(v)
                    if (replacement != null) {
                        f.set(inst, replacement)
                        logOnce(
                            "l4_fld_${featTag}_$eName",
                            "[VT][L4Unlock] ${cls.simpleName}($featTag).${f.name}: $eName -> ${enumName(replacement)}"
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookIconClass(clazz: Class<*>) {
        val cName: String = clazz.name ?: return
        if (!hookedClasses.add(cName)) return
        val shortName: String = clazz.simpleName ?: cName

        for (method in clazz.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (mName == "onClick") {
                            inIconClick.set(true)
                        }
                        val args = param.args ?: return
                        for (i in args.indices) {
                            val a = args[i] ?: continue
                            val eName = enumName(a)
                            if (eName != null && eName.indexOf("DISABLE") >= 0) {
                                val replacement = findEnabledIconState(a)
                                if (replacement != null) {
                                    args[i] = replacement
                                    logOnce("ic_arg_${shortName}_${mName}_$eName", "[VT][IconUnlock] $shortName.$mName arg $eName -> ${enumName(replacement)}")
                                }
                            }
                        }
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (mName == "onClick") {
                            inIconClick.set(false)
                            return
                        }
                        if (inIconClick.get() == true) {
                            val argsStr = param.args?.joinToString(", ") { formatArg(it) } ?: ""
                            logClick("[VT][IconCall] $shortName.$mName($argsStr) -> ${formatArg(param.result)}")
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookClickFlowLogger(clazz: Class<*>) {
        val cName: String = clazz.name ?: return
        if (!hookedClasses.add(cName)) return

        for (method in clazz.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (inIconClick.get() == true) {
                            val argsStr = param.args?.joinToString(", ") { formatArg(it) } ?: ""
                            logClick("[VT][Flow] $cName.$mName($argsStr) -> ${formatArg(param.result)}")
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookPackageInfo(pkgInfoClass: Class<*>) {
        try {
            XposedBridge.hookAllConstructors(pkgInfoClass, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val inst = param.thisObject ?: return
                    expandPackageInfoFields(inst)
                }
            })
        } catch (_: Throwable) {
        }

        for (method in pkgInfoClass.declaredMethods) {
            if (Modifier.isAbstract(method.modifiers)) continue
            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val res = param.result
                        if (res is Collection<*>) {
                            val merged = LinkedHashSet<Any>()
                            var isFuncList = false
                            for (item in res) {
                                if (item != null) {
                                    merged.add(item)
                                    if (item == "background" || item == "beauty" || item == "autoFraming") {
                                        isFuncList = true
                                    }
                                }
                            }
                            if (isFuncList) {
                                merged.addAll(EXTRA_FUNC_STRINGS)
                                param.result = if (res is Set<*>) merged else ArrayList(merged)
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun expandPackageInfoFields(inst: Any) {
        for (f in inst.javaClass.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try {
                f.isAccessible = true
                val v = f.get(inst)
                if (v is Collection<*>) {
                    val merged = LinkedHashSet<Any>()
                    var isFuncList = false
                    for (item in v) {
                        if (item != null) {
                            merged.add(item)
                            if (item == "background" || item == "beauty" || item == "autoFraming") {
                                isFuncList = true
                            }
                        }
                    }
                    if (isFuncList) {
                        merged.addAll(EXTRA_FUNC_STRINGS)
                        val replacement: Any = if (v is Set<*>) merged else ArrayList(merged)
                        f.set(inst, replacement)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
