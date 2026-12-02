package com.dias.vtreaction

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import dalvik.system.DexFile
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

        private val loggedKeys = ConcurrentHashMap.newKeySet<String>()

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
            hookPackageManagerFeatures(lpparam)
            hookCameraCharacteristics(lpparam)
            hookAllVtCameraClasses(lpparam)
        }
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

        val propClasses = listOf(
            "android.os.SystemProperties",
            "android.os.SemSystemProperties"
        )

        for (clsName in propClasses) {
            val clazz = XposedHelpers.findClassIfExists(clsName, lpparam.classLoader) ?: continue

            runCatching {
                XposedBridge.hookAllMethods(clazz, "get", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val key = param.args.firstOrNull() as? String ?: return
                        SPOOFED_STR_PROPS[key]?.let { param.result = it }
                        logOnce("prop_str_$key", "[VT][Prop-Str] $key = '${param.result}'")
                    }
                })

                XposedBridge.hookAllMethods(clazz, "getInt", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val key = param.args.firstOrNull() as? String ?: return
                        SPOOFED_INT_PROPS[key]?.let { param.result = it }
                        logOnce("prop_int_$key", "[VT][Prop-Int] $key = ${param.result}")
                    }
                })

                XposedBridge.hookAllMethods(clazz, "getBoolean", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val key = param.args.firstOrNull() as? String ?: return
                        logOnce("prop_bool_$key", "[VT][Prop-Bool] $key = ${param.result}")
                        if (isRelevantTag(key)) {
                            param.result = true
                        }
                    }
                })
            }
        }
    }

    private fun hookPackageManagerFeatures(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pmClass = XposedHelpers.findClassIfExists(
            "android.app.ApplicationPackageManager",
            lpparam.classLoader
        ) ?: return

        runCatching {
            XposedBridge.hookAllMethods(pmClass, "hasSystemFeature", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val feature = param.args.firstOrNull() as? String ?: return
                    logOnce("pm_$feature", "[VT][SysFeature] $feature = ${param.result}")
                    if (isRelevantTag(feature)) {
                        param.result = true
                    }
                }
            })
        }
    }

    private fun hookCameraCharacteristics(lpparam: XC_LoadPackage.LoadPackageParam) {
        runCatching {
            XposedBridge.hookAllMethods(
                CameraCharacteristics::class.java,
                "get",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val key = param.args.firstOrNull() ?: return
                        val keyName = runCatching {
                            XposedHelpers.callMethod(key, "getName") as? String
                        }.getOrNull() ?: key.toString()

                        if (keyName.contains("samsung", ignoreCase = true) ||
                            keyName.contains("effect", ignoreCase = true) ||
                            keyName.contains("vt", ignoreCase = true)
                        ) {
                            val valueStr = when (val res = param.result) {
                                is IntArray -> res.contentToString()
                                is ByteArray -> res.contentToString()
                                is Array<*> -> res.contentToString()
                                else -> res.toString()
                            }
                            logOnce("cam_key_$keyName", "[VT][CamChar] $keyName = $valueStr")
                        }
                    }
                }
            )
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
                    val cur = param.result as? String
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
                    if (isVt) logOnce("csc_bool_$tag", "[VT][CSC-Bool] $tag = ${param.result}")
                    if (isRelevantTag(tag)) param.result = true
                }
            })

            XposedBridge.hookAllMethods(cscClass, "getString", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val tag = param.args.firstOrNull() as? String ?: return
                    if (isVt) logOnce("csc_str_$tag", "[VT][CSC-Str] $tag = '${param.result}'")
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

            XposedBridge.log("$TAG [VT] Scanned classes: ${appClasses.size}")

            val effectEnums = mutableSetOf<Class<*>>()
            for (clazz in appClasses) {
                if (!clazz.isEnum) continue
                val constants = clazz.enumConstants?.map { it.toString() } ?: continue
                if (constants.size in 4..12) {
                    XposedBridge.log("$TAG [VT] Enum candidate: ${clazz.name} -> $constants")
                }
                if (constants.count { it in EFFECT_MARKERS } >= 2) {
                    effectEnums.add(clazz)
                }
            }

            for (clazz in appClasses) {
                for (method in clazz.declaredMethods) {
                    if (method.returnType != Boolean::class.javaPrimitiveType &&
                        method.returnType != Boolean::class.java
                    ) continue

                    val params = method.parameterTypes

                    if (clazz in effectEnums && params.isEmpty()) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumName = param.thisObject?.toString() ?: return
                                if (enumName in TARGET_UNLOCK_EFFECTS) {
                                    param.result = true
                                }
                            }
                        })
                    }

                    val enumParamIndex = params.indexOfFirst { it in effectEnums }
                    if (Modifier.isStatic(method.modifiers) && enumParamIndex >= 0 && params.size <= 2) {
                        XposedBridge.hookMethod(method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val enumVal = param.args.getOrNull(enumParamIndex)?.toString() ?: return
                                if (enumVal in TARGET_UNLOCK_EFFECTS) {
                                    param.result = true
                                }
                            }
                        })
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
