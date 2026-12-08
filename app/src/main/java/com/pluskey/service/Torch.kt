package com.pluskey.service

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import com.pluskey.model.Store

/** Flashlight on/off at the brightness chosen in Settings (where the phone supports levels). */
object Torch {
    fun maxLevel(ctx: Context, id: String): Int =
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            ctx.getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
        }.getOrDefault(1) else 1

    fun set(ctx: Context, id: String, on: Boolean) {
        val cm = ctx.getSystemService(CameraManager::class.java)
        runCatching {
            val max = maxLevel(ctx, id)
            val pct = Store.current.torchLevel.coerceIn(1, 100)
            if (on && max > 1 && pct < 100 && Build.VERSION.SDK_INT >= 33) {
                cm.turnOnTorchWithStrengthLevel(id, (max * pct / 100).coerceIn(1, max))
            } else cm.setTorchMode(id, on)
        }
    }

    /** The back camera's flash, or null. */
    fun backId(ctx: Context): String? {
        val cm = ctx.getSystemService(CameraManager::class.java)
        return cm.cameraIdList.firstOrNull {
            val ch = cm.getCameraCharacteristics(it)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }
}
