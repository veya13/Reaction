package com.dias.vtreaction

import android.os.Build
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

        private val ENABLED_KEYWORDS = listOf(
            "VIDEO_CALL_EFFECT",
            "VTCAMERA",
            "AUTO_FRAMING",
            "BACKGROUND_EFFECT",
            "CUSTOM_BACKGROUND",
            "FACE_EFFECT",
            "COLOR_TONE",
            "REACTION",
            "GESTURE",
            "SHOW_ME_ONLY",
            "SINGLE_PERSON",
            "LIGHT_UP",
            "LOW_LIGHT",
            "STUDIO_LIGHTING"
        )

        private val SPOOFED_STR_PROPS = mapOf(
            "ro.product.model" to "SM-S948B",
            "ro.product.system.model" to "SM-S948B",
            "ro.product.vendor.model" to "SM-S948B",
            "ro.product.device" to "pa3q",
            "ro.product.name" to "pa3qxxx",
            "ro.product.board" to "s5e9965",
            "ro.board.platform" to "s5e9965",
            "ro.hardware" to "s5e9965",
            "ro.hardware.chipname" to "s5e9965",
            "ro.chipname" to "s5e9965",
            "ro.soc.model" to "s5e9965",
            "ro.product.first_api_level" to "36",
            "ro.build.version.oneui" to "90500",
            "ro.build.version.sem" to "3601"
        )

        private val SPOOFED_INT_PROPS = mapOf(
            "ro.product.first_api_level" to 36,
            "ro.build.version.oneui" to 90500,
            "ro.build.version.sem" to 3601
        )
    }

    private fun logOnce(key: String, msg: String) {
        if (loggedKeys.add(key)) {
            XposedBridge.log("$TAG $msg")
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        hookSemFloatingFeature(lpparam)
        hookSemCscFeature(lpparam)

        if (pkg == VT_PKG) {
            XposedBridge.log("$TAG >>> VT Camera Process Started <<<")
            spoofBuildAndProps(lpparam)
            hookPackageAllowedFunctions(lpparam)
        }
    }

    private fun isNegativeMethod(name: String): Boolean {
        return name.contains("Disable", true) ||
            name.contains("Block", true) ||
            name.contains("Black", true) ||
            name.contains("Restrict", true) ||
            name.contains("Exclude", true) ||
            name.contains("Hide", true)
    }

    private fun isRelevantTag(tag: String?): Boolean {
        if (tag.isNullOrEmpty()) return false
        val upper = tag.uppercase()
        if (upper.contains("DISABLE") || upper.contains("NOT_SUPPORT")) return false
        return ENABLED_KEYWORDS.any { upper.contains(it) }
    }

    private fun spoofBuildAndProps(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.setStaticObjectField(Build::class.java, "MODEL", "SM-S948B")
            XposedHelpers.setStaticObjectField(Build::class.java, "DEVICE", "pa3q")
            XposedHelpers.setStaticObjectField(Build::class.java, "PRODUCT", "pa3qxxx")
            XposedHelpers.setStaticObjectField(Build::class.java, "BOARD", "s5e9965")
            XposedHelpers.setStaticObjectField(Build::class.java, "HARDWARE", "s5e9965")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                XposedHelpers.setStaticObjectField(Build::class.java, "SOC_MODEL", "s5e9965")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                XposedHelpers.setStaticIntField(Build.VERSION::class.java, "DEVICE_INITIAL_SDK_INT", 36)
            }
        }

        val propClasses = listOf("android.os.SystemProperties", "android.os.SemSystemProperties")
        for (clsName in propClasses) {
            val clazz = XposedHelpers.findClassIfExists(clsName, lpparam.classLoader) ?: continue
            runCatching {
                XposedBridge.hookAllMethods(clazz, "get", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val key = param.args.firstOrNull() as? String ?: return
                        SPOOFED_STR_PROPS[key]?.let { param.result = it }
                    }
                })
                XposedBridge.hookAllMethods(clazz, "getInt", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val key = param.args.firstOrNull() as? String ?: return
                        SPOOFED_INT_PROPS[key]?.let { param.result = it }
                    }
                })
            }
        }
    }

    private fun hookSemFloatingFeature(lpparam: XC_LoadPackage.LoadPackageParam) {
        val floatingClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.feature.SemFloatingFeature",
            lpparam.classLoader
        ) ?: return

        runCatching {
            XposedBridge.hookAllMethods(floatingClass, "getBoolean", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String
                    if (isRelevantTag(tag)) param.result = true
                }
            })
            XposedBridge.hookAllMethods(floatingClass, "getInteger", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (tag.contains("AI_VERSION", true)) {
                        param.result = 20261
                    } else if (isRelevantTag(tag)) {
                        val cur = (param.result as? Int) ?: 0
                        if (cur < 4) param.result = 4
                    }
                }
            })
            XposedBridge.hookAllMethods(floatingClass, "getString", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (tag.contains("AI_VERSION", true)) {
                        param.result = "20261"
                    } else if (tag.contains("CONFIG_VIDEO_CALL_EFFECT", true)) {
                        param.result = "V4"
                    } else if (isRelevantTag(tag)) {
                        val cur = param.result as? String
                        if (cur.isNullOrEmpty() || cur.equals("FALSE", true) ||
                            cur.equals("V1", true) || cur.equals("V2", true) || cur.equals("V3", true)
                        ) {
                            param.result = "TRUE"
                        }
                    }
                }
            })
        }
    }

    private fun hookSemCscFeature(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cscClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.feature.SemCscFeature",
            lpparam.classLoader
        ) ?: return

        runCatching {
            XposedBridge.hookAllMethods(cscClass, "getBoolean", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String
                    if (isRelevantTag(tag)) param.result = true
                }
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun hookPackageAllowedFunctions(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkgFuncKeyClass = XposedHelpers.findClassIfExists(PKG_FUNC_ENUM, lpparam.classLoader)
        if (pkgFuncKeyClass == null) {
            XposedBridge.log("$TAG [VT] ERROR: PackageAllowedFunctionKey not found!")
            return
        }

        val allFunctionKeys = pkgFuncKeyClass.enumConstants?.toList().orEmpty()
        // 7 fungsi utama: Background, Auto framing, Beauty (Face), Color tone, Reaction, Show only me, Light up
        val sevenDesiredKeys = allFunctionKeys.filter {
            it.toString() != "PACKAGE_AVAILABLE_FUNCTION_FACE_COVER"
        }
        XposedBridge.log("$TAG [VT] Target 7 keys ready: $sevenDesiredKeys")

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

            XposedBridge.log("$TAG [VT] Hooking ${vtClasses.size} internal vtcamerasettings classes")

            for (clazz in vtClasses) {
                val isFeaturePkg = clazz.name.startsWith("$VT_PKG.feature.")
                if (isFeaturePkg) {
                    logOnce("feat_cls_${clazz.name}", "[VT] Feature class: ${clazz.name}")
                }

                for (method in clazz.declaredMethods) {
                    val retType = method.returnType
                    val params = method.parameterTypes
                    val mName = method.name

                    // 1. Hook SEMUA method di paket .feature.* yang mengembalikan Boolean (cek dukungan fitur/NPU)
                    if (isFeaturePkg &&
                        (retType == Boolean::class.javaPrimitiveType || retType == Boolean::class.java) &&
                        !isNegativeMethod(mName)
                    ) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                logOnce(
                                    "feat_bool_${clazz.simpleName}_$mName",
                                    "[VT] ${clazz.simpleName}.$mName(${param.args.toList()}) = ${param.result} -> true"
                                )
                                param.result = true
                            }
                        })
                    }

                    // 2. Hook SEMUA method yang menerima PackageAllowedFunctionKey dan mengembalikan Boolean
                    if (params.contains(pkgFuncKeyClass) &&
                        (retType == Boolean::class.javaPrimitiveType || retType == Boolean::class.java) &&
                        !isNegativeMethod(mName)
                    ) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                logOnce(
                                    "key_check_${clazz.simpleName}_$mName",
                                    "[VT] KeyCheck ${clazz.simpleName}.$mName(${param.args.toList()}) = ${param.result} -> true"
                                )
                                param.result = true
                            }
                        })
                    }

                    // 3. Hook SEMUA method yang mengembalikan Collection/List/Set berisi PackageAllowedFunctionKey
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
                                        "merged_${clazz.simpleName}_$mName",
                                        "[VT] Expanded ${clazz.simpleName}.$mName(${param.args.toList()}) -> ${merged.size} functions"
                                    )
                                }
                            }
                        })
                    }

                    // 4. Whitelist package khusus WhatsApp, Instagram, TikTok
                    if (params.size == 1 && params[0] == String::class.java &&
                        (retType == Boolean::class.javaPrimitiveType || retType == Boolean::class.java) &&
                        !isNegativeMethod(mName)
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
