package com.openauto.unitproto.hcn

/*
 * The HCN firmware (hcn2000.com: Junsun and other units on MediaTek MT8163 /
 * AC8257 and Unisoc UIS8581), as its CarInfo app (com.hcn.autocan, version
 * 30 / 31) shows it. Read from that app for issue #96, not documented by the
 * maker: the app opens the canbox's serial port itself and keeps what it
 * decodes to its own windows, but it mirrors the doors where every app can
 * read them, its MCU service broadcasts the ignition and the reverse wire,
 * and the app broadcasts the outside temperature. Unconfirmed on a unit.
 */
object HcnProtocol {
    const val PACKAGE_CAN = "com.hcn.autocan"
    const val PACKAGE_RADIO = "com.hcn.autoradio"
    const val PACKAGE_BT = "com.hcn.bluetoothservice"
    val PACKAGES = setOf(PACKAGE_CAN, PACKAGE_RADIO, PACKAGE_BT)
    /** The firmware's own: which serial port the canbox hangs on. */
    const val PROP_PORT = "persist.sys.hcnport"
    /** Set to "true" on units whose CarInfo app also writes the speed and gear to Settings.System (car_speed_value, key_can_gear). */
    const val PROP_CERTIFICATE = "ro.vendor.certificate"

    /** The MCU service's ignition: extra [EXTRA_ACC], a boolean. */
    const val ACTION_ACC = "android.mcu.device.action.ACC"
    const val EXTRA_ACC = "AccStatus"
    /** The MCU service's reverse wire: extra [EXTRA_REVERSE], a boolean. */
    const val ACTION_REVERSE = "android.mcu.device.action.REVSTATUS"
    const val EXTRA_REVERSE = "REVSTATUS"
    /** The CarInfo app's outside temperature, extra [EXTRA_OUTSIDE_TEMP]: a text like the QF app's ("12.5℃"). */
    const val ACTION_OUTSIDE_TEMP = "hcn.air.outdoor_temp"
    const val EXTRA_OUTSIDE_TEMP = "hcn.air.extra.outdoor_temp"
    /** The CarInfo app's climate, one extra per control (KEY_VALUE_TEMP, KEY_VALUE_WIND_LEVEL...): for the Signal Finder. */
    const val ACTION_AIR_INFO = "ACTION_AIR_INFO"
    const val ACTION_PHONE_MUTE = "android.mcu.device.action.TELMUTE"
    val BROADCASTS = setOf(ACTION_ACC, ACTION_REVERSE, ACTION_OUTSIDE_TEMP, ACTION_AIR_INFO, ACTION_PHONE_MUTE)

    /**
     * The doors, mirrored for the firmware's 360 camera ("cem") in properties the CarInfo app sets on every door
     * frame, whatever the car's decoder: [DOOR_OPEN] or "1" closed, unset before the first frame. In order: front
     * left, front right, rear left, rear right, boot. Its speed, turn indicators, radar and steering angle go to the
     * same prefix, but only from the decoders of cars sold with a 360 camera.
     */
    val PROP_DOORS = listOf(
        "persist.vendor.cem.cardoor1", "persist.vendor.cem.cardoor2", "persist.vendor.cem.cardoor3",
        "persist.vendor.cem.cardoor4", "persist.vendor.cem.cardoor5"
    )
    const val DOOR_OPEN = "2"

    /** Each door open or not, in [PROP_DOORS]'s order, from the properties [prop] reads; null until the app wrote them. */
    fun doors(prop: (String) -> String?): List<Boolean>? {
        val values = PROP_DOORS.map(prop)
        if (values.all { it == null }) return null
        return values.map { it == DOOR_OPEN }
    }

    /**
     * The CarInfo app's CAN service logs every frame its canbox sends under this tag ("rev: 5AA50A12…"),
     * whatever it mirrors elsewhere: measured on a Junsun V11 Plus with a HiWorld box (Renault Clio IV, #231).
     */
    const val LOG_TAG = "CanService"
    private const val LOG_MARK = "rev: "
    const val COMMAND_DOORS = 0x12

    /** A HiWorld canbox frame (5A A5, length, [command], [data], checksum). */
    class Frame(val command: Int, val data: IntArray) {
        val hex: String get() = data.joinToString("") { "%02x".format(it) }
    }

    /** The frame logged on a [LOG_TAG] [line], or null: another line, or a box that is not HiWorld's. */
    fun frameFromLog(line: String): Frame? {
        val at = line.indexOf(LOG_MARK)
        if (at < 0) return null
        val hex = line.substring(at + LOG_MARK.length).trim().takeWhile { Character.digit(it, 16) >= 0 }
        if (hex.length < 10 || hex.length % 2 != 0 || !hex.startsWith("5AA5", ignoreCase = true)) return null
        val bytes = IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }
        return Frame(bytes[3], bytes.copyOfRange(4, bytes.size - 1))
    }

    /**
     * The doors of a [COMMAND_DOORS] frame, in [PROP_DOORS]'s order: bits 7 to 3 of its third byte, set when open.
     * One car confirmed (Clio IV, HiWorld decoder LNP002).
     */
    fun doors(frame: Frame): List<Boolean>? {
        if (frame.command != COMMAND_DOORS || frame.data.size < 3) return null
        return (7 downTo 3).map { frame.data[2] shr it and 1 == 1 }
    }
}
