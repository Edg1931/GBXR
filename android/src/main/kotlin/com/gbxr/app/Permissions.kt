package com.gbxr.app

import android.Manifest
import com.gbxr.core.runtime.AppPermission
import com.gbxr.core.runtime.StartupPlan
import com.gbxr.core.runtime.startupPlan

/** Runtime permission for planes, hit tests, and anchors. Not a phone permission. */
const val SCENE_UNDERSTANDING_COARSE = "android.permission.SCENE_UNDERSTANDING_COARSE"

val RUNTIME_PERMISSIONS = arrayOf(
    Manifest.permission.RECORD_AUDIO,
    Manifest.permission.CAMERA,
    Manifest.permission.POST_NOTIFICATIONS,
    SCENE_UNDERSTANDING_COARSE,
)

fun planFromGrants(results: Map<String, Boolean>): StartupPlan {
    val granted = buildSet {
        if (results[Manifest.permission.RECORD_AUDIO] == true) add(AppPermission.MICROPHONE)
        if (results[Manifest.permission.CAMERA] == true) add(AppPermission.CAMERA)
        if (results[Manifest.permission.POST_NOTIFICATIONS] == true) add(AppPermission.NOTIFICATIONS)
        if (results[SCENE_UNDERSTANDING_COARSE] == true) add(AppPermission.SCENE_UNDERSTANDING)
    }
    return startupPlan(granted)
}
