package app.maxus9.dash.core

import java.io.File

/** The profile that ships in the app, read from the project folder. */
val MAXUS9 = CarProfile.parse(File("src/main/assets/cars/maxus9.json").readText())

val AIONV = CarProfile.parse(File("src/main/assets/cars/aionv.json").readText())

val OTHER = CarProfile.parse(File("src/main/assets/cars/other.json").readText())

/**
 * An invented car for the tests, with other addresses and fewer values. It is not
 * any real model.
 */
val SMALL_CAR_TEXT = """{
  "format": 1, "id": "testcar", "name": "Test Car",
  "identify": { "ecu": "7E0", "did": "F197", "contains": "TESTBMS" },
  "ecus": [ { "id": "7E0", "name": "Battery (TBMS)", "about": "Battery" }, { "id": "7E1", "name": "Motor (TMCU)", "about": "Motor" } ],
  "values": {
    "CURRENT": { "ecu": "7E0", "did": "1404", "bytes": 2, "scale": 0.1, "offset": -1000, "min": -900, "max": 900, "confirmed": false },
    "PACK_V": { "ecu": "7E0", "did": "1401", "bytes": 2, "scale": 0.1, "min": 100, "max": 600, "confirmed": false },
    "SOC": { "ecu": "7E0", "did": "111A", "bytes": 1, "scale": 0.5, "min": 0, "max": 100, "confirmed": false },
    "MOTOR_RPM": { "ecu": "7E1", "did": "1110", "bytes": 2, "scale": 1, "offset": -20000, "min": -20000, "max": 20000, "confirmed": false },
    "SOH": { "ecu": "7E0", "did": "111E", "bytes": 1, "scale": 0.5, "min": 0, "max": 110, "confirmed": false }
  }
}"""
val SMALL_CAR = CarProfile.parse(SMALL_CAR_TEXT)

/** Answers as that car. */
class SmallCarLink : DemoLink() {
    private var header = ""
    override fun reply(cmd: String): String {
        if (cmd.startsWith("ATSH ")) header = cmd.drop(5)
        if (!cmd.startsWith("22 ")) return super.reply(cmd)
        return when ("$header ${cmd.drop(3)}") {
            "7E0 14 04" -> "7E8056214042774"          // 10100 -> 10 A
            "7E0 14 01" -> "7E8056214010FA0"          // 4000 -> 400 V
            "7E0 11 1A" -> "7E80462111A7E"            // 63 %
            "7E0 11 1E" -> "7E80462111EC4"            // 98 %
            "7E1 11 10" -> "7E9056211104E20"          // 20000 -> 0 rpm
            "7E0 F1 97" -> "7E8100A62F197544553\r7E82154424D53AAAAAA"
            else -> "NO DATA"
        }
    }
}
