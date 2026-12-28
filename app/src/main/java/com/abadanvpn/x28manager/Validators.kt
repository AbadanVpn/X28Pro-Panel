package com.abadanvpn.x28manager

import org.json.JSONObject

/**
 * Shared input validators, mirroring the vendor panel's own checks where
 * known (panel captures). All functions are pure and side-effect free;
 * UI code turns a `false` into a Persian [tr] error message.
 */
internal object Validators {

    /**
     * Persian/Arabic digits -> ASCII and the Persian decimal separator
     * (٫) -> '.', so numeric input can be sent as-is. The Persian comma
     * (،) is deliberately left alone: it can appear in text fields.
     */
    fun normalizeDigits(value: String): String = buildString(value.length) {
        for (c in value) {
            append(
                when (c) {
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    '\u066B' -> '.'
                    else -> c
                }
            )
        }
    }

    /**
     * Unsigned decimal only: a signed value ("+80", "-0") is invalid
     * even though toIntOrNull() would parse it into range. Persian/
     * Arabic digits are normalized first. Null when not unsigned.
     */
    fun parseUnsignedInt(value: String): Int? {
        val text = normalizeDigits(value).trim()
        if (text.isEmpty() || !text.all { it in '0'..'9' }) return null
        return text.toIntOrNull()
    }

    fun isValidIpv4(value: String): Boolean {
        val parts = normalizeDigits(value).trim().split(".")
        if (parts.size != 4) return false
        return parts.all { part ->
            // Only ASCII digits after Persian/Arabic normalization:
            // Char.isDigit() also accepts other Unicode digits (e.g.
            // Devanagari), which must not reach toInt()/the modem.
            part.isNotEmpty() && part.length <= 3 &&
                part.all { it in '0'..'9' } &&
                (part.length == 1 || !part.startsWith("0")) &&
                (part.toIntOrNull() ?: -1) in 0..255
        }
    }

    /** Numeric value of a dotted IPv4 address, or null if invalid. */
    fun ipv4ToLong(value: String): Long? {
        if (!isValidIpv4(value)) return null
        return normalizeDigits(value).trim().split(".")
            .fold(0L) { acc, part ->
                (acc shl 8) or (part.toLongOrNull() ?: return null)
            }
    }

    /** Single IPv4 or an inclusive "begin-end" IPv4 range with begin <= end. */
    fun isValidIpv4OrRange(value: String): Boolean {
        val text = normalizeDigits(value).trim()
        if (!text.contains("-")) return isValidIpv4(text)
        val sides = text.split("-")
        if (sides.size != 2) return false
        val begin = ipv4ToLong(sides[0]) ?: return false
        val end = ipv4ToLong(sides[1]) ?: return false
        return begin <= end
    }

    fun isIpRangeOrdered(begin: String, end: String): Boolean {
        val b = ipv4ToLong(begin) ?: return false
        val e = ipv4ToLong(end) ?: return false
        return b <= e
    }

    /** Accepts AA:BB:CC:DD:EE:FF, AA-BB-… or 12 plain hex digits. */
    fun isValidMac(value: String): Boolean {
        val text = normalizeDigits(value).trim()
        return text.matches(Regex("(?i)[0-9a-f]{2}([:-][0-9a-f]{2}){5}")) ||
            text.matches(Regex("(?i)[0-9a-f]{12}"))
    }

    /**
     * A MAC that can belong to one device: valid format, not
     * multicast (odd first octet, incl. broadcast FF:…), not the
     * all-zero address. Panel checkMac + checkInvalidMac.
     */
    fun isValidUnicastMac(value: String): Boolean {
        if (!isValidMac(value)) return false
        val normalized = normalizeMac(value)
        if (normalized == "00:00:00:00:00:00") return false
        val first = normalized.substring(0, 2).toIntOrNull(16) ?: return false
        return first and 1 == 0
    }

    /**
     * Host IPv4 for tunnel endpoints (panel ipFormat): a real host
     * address — first octet not 0/127 and below 224 (no multicast),
     * last octet not 0/255.
     */
    fun isValidHostIpv4(value: String): Boolean {
        val text = normalizeDigits(value).trim()
        if (!isValidIpv4(text)) return false
        val parts = text.split(".").map { it.toInt() }
        return parts[0] != 0 && parts[0] != 127 && parts[0] < 224 &&
            parts[3] != 0 && parts[3] != 255
    }

    /** Canonical AA:BB:CC:DD:EE:FF form, or the input unchanged if invalid. */
    fun normalizeMac(value: String): String {
        if (!isValidMac(value)) return value.trim()
        val hex = normalizeDigits(value)
            .filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        return hex.uppercase().chunked(2).joinToString(":")
    }

    /**
     * Contiguous IPv4 netmask usable for a LAN: rejects 0.0.0.0,
     * 255.255.255.255 (/32, no hosts) and non-contiguous masks such
     * as 255.0.255.0, which would make subnet checks meaningless.
     */
    fun isValidNetmask(value: String): Boolean {
        val mask = ipv4ToLong(value) ?: return false
        if (mask == 0L || mask == 0xFFFFFFFFL) return false
        val inv = mask.inv() and 0xFFFFFFFFL
        return inv and (inv + 1) == 0L
    }

    fun isValidPort(value: String): Boolean {
        val port = parseUnsignedInt(value) ?: return false
        return isValidPort(port)
    }

    fun isValidPort(port: Int): Boolean = port in 1..65535

    /** Optional port field: empty is allowed, otherwise 1..65535. */
    fun isValidOptionalPort(value: String): Boolean =
        normalizeDigits(value).trim().isEmpty() || isValidPort(value)

    /** SSID: non-empty, no ';', at most 32 bytes when UTF-8 encoded. */
    fun isValidSsid(value: String): Boolean =
        value.isNotEmpty() && !value.contains(';') &&
            value.toByteArray(Charsets.UTF_8).size <= 32

    /**
     * Wi-Fi key: 8..63 characters. Empty is only acceptable on an open
     * network ([openNetwork] = panel authenticationType "0").
     */
    fun isValidWifiKey(value: String, openNetwork: Boolean): Boolean =
        if (value.isEmpty()) {
            openNetwork
        } else {
            // Panel rule: 8..63 chars and no ';'.
            value.length in 8..63 && !value.contains(';')
        }

    /** MTU bounds per APN IP type: IPv4 576..1500, IPv6(-involved) 1280..1500. */
    fun isValidMtu(value: String, ipType: String): Boolean {
        val mtu = parseUnsignedInt(value) ?: return false
        val min = if (ipType.uppercase().contains("V6") ||
            ipType.uppercase().contains("IPV6")
        ) 1280 else 576
        return mtu in min..1500
    }

    fun mtuRange(ipType: String): IntRange =
        if (ipType.uppercase().contains("V6")) 1280..1500 else 576..1500

    /**
     * Comma-separated PCI list: every entry numeric (4G PCI 0..503,
     * 5G PCI 0..1007; the union bound is used). Empty is allowed here;
     * callers decide whether at least one list must be non-empty.
     */
    fun isValidPciList(value: String): Boolean {
        val text = normalizeDigits(value).trim()
        if (text.isEmpty()) return true
        return text.split(",").all { entry ->
            val pci = parseUnsignedInt(entry)
            pci != null && pci in 0..1007
        }
    }

    fun normalizePciList(value: String): String =
        normalizeDigits(value).split(",").map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(",") { entry ->
                // Strip a leading '+' and leading zeros ("+0123" -> "123");
                // invalid entries pass through for the validator to reject.
                entry.removePrefix("+").toIntOrNull()?.toString() ?: entry
            }

    /** Canonical port text: "+080" -> "80"; invalid input passes through. */
    fun normalizePort(value: String): String {
        val text = normalizeDigits(value).trim()
        return text.removePrefix("+").toIntOrNull()?.toString() ?: text
    }

    fun isPositiveInt(value: String, max: Int = Int.MAX_VALUE): Boolean {
        val number = parseUnsignedInt(value) ?: return false
        return number in 1..max
    }

    /**
     * Hostname or IPv4 literal (e.g. a VPN server address); no spaces.
     * Hostnames are ASCII LDH only: Unicode/IDN names must be given in
     * punycode form (xn--…), which is plain ASCII and passes. A
     * numeric top-level label (example.123) is not a hostname.
     */
    fun isValidHost(value: String): Boolean {
        val text = value.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return false
        if (isValidIpv4(text)) return true
        // All-numeric dotted text (999.999.999.999) is a broken IPv4
        // literal, not a hostname.
        val normalized = normalizeDigits(text)
        if (normalized.all { it in '0'..'9' || it == '.' }) return false
        if (text.length > 253 || text.startsWith(".") || text.endsWith(".")) {
            return false
        }
        val labels = text.split(".")
        // Numeric TLD: example.123 / host.999 are neither a valid
        // hostname nor a valid IPv4 literal.
        if (labels.size > 1 &&
            labels.last().all { it in '0'..'9' }
        ) {
            return false
        }
        return labels.all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                // ASCII letters/digits/hyphen only (punycode xn--…
                // included); Char.isLetterOrDigit() would also accept
                // Persian/Unicode letters the modem cannot resolve.
                label.all {
                    it in 'a'..'z' || it in 'A'..'Z' ||
                        it in '0'..'9' || it == '-'
                } &&
                !label.startsWith("-") && !label.endsWith("-")
        }
    }

    /**
     * Host value as sent to the modem: an IP-like host typed with
     * Persian/Arabic digits ("۱۹۲.۱۶۸.۷۰.۱") is normalized to ASCII,
     * while a hostname keeps its exact characters (its digits are
     * part of the name and a Persian-digit hostname is invalid).
     */
    fun normalizeHost(value: String): String {
        val text = value.trim()
        val normalized = normalizeDigits(text)
        return if (isValidIpv4(normalized)) normalized else text
    }

    /** Domain for URL filters; a leading "*." wildcard is allowed. */
    fun isValidDomain(value: String): Boolean {
        val text = value.trim().removePrefix("*.")
        return text.contains(".") && isValidHost(text) && !isValidIpv4(text)
    }

    /** Unsigned ASCII-digit text only (no sign, no Unicode digits). */
    private fun isUnsignedAsciiNumber(text: String): Boolean =
        text.isNotEmpty() && text.all { it in '0'..'9' }

    /** "HH:mm" 24-hour clock time. Signed parts ("+1:30") are invalid. */
    fun isValidTimeOfDay(value: String): Boolean {
        val parts = normalizeDigits(value).trim().split(":")
        if (parts.size != 2) return false
        // toIntOrNull() alone would accept "+1"/"-0" and non-ASCII
        // digits; clock fields are unsigned decimal only. (Persian/
        // Arabic digits were normalized to ASCII above.)
        if (!isUnsignedAsciiNumber(parts[0]) ||
            !isUnsignedAsciiNumber(parts[1])
        ) {
            return false
        }
        val hour = parts[0].toIntOrNull() ?: return false
        val minute = parts[1].toIntOrNull() ?: return false
        return parts[0].length in 1..2 && parts[1].length == 2 &&
            hour in 0..23 && minute in 0..59
    }

    /** Comma-separated weekday numbers 0..6 (0 = Sunday, panel convention). */
    fun isValidScheduleDays(value: String): Boolean {
        val text = normalizeDigits(value).trim()
        if (text.isEmpty()) return false
        val entries = text.split(",").map { it.trim() }
        // Signed entries ("+1", "-0") and non-ASCII digits are invalid
        // even though toIntOrNull() would parse them into range.
        if (!entries.all { isUnsignedAsciiNumber(it) }) return false
        val days = entries.map { it.toIntOrNull() }
        return days.all { it != null && it in 0..6 } &&
            days.distinct().size == days.size
    }

    /**
     * Panel login password rule (jquery.validate `login_password` in the
     * panel capture): 8..63 chars, at least one digit, one letter and one
     * special character, no spaces, Latin-1 only.
     */
    fun isValidPanelPassword(value: String): Boolean {
        if (value.length !in 8..63) return false
        if (value.any { it == ' ' || it.code > 0xFF }) return false
        val hasDigit = value.any { it in '0'..'9' }
        val hasLetter = value.any { it.isLetter() }
        val hasSpecial = value.any {
            it in "`~!@%#\$^&*()=|{}':;',\\[\\].<>-_/?+"
        }
        return hasDigit && hasLetter && hasSpecial
    }

    /**
     * Merge [edits] onto a copy of [original] so unknown fields the modem
     * sent survive a round-trip untouched.
     */
    fun mergedJson(original: JSONObject?, edits: JSONObject): JSONObject {
        val out = if (original != null) JSONObject(original.toString())
        else JSONObject()
        val keys = edits.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out.put(key, edits.get(key))
        }
        return out
    }
}
