package com.tigerworkshop.sms2telegram.data

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import com.tigerworkshop.sms2telegram.BuildConfig

object DeviceInfo {
    fun build(context: Context): String {
        val batteryManager =
            context.applicationContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryLevel = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

        return buildString {
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("App: ${BuildConfig.VERSION_NAME}")
            if (batteryLevel != null) {
                appendLine("Battery: $batteryLevel%")
            }
        }.trimEnd()
    }
}
