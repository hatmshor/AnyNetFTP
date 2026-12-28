package com.anynetftp.app.share

data class WifiQrCredentials(
    val ssid: String,
    val password: String,
    val authType: String = "WPA"
)

object WifiQrCodec {
    fun encode(ssid: String, password: String, authType: String = "WPA"): String {
        val escSsid = escape(ssid)
        val escPass = escape(password)
        val type = if (password.isEmpty()) "nopass" else authType
        return if (type == "nopass") {
            "WIFI:T:nopass;S:$escSsid;;"
        } else {
            "WIFI:T:$type;S:$escSsid;P:$escPass;;"
        }
    }

    fun parse(raw: String): WifiQrCredentials? {
        if (!raw.startsWith("WIFI:", ignoreCase = true)) return null
        val body = raw.substring(5)
        var ssid = ""
        var password = ""
        var auth = "WPA"

        val parts = splitUnescaped(body, ';')
        for (part in parts) {
            val colon = part.indexOf(':')
            if (colon <= 0) continue
            val key = part.substring(0, colon).uppercase()
            val value = unescape(part.substring(colon + 1))
            when (key) {
                "S" -> ssid = value
                "P" -> password = value
                "T" -> auth = value.ifBlank { "WPA" }
            }
        }
        return if (ssid.isNotBlank()) WifiQrCredentials(ssid, password, auth) else null
    }

    private fun escape(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace(":", "\\:")
    }

    private fun unescape(value: String): String {
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 1 < value.length) {
                sb.append(value[i + 1])
                i += 2
            } else {
                sb.append(value[i])
                i++
            }
        }
        return sb.toString()
    }

    private fun splitUnescaped(input: String, delimiter: Char): List<String> {
        val list = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (ch in input) {
            if (escaped) {
                current.append('\\').append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == delimiter) {
                if (current.isNotEmpty()) list.add(current.toString())
                current.setLength(0)
            } else {
                current.append(ch)
            }
        }
        if (current.isNotEmpty()) list.add(current.toString())
        return list
    }
}
