package com.starryskyehk.flashgauge.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.starryskyehk.flashgauge.model.DeviceSnapshot
import com.starryskyehk.flashgauge.model.HostUSBPortSpec
import com.starryskyehk.flashgauge.model.VolumeMetadata

object DeviceInfoService {
    fun friendlyDeviceName(): String {
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return if (model.lowercase().startsWith(mfg.lowercase())) {
            model
        } else {
            "$mfg $model".trim()
        }.ifBlank { "Android 设备" }
    }

    fun currentThermalLevel(context: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null) {
                return when (pm.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_NONE -> 0
                    PowerManager.THERMAL_STATUS_LIGHT -> 1
                    PowerManager.THERMAL_STATUS_MODERATE -> 1
                    PowerManager.THERMAL_STATUS_SEVERE -> 2
                    PowerManager.THERMAL_STATUS_CRITICAL,
                    PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> 3
                    else -> 0
                }
            }
        }
        val temp = batteryTemperatureCelsius(context)
        return when {
            temp >= 45f -> 3
            temp >= 40f -> 2
            temp >= 36f -> 1
            else -> 0
        }
    }

    fun batteryInfo(context: Context): Pair<Float, Float> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level.toFloat() / scale.toFloat() else -1f
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10f
        return pct to tempC
    }

    fun batteryTemperatureCelsius(context: Context): Float = batteryInfo(context).second

    fun hostUSBPortSpec(context: Context): HostUSBPortSpec {
        val hasUsbHost = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
        if (!hasUsbHost) return HostUSBPortSpec.UNKNOWN

        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        val devices = try {
            usbManager?.deviceList?.values?.toList().orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }

        // Check if any attached mass-storage device reports USB 3.x / SuperSpeed in its descriptors
        for (dev in devices) {
            var isMassStorage = dev.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE
            if (!isMassStorage) {
                for (i in 0 until dev.interfaceCount) {
                    if (dev.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE) {
                        isMassStorage = true
                        break
                    }
                }
            }
            if (isMassStorage && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val version = dev.version
                if (version.startsWith("3.2") || version.startsWith("3.1")) {
                    return HostUSBPortSpec.USB3_GEN2
                }
                if (version.startsWith("3.")) {
                    return HostUSBPortSpec.USB3_GEN1
                }
            }
        }

        // Many modern flagship Android SoCs support USB 3.2 Gen 1/2, while budget/some mid-rangers are USB 2.0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            HostUSBPortSpec.UNKNOWN
        } else {
            HostUSBPortSpec.USB2_OTG
        }
    }

    fun attachedUsbStorageSummary(context: Context): String? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val list = try {
            usbManager.deviceList.values.toList()
        } catch (_: Throwable) {
            return null
        }
        val storageDevs = list.filter { dev ->
            dev.deviceClass == UsbConstants.USB_CLASS_MASS_STORAGE ||
                (0 until dev.interfaceCount).any { dev.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
        }
        if (storageDevs.isEmpty()) return null
        val first = storageDevs.first()
        val prod = first.productName ?: first.deviceName
        return "已检测到 USB 存储硬件：$prod (USB ${first.version})"
    }

    fun captureSnapshot(context: Context, metadata: VolumeMetadata): DeviceSnapshot {
        val (batPct, batTemp) = batteryInfo(context)
        return DeviceSnapshot(
            modelIdentifier = Build.DEVICE ?: Build.MODEL ?: "android",
            modelName = friendlyDeviceName(),
            hostPortSpec = hostUSBPortSpec(context),
            androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            totalCapacityBytes = metadata.totalBytes,
            availableCapacityBytes = metadata.availableBytes,
            occupancyPercent = metadata.occupancyPercent,
            batteryLevel = batPct,
            batteryTempCelsius = batTemp,
            thermalLevel = currentThermalLevel(context)
        )
    }
}
