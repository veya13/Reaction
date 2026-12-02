package com.dias.vtreaction

import android.content.Context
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

        private val TARGET_APPS = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically"
        )

        private val EFFECT_MARKERS = setOf(
            "REACTION",
            "COLOR_TONE",
            "SHOW_ME_ONLY",
            "LIGHT_UP",
            "AUTO_FRAMING",
            "BACKGROUND",
            "FACE"
        )

        private val TARGET_UNLOCK_EFFECTS = setOf(
            "REACTION",
            "COLOR_TONE",
            "SHOW_ME_ONLY",
            "LIGHT_UP"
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
        XposedBridge.log("$TAG Loaded in: $pkg")

        hookSemFloatingFeature(lpparam)
        hookSemCscFeature(lpparam)

        if (pkg == VT_PKG) {
            XposedBridge.log("$TAG >>> Initializing VT Camera Effects hook <<<")
            spoofHardware(lpparam)
            hookAllVtCameraClasses(lpparam)
        }
    }

    private fun isRelevantTag(tag: String?): Boolean {
        if (tag.isNullOrEmpty()) return false
        val upper = tag.uppercase()
        if (upper.contains("DISABLE") || upper.contains("NOT_SUPPORT")) return false
        return ENABLED_KEYWORDS.any { upper.contains(it) }
    }

    private fun spoofHardware(lpparam: XC_LoadPackage.LoadPackageParam) {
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

        val isVt = lpparam.packageName == VT_PKG

        runCatching {
            XposedBridge.hookAllMethods(floatingClass, "getBoolean", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (isVt) XposedBridge.log("$TAG [VT][FF-Bool] $tag = ${param.result}")
                    if (isRelevantTag(tag)) param.result = true
                }
            })

            XposedBridge.hookAllMethods(floatingClass, "getInteger", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (isVt) XposedBridge.log("$TAG [VT][FF-Int] $tag = ${param.result}")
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
                    val cur = param.result as? String
                    if (isVt) XposedBridge.log("$TAG [VT][FF-Str] $tag = '$cur'")
                    if (tag.contains("AI_VERSION", true)) {
                        param.result = "20261"
                    } else if (tag.contains("CONFIG_VIDEO_CALL_EFFECT", true)) {
                        param.result = "V4"
                    } else if (isRelevantTag(tag)) {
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

        val isVt = lpparam.packageName == VT_PKG

        runCatching {
            XposedBridge.hookAllMethods(cscClass, "getBoolean", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (isVt) XposedBridge.log("$TAG [VT][CSC-Bool] $tag = ${param.result}")
                    if (isRelevantTag(tag)) param.result = true
                }
            })

            XposedBridge.hookAllMethods(cscClass, "getString", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (isVt) XposedBridge.log("$TAG [VT][CSC-Str] $tag = '${param.result}'")
                }
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun hookAllVtCameraClasses(lpparam: XC_LoadPackage.LoadPackageParam) {
        val apkPaths = buildList {
            lpparam.appInfo?.sourceDir?.let { add(it) }
            lpparam.appInfo?.splitSourceDirs?.let { addAll(it) }
        }
        if (apkPaths.isEmpty()) return

        val skipPrefixes = listOf(
            "android.", "androidx.", "kotlin.", "kotlinx.",
            "com.google.", "org.jetbrains.", "com.samsung.android.sdk."
        )

        runCatching {
            val appClasses = mutableListOf<Class<*>>()
            for (path in apkPaths) {
                val dexFile = DexFile(path)
                val entries = dexFile.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement()
                    if (skipPrefixes.any { name.startsWith(it) }) continue
                    XposedHelpers.findClassIfExists(name, lpparam.classLoader)?.let {
                        appClasses.add(it)
                    }
                }
                dexFile.close()
            }

            XposedBridge.log("$TAG [VT] Total app classes scanned: ${appClasses.size}")

            val effectEnums = mutableSetOf<Class<*>>()
            for (clazz in appClasses) {
                if (!clazz.isEnum) continue
                val names = clazz.enumConstants?.map { it.toString() } ?: continue
                if (names.count { it in EFFECT_MARKERS } >= 2) {
                    effectEnums.add(clazz)
                    XposedBridge.log("$TAG [VT] Found Effect Enum: ${clazz.name} -> $names")
                }
            }

            for (clazz in appClasses) {
                for (method in clazz.declaredMethods) {
                    if (method.returnType != Boolean::class.javaPrimitiveType &&
                        method.returnType != Boolean::class.java
                    ) continue

                    val params = method.parameterTypes

                    // 1. Method pada Enum itu sendiri (misal: EffectType.isSupported())
                    if (clazz in effectEnums && params.isEmpty()) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumName = param.thisObject?.toString() ?: return
                                XposedBridge.log("$TAG [VT] Enum.${method.name}($enumName) = ${param.result}")
                                if (enumName in TARGET_UNLOCK_EFFECTS) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 2. Method static yang menerima EffectEnum: (EffectEnum) atau (Context, EffectEnum)
                    val enumParamIndex = params.indexOfFirst { it in effectEnums }
                    if (Modifier.isStatic(method.modifiers) && enumParamIndex >= 0 && params.size <= 2) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumVal = param.args.getOrNull(enumParamIndex)?.toString() ?: return
                                XposedBridge.log("$TAG [VT] ${clazz.name}.${method.name}($enumVal) = ${param.result}")
                                if (enumVal in TARGET_UNLOCK_EFFECTS) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    // 3. Whitelist aplikasi khusus WhatsApp, Instagram, TikTok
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

                    // 4. Hook getter dukungan fitur eksplisit (jika tidak ter-obfuscate)
                    if (params.isEmpty() || (params.size == 1 && params[0] == Context::class.java)) {
                        val mName = method.name
                        val isSupportCheck = (mName.startsWith("is") || mName.startsWith("has") || mName.startsWith("can")) &&
                            (mName.contains("Support", true) || mName.contains("Available", true) ||
                                mName.contains("Reaction", true) || mName.contains("ColorTone", true) ||
                                mName.contains("ShowMe", true) || mName.contains("LightUp", true))
                        if (isSupportCheck) {
                            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                                override fun beforeHookedMethod(param: MethodHookParam) {
                                    param.result = true
                                }
                            })
                        }
                    }
                }
            }
        }.onFailure {
            XposedBridge.log("$TAG [VT] Scan error: ${it.message}")
        }
    }
}
