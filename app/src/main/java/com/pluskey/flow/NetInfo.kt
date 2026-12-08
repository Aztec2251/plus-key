package com.pluskey.flow

import com.pluskey.toggles.Toggles

/** Wi-Fi and mobile network details read through Shizuku (no location permission needed). */
object NetInfo {
    data class Wifi(val ssid: String, val rssi: String, val speed: String, val ip: String, val band: String)
    data class Mobile(val type: String, val carrier: String, val roaming: Boolean, val level: String)

    suspend fun wifi(): Wifi? {
        val r = Toggles.exec("cmd wifi status")
        if (!r.ok) return null
        val o = r.output
        val ssid = Regex("SSID: \"(.*?)\"").find(o)?.groupValues?.get(1)
            ?: Regex("connected to \"(.*?)\"").find(o)?.groupValues?.get(1) ?: ""
        val freq = Regex("Frequency: (\\d+)").find(o)?.groupValues?.get(1)?.toIntOrNull()
        return Wifi(
            ssid = ssid,
            rssi = Regex("RSSI: (-?\\d+)").find(o)?.groupValues?.get(1) ?: "",
            speed = Regex("Link speed: (\\d+)").find(o)?.groupValues?.get(1) ?: "",
            ip = Regex("IP: /?(\\d+\\.\\d+\\.\\d+\\.\\d+)").find(o)?.groupValues?.get(1) ?: "",
            band = when { freq == null -> ""; freq >= 5925 -> "6 GHz"; freq >= 4900 -> "5 GHz"; else -> "2.4 GHz" },
        )
    }

    suspend fun mobile(): Mobile? {
        val r = Toggles.exec(
            "echo \"D=\$(dumpsys telephony.registry | grep -m1 -o 'TelephonyDisplayInfo {[^}]*}')\"; " +
                "echo \"O=\$(getprop gsm.operator.alpha)\"; echo \"R=\$(getprop gsm.operator.isroaming)\"; " +
                "echo \"S=\$(dumpsys telephony.registry | grep -m1 mSignalStrength)\""
        )
        if (!r.ok) return null
        val lines = r.output.lines().associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val d = lines["D"].orEmpty()
        val net = Regex("network=(\\w+)").find(d)?.groupValues?.get(1).orEmpty()
        val over = Regex("overrideNetwork=(\\w+)").find(d)?.groupValues?.get(1).orEmpty()
        val level = Regex("level=(\\d)").findAll(lines["S"].orEmpty()).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()
        return Mobile(
            type = generation(net, over),
            carrier = lines["O"].orEmpty().split(',').firstOrNull { it.isNotBlank() }.orEmpty().trim(),
            roaming = lines["R"].orEmpty().split(',').any { it.trim() == "true" },
            level = level?.toString() ?: "",
        )
    }

    fun generation(net: String, over: String): String = when {
        over.startsWith("NR") || net == "NR" -> "5G"
        net.startsWith("LTE") || over.startsWith("LTE") -> "4G"
        net in setOf("UMTS", "HSDPA", "HSUPA", "HSPA", "HSPAP", "EVDO_0", "EVDO_A", "EVDO_B", "EHRPD", "TD_SCDMA") -> "3G"
        net in setOf("GPRS", "EDGE", "CDMA", "1xRTT", "GSM", "IDEN") -> "2G"
        else -> "none"
    }
}
