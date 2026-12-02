package com.dias.vtreaction

import android.os.Build
import dalvik.system.DexFile
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method

class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[VTReaction-S21U]"
        private const val VT_PKG = "com.samsung.android.vtcamerasettings"

        private val ENABLED_FEATURE_KEYWORDS = listOf(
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
            "STUDIO_LIGHTING",
            "PORTRAIT_VIDEO"
        )

        private val SPOOFED_PROPS = mapOf(
            "ro.product.model" to "SM-S948B",
            "ro.product.system.model" to "SM-S948B",
            "ro.product.vendor.model" to "SM-S948B",
            "ro.product.device" to "pa3q",
            "ro.product.name" to "pa3qxxx",
            "ro.hardware.chipname" to "s5e9965",
            "ro.soc.model" to "s5e9965"
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        hookSemFloatingFeature(lpparam)
        hookSemCscFeature(lpparam)

        if (lpparam.packageName == VT_PKG) {
            XposedBridge.log("$TAG Unlocking full 7-effect suite in $VT_PKG")
            spoofDeviceForVtCamera(lpparam)
            hookVtCameraDexMethods(lpparam)
        }
    }

    private fun isReactionFeatureTag(tag: String?): Boolean {
        if (tag.isNullOrEmpty()) return false
        val upper = tag.uppercase()
        if (!upper.contains("CAMERA") && !upper.contains("VT") && !upper.contains("VIDEO") && !upper.contains("EFFECT")) {
            return false
        }
        return ENABLED_FEATURE_KEYWORDS.any { upper.contains(it) }
    }

    private fun spoofDeviceForVtCamera(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.setStaticObjectField(Build::class.java, "MODEL", "SM-S948B")
            XposedHelpers.setStaticObjectField(Build::class.java, "DEVICE", "pa3q")
            XposedHelpers.setStaticObjectField(Build::class.java, "PRODUCT", "pa3qxxx")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Build spoof warning: ${t.message}")
        }

        val sysPropClass = XposedHelpers.findClassIfExists(
            "android.os.SystemProperties",
            lpparam.classLoader
        ) ?: return

        try {
            XposedHelpers.findAndHookMethod(
                sysPropClass,
                "get",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val key = param.args[0] as? String ?: return
                        SPOOFED_PROPS[key]?.let { param.result = it }
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                sysPropClass,
                "get",
                String::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val key = param.args[0] as? String ?: return
                        SPOOFED_PROPS[key]?.let { param.result = it }
                    }
                }
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG SystemProperties hook warning: ${t.message}")
        }
    }

    private fun hookSemFloatingFeature(lpparam: XC_LoadPackage.LoadPackageParam) {
        val floatingClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.feature.SemFloatingFeature",
            lpparam.classLoader
        ) ?: return

        try {
            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getBoolean",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val tag = param.args[0] as? String
                        if (isReactionFeatureTag(tag)) {
                            param.result = true
                        }
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getBoolean",
                String::class.java,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val tag = param.args[0] as? String
                        if (isReactionFeatureTag(tag)) {
                            param.result = true
                        }
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getInt",
                String::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val tag = param.args[0] as? String ?: return
                        if (isReactionFeatureTag(tag)) {
                            val current = (param.result as? Int) ?: 0
                            if (current < 4) {
                                param.result = 4
                            }
                        }
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getInt",
                String::class.java,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val tag = param.args[0] as? String ?: return
                        if (isReactionFeatureTag(tag)) {
                            val current = (param.result as? Int) ?: 0
                            if (current < 4) {
                                param.result = 4
                            }
                        }
                    }
                }
            )

            val stringHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args[0] as? String ?: return
                    if (lpparam.packageName == VT_PKG &&
                        (tag.contains("VTCAMERA", true) || tag.contains("VIDEO_CALL", true))
                    ) {
                        XposedBridge.log("$TAG Queried FloatingFeature: $tag = ${param.result}")
                    }
                    val current = param.result as? String
                    if ((current.isNullOrEmpty() || current.equals("FALSE", true)) &&
                        isReactionFeatureTag(tag)
                    ) {
                        param.result = "TRUE"
                    }
                }
            }

            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getString",
                String::class.java,
                stringHook
            )

            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getString",
                String::class.java,
                String::class.java,
                stringHook
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG SemFloatingFeature hook error in ${lpparam.packageName}: ${t.message}")
        }
    }

    private fun hookSemCscFeature(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cscClass = XposedHelpers.findClassIfExists(
            "com.samsung.android.feature.SemCscFeature",
            lpparam.classLoader
        ) ?: return

        try {
            XposedHelpers.findAndHookMethod(
                cscClass,
                "getBoolean",
                String::class.java,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val tag = param.args[0] as? String
                        if (isReactionFeatureTag(tag)) {
                            param.result = true
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG SemCscFeature hook error in ${lpparam.packageName}: ${t.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun hookVtCameraDexMethods(lpparam: XC_LoadPackage.LoadPackageParam) {
        val apkPath = lpparam.appInfo?.sourceDir ?: return

        val capabilityPrefixes = listOf("is", "has", "can", "check", "support")
        val capabilityKeywords = listOf("Support", "Available", "Allowed", "Capable")
        val targetDomains = listOf(
            "Reaction", "Gesture", "Color", "Tone", "ShowMe", "Single",
            "Light", "Bright", "Framing", "Background", "Face",
            "Effect", "Feature", "Package", "App", "Device", "Chip", "Model"
        )
        val blockedKeywords = listOf("Disable", "Block", "Restrict", "Exclude", "Hide")

        try {
            val dexFile = DexFile(apkPath)
            val entries = dexFile.entries()

            while (entries.hasMoreElements()) {
                val className = entries.nextElement()
                if (!className.startsWith("$VT_PKG.")) continue

                val clazz = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
                for (method in clazz.declaredMethods) {
                    if (method.returnType != Boolean::class.javaPrimitiveType &&
                        method.returnType != Boolean::class.java
                    ) continue

                    val name = method.name
                    val hasPrefix = capabilityPrefixes.any { name.startsWith(it, ignoreCase = true) }
                    val hasCapabilityWord = capabilityKeywords.any { name.contains(it, ignoreCase = true) }
                    val matchesDomain = targetDomains.any { name.contains(it, ignoreCase = true) }
                    val isNegative = blockedKeywords.any { name.contains(it, ignoreCase = true) }

                    if (hasPrefix && (hasCapabilityWord || matchesDomain) && !isNegative) {
                        if (name.endsWith("On") || name.endsWith("Selected") || name.endsWith("Checked")) {
                            continue
                        }
                        hookBooleanMethodTrue(method)
                        XposedBridge.log("$TAG Hooked $className.$name -> true")
                    }
                }
            }
            dexFile.close()
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Dex scan error: ${t.message}")
        }
    }

    private fun hookBooleanMethodTrue(method: Method) {
        try {
            XposedBridge.hookMethod(
                method,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        param.result = true
                    }
                }
            )
        } catch (_: Throwable) {
        }
    }
}
