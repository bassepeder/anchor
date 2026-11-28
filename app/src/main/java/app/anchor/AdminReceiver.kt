package app.anchor

import android.app.admin.DeviceAdminReceiver

// Don't move or rename. Android stores the device owner by component name, and phones already set
// up would lose it on update.
class AdminReceiver : DeviceAdminReceiver()

const val DEVICE_OWNER_COMMAND = "adb shell dpm set-device-owner app.anchor/.AdminReceiver"
