package com.dias.vtreaction

import android.os.Build
import dalvik.system.BaseDexClassLoader
import dalvik.system.DexFile
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method
import java.lang.reflect.Modifier

class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[VTReaction-S21U]"
        private const val VT_PKG = "com.samsung.android.vtcamerasettings"

        private val ALLOWED_TARGET_APPS = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically"
        )

        private val EFFECT_ENUM_MARKERS = setOf(
            "REACTION",
            "COLOR_TONE",
            "SHOW_ME_ONLY",
            "LIGHT_UP",
            "AUTO_FRAMING"
        )

        private val FLOATING_KEYWORDS = listOf(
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
            "ro.soc.model" to "s5e9965",
            "ro.boot.hardware" to "s5e9965"
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        hookSemFloatingFeature(lpparam)
        hookSemCscFeature(lpparam)

        if (lpparam.packageName == VT_PKG) {
            XposedBridge.log("$TAG Initializing 7-effect unlock in $VT_PKG")
            spoofHardwareForVtCamera(lpparam)
            hookVtCameraEnumsAndWhitelist(lpparam)
        }
    }

    private fun isEffectFeatureTag(tag: String?): Boolean {
        if (tag.isNullOrEmpty()) return false
        val upper = tag.uppercase()
        if (upper.contains("DISABLE") || upper.contains("NOT_SUPPORT")) return false
        return FLOATING_KEYWORDS.any { upper.contains(it) }
    }

    private fun spoofHardwareForVtCamera(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            XposedHelpers.setStaticObjectField(Build::class.java, "MODEL", "SM-S948B")
            XposedHelpers.setStaticObjectField(Build::class.java, "DEVICE", "pa3q")
            XposedHelpers.setStaticObjectField(Build::class.java, "PRODUCT", "pa3qxxx")
            XposedHelpers.setStaticObjectField(Build::class.java, "BOARD", "s5e9965")
            XposedHelpers.setStaticObjectField(Build::class.java, "HARDWARE", "s5e9965")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                XposedHelpers.setStaticObjectField(Build::class.java, "SOC_MODEL", "s5e9965")
                XposedHelpers.setStaticObjectField(Build::class.java, "SOC_MANUFACTURER", "Samsung")
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Build spoof warning: ${t.message}")
        }

        val sysPropClass = XposedHelpers.findClassIfExists(
            "android.os.SystemProperties",
            lpparam.classLoader
        ) ?: return

        val propHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val key = param.args[0] as? String ?: return
                SPOOFED_PROPS[key]?.let { param.result = it }
            }
        }

        try {
            XposedHelpers.findAndHookMethod(sysPropClass, "get", String::class.java, propHook)
            XposedHelpers.findAndHookMethod(sysPropClass, "get", String::class.java, String::class.java, propHook)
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
            val boolHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args[0] as? String ?: return
                    if (lpparam.packageName == VT_PKG) {
                        XposedBridge.log("$TAG [FF-Bool] $tag = ${param.result}")
                    }
                    if (isEffectFeatureTag(tag)) {
                        param.result = true
                    }
                }
            }

            XposedHelpers.findAndHookMethod(floatingClass, "getBoolean", String::class.java, boolHook)
            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getBoolean",
                String::class.java,
                Boolean::class.javaPrimitiveType,
                boolHook
            )

            val intHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args[0] as? String ?: return
                    if (lpparam.packageName == VT_PKG) {
                        XposedBridge.log("$TAG [FF-Int] $tag = ${param.result}")
                    }
                    if (isEffectFeatureTag(tag)) {
                        val current = (param.result as? Int) ?: 0
                        if (current < 4) {
                            param.result = 4
                        }
                    }
                }
            }

            XposedHelpers.findAndHookMethod(floatingClass, "getInt", String::class.java, intHook)
            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getInt",
                String::class.java,
                Int::class.javaPrimitiveType,
                intHook
            )

            val stringHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args[0] as? String ?: return
                    if (lpparam.packageName == VT_PKG) {
                        XposedBridge.log("$TAG [FF-Str] $tag = ${param.result}")
                    }
                    if (isEffectFeatureTag(tag)) {
                        val current = param.result as? String
                        if (current.isNullOrEmpty() || current.equals("FALSE", ignoreCase = true)) {
                            param.result = "TRUE"
                        }
                    }
                }
            }

            XposedHelpers.findAndHookMethod(floatingClass, "getString", String::class.java, stringHook)
            XposedHelpers.findAndHookMethod(
                floatingClass,
                "getString",
                String::class.java,
                String::class.java,
                stringHook
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG SemFloatingFeature hook error: ${t.message}")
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
                        if (isEffectFeatureTag(tag)) {
                            param.result = true
                        }
                    }
                }
            )
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    private fun getAllVtClasses(classLoader: ClassLoader): List<Class<*>> {
        val result = mutableListOf<Class<*>>()
        if (classLoader !is BaseDexClassLoader) return result

        try {
            val pathListField = BaseDexClassLoader::class.java.getDeclaredField("pathList").apply {
                isAccessible = true
            }
            val pathList = pathListField.get(classLoader) ?: return result
            val dexElementsField = pathList.javaClass.getDeclaredField("dexElements").apply {
                isAccessible = true
            }
            val dexElements = dexElementsField.get(pathList) as? Array<*> ?: return result
            val dexFileField = dexElements.firstOrNull()?.javaClass?.getDeclaredField("dexFile")?.apply {
                isAccessible = true
            } ?: return result

            for (element in dexElements) {
                val dexFile = dexFileField.get(element) as? DexFile ?: continue
                val entries = dexFile.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement()
                    if (name.startsWith("$VT_PKG.")) {
                        XposedHelpers.findClassIfExists(name, classLoader)?.let { result.add(it) }
                    }
                }
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG ClassLoader scan error: ${t.message}")
        }
        return result
    }

    private fun hookVtCameraEnumsAndWhitelist(lpparam: XC_LoadPackage.LoadPackageParam) {
        val classes = getAllVtClasses(lpparam.classLoader)
        XposedBridge.log("$TAG Scanned ${classes.size} classes in $VT_PKG")

        val effectEnumClasses = mutableSetOf<Class<*>>()

        // 1. Cari Enum efek (REACTION, COLOR_TONE, SHOW_ME_ONLY, LIGHT_UP, AUTO_FRAMING)
        for (clazz in classes) {
            if (!clazz.isEnum) continue
            val constants = clazz.enumConstants?.map { it.toString() } ?: continue
            if (constants.any { it in EFFECT_ENUM_MARKERS }) {
                effectEnumClasses.add(clazz)
                XposedBridge.log("$TAG Found Effect Enum: ${clazz.name} -> $constants")
            }
        }

        // 2. Hook metode pengecek dukungan untuk Enum efek & whitelist WA/IG/TikTok
        for (clazz in classes) {
            for (method in clazz.declaredMethods) {
                if (method.returnType != Boolean::class.javaPrimitiveType &&
                    method.returnType != Boolean::class.java
                ) continue

                val params = method.parameterTypes

                // A. Hook static boolean method yang menerima EffectEnum (bypass R8 obfuscation)
                if (Modifier.isStatic(method.modifiers) &&
                    params.size == 1 &&
                    params[0] in effectEnumClasses
                ) {
                    hookReturnTrue(method)
                    XposedBridge.log("$TAG Hooked static enum check: ${clazz.simpleName}.${method.name}(${params[0].simpleName})")
                }

                // B. Hook metode String whitelist khusus WhatsApp, Instagram, TikTok
                if (params.size == 1 && params[0] == String::class.java) {
                    val mName = method.name
                    if (!mName.contains("Black", true) &&
                        !mName.contains("Block", true) &&
                        !mName.contains("Exclude", true) &&
                        !mName.contains("Disable", true)
                    ) {
                        hookTargetAppsTrue(method)
                    }
                }
            }
        }
    }

    private fun hookReturnTrue(method: Method) {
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

    private fun hookTargetAppsTrue(method: Method) {
        try {
            XposedBridge.hookMethod(
                method,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val pkg = param.args[0] as? String ?: return
                        if (pkg in ALLOWED_TARGET_APPS) {
                            param.result = true
                        }
                    }
                }
            )
        } catch (_: Throwable) {
        }
    }
}
