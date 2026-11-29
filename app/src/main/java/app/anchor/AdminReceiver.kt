package app.anchor

import android.app.admin.DeviceAdminReceiver

// Android stores the device owner by this exact component name. Moving or renaming the class
// makes an update lose device ownership on phones that are already set up, so it stays here.
class AdminReceiver : DeviceAdminReceiver()

const val DEVICE_OWNER_COMMAND = "adb shell dpm set-device-owner app.anchor/.AdminReceiver"
