package com.dias.vtreaction

import android.os.Build
import dalvik.system.DexFile
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Modifier

class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[VTReaction-S21U]"
        private const val VT_PKG = "com.samsung.android.vtcamerasettings"
        private const val SYSUI_PKG = "com.android.systemui"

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

        private val SPOOFED_PROPS = mapOf(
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
            "ro.soc.model" to "s5e9965"
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        XposedBridge.log("$TAG Hooked package: $pkg")

        hookSemFloatingFeature(lpparam)
        hookSemCscFeature(lpparam)

        if (pkg == VT_PKG) {
            spoofHardwareForVtCamera(lpparam)
        }

        if (pkg == VT_PKG || pkg == SYSUI_PKG) {
            scanAndHookEffectClasses(lpparam)
        }
    }

    private fun isRelevantTag(tag: String?): Boolean {
        if (tag.isNullOrEmpty()) return false
        val upper = tag.uppercase()
        if (upper.contains("DISABLE") || upper.contains("NOT_SUPPORT")) return false
        return ENABLED_KEYWORDS.any { upper.contains(it) }
    }

    private fun isLoggableTag(tag: String?): Boolean {
        if (tag.isNullOrEmpty()) return false
        val upper = tag.uppercase()
        return upper.contains("VT") ||
            upper.contains("VIDEO_CALL") ||
            upper.contains("EFFECT") ||
            upper.contains("FRAMING") ||
            upper.contains("REACTION") ||
            upper.contains("TONE") ||
            upper.contains("LIGHT") ||
            upper.contains("AI_VERSION")
    }

    private fun spoofHardwareForVtCamera(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedHelpers.setStaticObjectField(Build::class.java, "MODEL", "SM-S948B")
            XposedHelpers.setStaticObjectField(Build::class.java, "DEVICE", "pa3q")
            XposedHelpers.setStaticObjectField(Build::class.java, "PRODUCT", "pa3qxxx")
            XposedHelpers.setStaticObjectField(Build::class.java, "BOARD", "s5e9965")
            XposedHelpers.setStaticObjectField(Build::class.java, "HARDWARE", "s5e9965")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                XposedHelpers.setStaticObjectField(Build::class.java, "SOC_MODEL", "s5e9965")
            }
        }

        val sysPropClass = XposedHelpers.findClassIfExists(
            "android.os.SystemProperties",
            lpparam.classLoader
        ) ?: return

        runCatching {
            XposedBridge.hookAllMethods(sysPropClass, "get", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val key = param.args.firstOrNull() as? String ?: return
                    SPOOFED_PROPS[key]?.let { param.result = it }
                }
            })
        }
    }

    private fun hookSemFloatingFeature(lpparam: XC_LoadPackage.LoadPackageParam) {
        val floatingClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.feature.SemFloatingFeature",
            lpparam.classLoader
        ) ?: return

        val pkg = lpparam.packageName

        runCatching {
            XposedBridge.hookAllMethods(floatingClass, "getBoolean", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if ((pkg == VT_PKG || pkg == SYSUI_PKG) && isLoggableTag(tag)) {
                        XposedBridge.log("$TAG [$pkg][FF-Bool] $tag = ${param.result}")
                    }
                    if (isRelevantTag(tag)) {
                        param.result = true
                    }
                }
            })
        }.onFailure {
            XposedBridge.log("$TAG [$pkg] getBoolean hook err: ${it.message}")
        }

        runCatching {
            XposedBridge.hookAllMethods(floatingClass, "getInteger", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if ((pkg == VT_PKG || pkg == SYSUI_PKG) && isLoggableTag(tag)) {
                        XposedBridge.log("$TAG [$pkg][FF-Int] $tag = ${param.result}")
                    }
                    if (tag.contains("AI_VERSION", ignoreCase = true)) {
                        param.result = 20261
                    } else if (isRelevantTag(tag)) {
                        val cur = (param.result as? Int) ?: 0
                        if (cur < 4) param.result = 4
                    }
                }
            })
        }.onFailure {
            XposedBridge.log("$TAG [$pkg] getInteger hook err: ${it.message}")
        }

        runCatching {
            XposedBridge.hookAllMethods(floatingClass, "getString", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    val cur = param.result as? String
                    if ((pkg == VT_PKG || pkg == SYSUI_PKG) && isLoggableTag(tag)) {
                        XposedBridge.log("$TAG [$pkg][FF-Str] $tag = '$cur'")
                    }
                    if (tag.contains("AI_VERSION", ignoreCase = true)) {
                        param.result = "20261"
                    } else if (tag.contains("CONFIG_VIDEO_CALL_EFFECT", ignoreCase = true)) {
                        param.result = "V4"
                    } else if (isRelevantTag(tag)) {
                        if (cur.isNullOrEmpty() || cur.equals("FALSE", ignoreCase = true) ||
                            cur.equals("V1", true) || cur.equals("V2", true) || cur.equals("V3", true)
                        ) {
                            param.result = "TRUE"
                        }
                    }
                }
            })
        }.onFailure {
            XposedBridge.log("$TAG [$pkg] getString hook err: ${it.message}")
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
    private fun scanAndHookEffectClasses(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        val apkPaths = buildList {
            lpparam.appInfo?.sourceDir?.let { add(it) }
            lpparam.appInfo?.splitSourceDirs?.let { addAll(it) }
        }
        if (apkPaths.isEmpty()) return

        runCatching {
            val targetClasses = mutableListOf<Class<*>>()
            for (path in apkPaths) {
                val dexFile = DexFile(path)
                val entries = dexFile.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement()
                    val matchesPkg = if (pkg == VT_PKG) {
                        name.contains("vtcamera", ignoreCase = true) || !name.contains('.')
                    } else {
                        name.contains("vtcamera", ignoreCase = true) ||
                            name.contains("videocalleffect", ignoreCase = true) ||
                            name.contains("videoeffect", ignoreCase = true)
                    }
                    if (matchesPkg) {
                        XposedHelpers.findClassIfExists(name, lpparam.classLoader)?.let {
                            targetClasses.add(it)
                        }
                    }
                }
                dexFile.close()
            }

            XposedBridge.log("$TAG [$pkg] Found ${targetClasses.size} vtcamera/effect classes")

            val enumClasses = targetClasses.filter { it.isEnum }.toSet()
            for (enumCls in enumClasses) {
                XposedBridge.log("$TAG [$pkg] Enum ${enumCls.name}: ${enumCls.enumConstants?.toList()}")
            }

            for (clazz in targetClasses) {
                for (method in clazz.declaredMethods) {
                    if (method.returnType != Boolean::class.javaPrimitiveType &&
                        method.returnType != Boolean::class.java
                    ) continue

                    val params = method.parameterTypes

                    if (Modifier.isStatic(method.modifiers) &&
                        params.size == 1 &&
                        params[0] in enumClasses
                    ) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun beforeHookedMethod(param: MethodHookParam) {
                                param.result = true
                            }
                        })
                        XposedBridge.log("$TAG [$pkg] Hooked Enum check: ${clazz.name}.${method.name}")
                    }

                    if (params.size == 1 && params[0] == String::class.java) {
                        val mName = method.name
                        if (!mName.contains("Block", true) &&
                            !mName.contains("Black", true) &&
                            !mName.contains("Exclude", true) &&
                            !mName.contains("Disable", true)
                        ) {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun beforeHookedMethod(param: MethodHookParam) {
                                    val target = param.args[0] as? String ?: return
                                    if (target in TARGET_APPS) {
                                        param.result = true
                                    }
                                }
                            })
                        }
                    }
                }
            }
        }.onFailure {
            XposedBridge.log("$TAG [$pkg] DEX scan error: ${it.message}")
        }
    }
}
