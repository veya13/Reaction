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
        private val clickLogCounter = AtomicInteger(0)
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
        if (clickLogCounter.incrementAndGet() <= 80) {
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
        if (obj is View) {
            return "${obj.javaClass.simpleName}(id=${obj.id},vis=${obj.visibility},en=${obj.isEnabled},clk=${obj.hasOnClickListeners()})"
        }
        return obj.toString()
    }

    private fun isTargetEnumName(name: String): Boolean {
        return name in TARGET_UI_FEATURE_KEYS ||
            name in TARGET_BOOLEAN_KEYS ||
            name in TARGET_FUNC_KEYS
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

        // 4. Atur n3.f: t=true, n=0 (VISIBLE), s=false (ENABLED)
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
                            if (rCls.startsWith("n3.")) {
                                hookN3FPrecise(res.javaClass)
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }

        // 5. Periksa & aktifkan parent container dari 8 tombol di floating.view.h, serta lacak method kliknya
        val viewHClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.vtcamerasettings.floating.view.h",
            cl
        )
        if (viewHClass != null) {
            hookFloatingViewH(viewHClass)
        }

        val viewSClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.vtcamerasettings.floating.view.s",
            cl
        )
        if (viewSClass != null) {
            hookViewController(viewSClass, "ViewS")
        }

        val viewNClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.vtcamerasettings.floating.view.n",
            cl
        )
        if (viewNClass != null) {
            hookViewController(viewNClass, "ViewN")
        }

        // 6. Pantau View.setOnClickListener untuk menangkap lambda listener milik floating.view.*
        try {
            XposedHelpers.findAndHookMethod(
                View::class.java,
                "setOnClickListener",
                View.OnClickListener::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val listener = param.args?.getOrNull(0) ?: return
                        val lCls: String = listener.javaClass.name ?: return
                        if (lCls.startsWith("com.samsung.android.vtcamerasettings.floating.view.")) {
                            val v = param.thisObject as? View
                            logOnce(
                                "setclk_${lCls}_${v?.id}",
                                "[VT][SetClick] view=${v?.javaClass?.simpleName}(id=${v?.id}) -> listener=$lCls"
                            )
                            hookListenerClass(listener.javaClass)
                        }
                    }
                }
            )
        } catch (_: Throwable) {
        }

        // 7. Perluas daftar fitur pada model PackagesInfo$PackageInfo
        val pkgInfoClass = XposedHelpers.findClassIfExists(PKG_INFO_CLASS, cl)
        if (pkgInfoClass != null) {
            hookPackageInfo(pkgInfoClass)
        }
    }

    private fun hookN3FPrecise(n3fClass: Class<*>) {
        val clsName: String = n3fClass.name ?: return
        if (!loggedKeys.add("hooked_precise_$clsName")) return
        XposedBridge.log("$TAG [VT] Hooked $clsName (t=true, n=0, s=false)")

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

    private fun hookFloatingViewH(viewHClass: Class<*>) {
        for (method in viewHClass.declaredMethods) {
            val mName: String = method.name ?: continue
            if (mName == "equals" || mName == "hashCode" || mName == "toString") continue
            if (Modifier.isAbstract(method.modifiers)) continue

            try {
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val argsStr = param.args?.joinToString(", ") { formatArg(it) } ?: ""
                        logClick("[VT][ViewHCall] $mName($argsStr) -> ${formatArg(param.result)}")

                        val inst = param.thisObject ?: return
                        for (f in inst.javaClass.declaredFields) {
                            if (Modifier.isStatic(f.modifiers)) continue
                            try {
                                f.isAccessible = true
                                val v = f.get(inst)
                                if (v is Array<*>) {
                                    val fName: String = f.name ?: "arr"
                                    val sb = StringBuilder()
                                    for (i in v.indices) {
                                        val el = v[i]
                                        if (el is ImageView) {
                                            val parentView = el.parent as? View
                                            if (parentView != null) {
                                                if (!parentView.isEnabled) parentView.isEnabled = true
                                                if (!parentView.isClickable) parentView.isClickable = true
                                                if (parentView.alpha < 1.0f) parentView.alpha = 1.0f
                                                sb.append(
                                                    "[$i:pVis=${parentView.visibility},pEn=${parentView.isEnabled},pClk=${parentView.hasOnClickListeners()}] "
                                                )
                                            }
                                        }
                                    }
                                    if (sb.isNotEmpty()) {
                                        logOnce("vh_parent_$fName", "[VT][ParentBtn] $fName -> $sb")
                                    }
                                }
                            } catch (_: Throwable) {
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookViewController(clazz: Class<*>, label: String) {
        for (method in clazz.declaredMethods) {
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
                                logClick("[VT][$label] $mName($eName) -> ${formatArg(param.result)}")
                                if (param.result is Boolean && param.result == false) {
                                    param.result = true
                                }
                            }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
    }

    private fun hookListenerClass(listenerClass: Class<*>) {
        val lName: String = listenerClass.name ?: return
        if (!loggedKeys.add("hook_listener_$lName")) return
        try {
            XposedBridge.hookAllMethods(listenerClass, "onClick", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val v = param.args?.getOrNull(0) as? View
                    logClick("[VT][ClickPath] $lName.onClick(view=${v?.javaClass?.simpleName},id=${v?.id})")
                }
            })
        } catch (_: Throwable) {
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
