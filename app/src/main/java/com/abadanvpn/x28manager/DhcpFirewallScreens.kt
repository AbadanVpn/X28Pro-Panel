package com.abadanvpn.x28manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class Reservation(
    var ip: String,
    var mac: String,
    /** Original modem object, so unknown fields survive the round-trip. */
    var raw: JSONObject? = null
)

/** True/false when [lanIp]/[netMask] are known, null when unknown. */
internal fun ipInLanSubnet(ip: String, lanIp: String, netMask: String): Boolean? {
    val ipValue = Validators.ipv4ToLong(ip) ?: return false
    val lanValue = Validators.ipv4ToLong(lanIp) ?: return null
    // An invalid mask (0.0.0.0, non-contiguous, /32) makes subnet
    // membership unverifiable: null, never a guessed true/false.
    if (!Validators.isValidNetmask(netMask)) return null
    val maskValue = Validators.ipv4ToLong(netMask) ?: return null
    return (ipValue and maskValue) == (lanValue and maskValue)
}

internal fun isLanNetworkOrBroadcast(
    ip: String,
    lanIp: String,
    netMask: String
): Boolean {
    val ipValue = Validators.ipv4ToLong(ip) ?: return false
    val lanValue = Validators.ipv4ToLong(lanIp) ?: return false
    val maskValue = Validators.ipv4ToLong(netMask) ?: return false
    if (maskValue == 0L) return false
    val network = lanValue and maskValue
    val broadcast = network or (maskValue.inv() and 0xFFFFFFFFL)
    return ipValue == network || ipValue == broadcast
}

private fun isBadMac(mac: String): Boolean {
    val normalized = Validators.normalizeMac(mac)
    if (normalized == "FF:FF:FF:FF:FF:FF" ||
        normalized == "00:00:00:00:00:00"
    ) return true
    val firstOctet = normalized.substringBefore(":").toIntOrNull(16)
        ?: return true
    return firstOctet % 2 == 1 // multicast bit
}

/**
 * Raw value of [key] to resend unchanged, or null when the modem did
 * not send it (absent fields stay absent). Type is preserved.
 */
internal fun preservedRawField(raw: JSONObject?, key: String): Any? =
    if (raw != null && raw.has(key) && !raw.isNull(key)) raw.opt(key)
    else null

private fun bindingKey(ip: String, mac: String): String =
    Validators.normalizeMac(mac) + "|" +
        Validators.normalizeDigits(ip).trim()

/**
 * True when a reservation's IP or MAC collides with an existing
 * IP-MAC binding that is not its own loaded "IP Reservation" binding.
 * Orphan reservation bindings (no matching lease at load, kept in
 * the payload) count as conflicts too — except an exact IP+MAC match,
 * which adopts the orphan instead of duplicating it.
 */
internal fun reservationBindingConflict(
    ip: String,
    mac: String,
    bindings: JSONArray,
    orphanBindingKeys: Set<String>
): Boolean {
    val resIp = Validators.normalizeDigits(ip).trim()
    val resMac = Validators.normalizeMac(mac)
    for (i in 0 until bindings.length()) {
        val rule = bindings.optJSONObject(i) ?: continue
        val ruleIp = Validators.normalizeDigits(rule.optString("ip")).trim()
        val ruleMac = Validators.normalizeMac(rule.optString("mac"))
        val sameIp = ruleIp == resIp
        val sameMac = ruleMac == resMac
        if (!sameIp && !sameMac) continue
        val isReservation = rule.optString("remark") == "IP Reservation"
        val isOrphan = isReservation &&
            bindingKey(ruleIp, ruleMac) in orphanBindingKeys
        when {
            // The reservation's own loaded binding: editing its IP
            // or MAC is not a conflict with itself.
            isReservation && !isOrphan -> continue
            // Exact match with an orphan adopts it (the payload
            // builder de-duplicates on the same key).
            isOrphan && sameIp && sameMac -> continue
            else -> return true
        }
    }
    return false
}

/**
 * The modem's original "IP Reservation" binding for exactly this
 * IP+MAC pair (unknown fields preserved), or null. Matching on MAC
 * alone could reuse another device's binding object.
 */
internal fun originalReservationBinding(
    ip: String,
    mac: String,
    bindings: JSONArray
): JSONObject? {
    val resIp = Validators.normalizeDigits(ip).trim()
    val resMac = Validators.normalizeMac(mac)
    for (i in 0 until bindings.length()) {
        val obj = bindings.optJSONObject(i) ?: continue
        if (obj.optString("remark") == "IP Reservation" &&
            Validators.normalizeDigits(obj.optString("ip")).trim() == resIp &&
            Validators.normalizeMac(obj.optString("mac")) == resMac
        ) {
            return JSONObject(obj.toString())
        }
    }
    return null
}

@Composable
internal fun DhcpCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf<JSONObject?>(null) }
    var dhcpServer by remember { mutableStateOf(true) }
    var ipBegin by remember { mutableStateOf("") }
    var ipEnd by remember { mutableStateOf("") }
    var mainDns by remember { mutableStateOf("") }
    var viceDns by remember { mutableStateOf("") }
    var expireHours by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) { client.getCmd(3, tr("تنظیمات DHCP")) }
        val json = result.json
        // Gate on every field the save payload writes back, including
        // lanIp/netMask. The ipv6_* set is resent only when present:
        // firmware may omit it (notably while DHCP is off), and that
        // must not block saving.
        val gateOk = result.ok && json != null &&
            json.optString("dhcpServer") in listOf("0", "1") &&
            listOf(
                "ipBegin", "ipEnd", "main_dns", "vice_dns", "expireTime",
                "lanIp", "netMask"
            ).all { json.has(it) } &&
            Validators.isValidIpv4(json.optString("lanIp")) &&
            // A 0.0.0.0 or non-contiguous mask would make every
            // subnet check below meaningless; never save with it.
            Validators.isValidNetmask(json.optString("netMask"))
        if (gateOk && json != null) {
            raw = json
            dhcpServer = json.optString("dhcpServer") == "1"
            ipBegin = json.optString("ipBegin")
            ipEnd = json.optString("ipEnd")
            mainDns = json.optString("main_dns")
            viceDns = json.optString("vice_dns")
            expireHours = json.optString("expireTime").removeSuffix("h")
            loaded = true
            loadFailed = false
            status = null
            statusError = false
            return true
        } else if (keepFormOnFailure && loaded) {
            status = tr("ذخیره انجام شد ولی خواندن دوباره ناموفق بود؛ فرم با مقادیر فعلی نگه داشته شد.")
            statusError = true
            return false
        } else {
            loaded = false
            loadFailed = true
            status = result.error ?: tr("خواندن DHCP ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("سرور DHCP و شبکه خانه")) {
        StatusLine(status, statusError)
        if (!loaded) {
            if (loadFailed) {
                OutlinedButton(onClick = { scope.launch { load() } }) {
                    Text(tr("تلاش دوباره"))
                }
            } else {
                Text(tr("در حال خواندن از مودم…"), color = Muted)
            }
            return@SectionCard
        }
        KeyValueRow(tr("آدرس خود مودم (LAN)"), raw?.optString("lanIp").orEmpty())
        KeyValueRow(tr("ماسک شبکه"), raw?.optString("netMask").orEmpty())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("سرور DHCP روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = dhcpServer, onCheckedChange = { dhcpServer = it },
                enabled = !busy
            )
        }
        if (dhcpServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ipBegin, onValueChange = { ipBegin = it.trim() },
                label = { Text(tr("شروع بازه IP")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ipEnd, onValueChange = { ipEnd = it.trim() },
                label = { Text(tr("پایان بازه IP")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mainDns, onValueChange = { mainDns = it.trim() },
                label = { Text(tr("DNS اصلی")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = viceDns, onValueChange = { viceDns = it.trim() },
                label = { Text(tr("DNS دوم")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = expireHours,
                onValueChange = { expireHours = it.filter { c -> c.isDigit() } },
                label = { Text(tr("مدت اجاره IP (ساعت)")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                val error = when {
                    dhcpServer && (!Validators.isValidIpv4(ipBegin) ||
                        !Validators.isValidIpv4(ipEnd)) ->
                        tr("IP شروع و پایان بازه DHCP معتبر نیست")
                    dhcpServer && !Validators.isIpRangeOrdered(ipBegin, ipEnd) ->
                        tr("شروع بازه DHCP نباید از پایان آن بزرگ‌تر باشد")
                    dhcpServer && mainDns.isNotEmpty() &&
                        !Validators.isValidIpv4(mainDns) ->
                        tr("DNS اصلی معتبر نیست")
                    dhcpServer && viceDns.isNotEmpty() &&
                        !Validators.isValidIpv4(viceDns) ->
                        tr("DNS دوم معتبر نیست")
                    dhcpServer && !Validators.isPositiveInt(expireHours, 8760) ->
                        tr("مدت اجاره IP باید عددی مثبت (ساعت) باشد")
                    dhcpServer && (
                        ipInLanSubnet(
                            ipBegin,
                            raw?.optString("lanIp").orEmpty(),
                            raw?.optString("netMask").orEmpty()
                        ) == null ||
                            ipInLanSubnet(
                                ipEnd,
                                raw?.optString("lanIp").orEmpty(),
                                raw?.optString("netMask").orEmpty()
                            ) == null
                        ) ->
                        tr("آدرس LAN مودم خوانده نشد؛ اول «خواندن دوباره» را بزن تا زیرشبکه بررسی شود.")
                    dhcpServer && (
                        ipInLanSubnet(
                            ipBegin,
                            raw?.optString("lanIp").orEmpty(),
                            raw?.optString("netMask").orEmpty()
                        ) == false ||
                            ipInLanSubnet(
                                ipEnd,
                                raw?.optString("lanIp").orEmpty(),
                                raw?.optString("netMask").orEmpty()
                            ) == false
                        ) ->
                        tr("بازه DHCP باید داخل زیرشبکه‌ی LAN مودم باشد")
                    dhcpServer && (
                        ipRangeContains(
                            ipBegin, ipEnd, raw?.optString("lanIp").orEmpty()
                        ) ||
                            isLanNetworkOrBroadcast(
                                ipBegin,
                                raw?.optString("lanIp").orEmpty(),
                                raw?.optString("netMask").orEmpty()
                            ) ||
                            isLanNetworkOrBroadcast(
                                ipEnd,
                                raw?.optString("lanIp").orEmpty(),
                                raw?.optString("netMask").orEmpty()
                            )
                        ) ->
                        tr("بازه DHCP نباید شامل آدرس خود مودم یا آدرس شبکه/پخش باشد")
                    else -> null
                }
                if (error != null) {
                    status = error
                    statusError = true
                } else {
                    confirmSave = true
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ذخیره‌ی تنظیمات DHCP")) }
        Text(
            tr("آدرس خود مودم را در این نسخه عوض نمی‌کنیم تا دسترسی به پنل قطع نشود. ") +
                tr("خاموش‌کردن DHCP یعنی دستگاه‌های خانه دیگر IP خودکار نمی‌گیرند."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال تنظیمات DHCP؟"),
            text = tr("دستگاه‌های خانه ممکن است IP جدید بگیرند و چند لحظه از شبکه بیفتند."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val current = raw ?: JSONObject()
                    val extra = JSONObject()
                        .put(
                            "lanIp",
                            Validators.normalizeDigits(current.optString("lanIp"))
                                .trim()
                        )
                        .put(
                            "netMask",
                            Validators.normalizeDigits(current.optString("netMask"))
                                .trim()
                        )
                        .put("dhcpServer", if (dhcpServer) "1" else "0")
                    // Port binding of the LAN/DHCP config: resent
                    // unchanged when the modem sent it, never dropped
                    // or invented.
                    preservedRawField(current, "bindPort0")?.let {
                        extra.put("bindPort0", it)
                    }
                    if (dhcpServer) {
                        extra.put(
                            "main_dns",
                            Validators.normalizeDigits(mainDns).trim()
                        )
                            .put(
                                "vice_dns",
                                Validators.normalizeDigits(viceDns).trim()
                            )
                            .put(
                                "ipBegin",
                                Validators.normalizeDigits(ipBegin).trim()
                            )
                            .put(
                                "ipEnd",
                                Validators.normalizeDigits(ipEnd).trim()
                            )
                            .put(
                                "expireTime",
                                Validators.normalizeDigits(expireHours).trim() +
                                    "h"
                            )
                        // Resent unchanged only when the modem sent
                        // them; absent ipv6_* fields stay absent.
                        listOf(
                            "ipv6_mode", "ipv6_startIp", "ipv6_endIp",
                            "ipv6_main_dns", "ipv6_vice_dns"
                        ).forEach { key ->
                            if (current.has(key)) {
                                extra.put(key, current.optString(key))
                            }
                        }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(3, tr("تنظیمات DHCP"), extra)
                    }
                    // busy held through the reload delay.
                    if (result.ok) {
                        delay(3000)
                        if (load(keepFormOnFailure = true)) {
                            status = tr("تنظیمات DHCP ذخیره شد.")
                            statusError = false
                        }
                    } else {
                        status = result.error ?: tr("ذخیره ناموفق بود")
                        statusError = true
                    }
                    busy = false
                }
            }
        )
    }
}

@Composable
internal fun ReservationCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val reservations = remember { mutableStateListOf<Reservation>() }
    var ipBand by remember { mutableStateOf(JSONArray()) }
    var loaded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var addingNew by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var lanIp by remember { mutableStateOf("") }
    var lanNetMask by remember { mutableStateOf("") }
    // "MAC|IP" keys of IP Reservation bindings that had no matching
    // lease at load time: orphans are kept, never silently deleted.
    var orphanBindingKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    suspend fun load(): Boolean {
        val lease = withContext(Dispatchers.IO) {
            client.getCmd(115, tr("رزرو IP"))
        }
        val binding = withContext(Dispatchers.IO) {
            client.getCmd(24, tr("اتصال IP و مک"), JSONObject().put("getfun", true))
        }
        // LAN address (cmd 3) is part of the save gate: without a
        // verified LAN subnet a reservation cannot be checked, and
        // an unverifiable reservation must never be saved.
        val network = withContext(Dispatchers.IO) {
            client.getCmd(3, tr("تنظیمات DHCP"))
        }
        val lanKnown = network.ok && network.json != null &&
            !ModemClient.hasErrorIndicators(network.json) &&
            Validators.isValidIpv4(network.json.optString("lanIp")) &&
            Validators.isValidNetmask(network.json.optString("netMask"))
        if (lanKnown && network.json != null) {
            lanIp = network.json.optString("lanIp")
            lanNetMask = network.json.optString("netMask")
        } else {
            lanIp = ""
            lanNetMask = ""
        }
        // Missing/null datas = empty list; malformed datas blocks saving.
        val leaseDatas = ModemClient.datasList(lease.json)
        val bindingDatas = ModemClient.datasList(binding.json)
        val hasNonObject = (lease.ok && leaseDatas == null) ||
            (binding.ok && bindingDatas == null)
        // cmd 24 AND cmd 115 must both succeed before any save: saving
        // after a failed load would wipe reservations/bindings.
        loadedOk = lease.ok && binding.ok && lanKnown &&
            leaseDatas != null && bindingDatas != null && !hasNonObject
        if (loadedOk && leaseDatas != null && bindingDatas != null) {
            reservations.clear()
            for (i in 0 until leaseDatas.length()) {
                val obj = leaseDatas.optJSONObject(i) ?: continue
                reservations.add(
                    Reservation(
                        obj.optString("ip"), obj.optString("mac"),
                        raw = JSONObject(obj.toString())
                    )
                )
            }
            ipBand = bindingDatas
            val leaseKeys = reservations.map {
                Validators.normalizeMac(it.mac) + "|" +
                    Validators.normalizeDigits(it.ip).trim()
            }.toSet()
            val orphans = mutableSetOf<String>()
            for (i in 0 until bindingDatas.length()) {
                val obj = bindingDatas.optJSONObject(i) ?: continue
                if (obj.optString("remark") == "IP Reservation") {
                    val key = Validators.normalizeMac(obj.optString("mac")) +
                        "|" + Validators.normalizeDigits(obj.optString("ip"))
                            .trim()
                    if (key !in leaseKeys) orphans.add(key)
                }
            }
            orphanBindingKeys = orphans
            status = null
            statusError = false
        }
        loaded = true
        if (!loadedOk) {
            status = when {
                hasNonObject ->
                    tr("فهرست رزرو یا اتصال IP و مک مورد نامعتبر دارد؛ ذخیره غیرفعال است")
                !lanKnown ->
                    tr("آدرس LAN مودم خوانده نشد؛ اول «خواندن دوباره» را بزن تا زیرشبکه بررسی شود.")
                else -> lease.error ?: binding.error
                    ?: tr("خواندن رزروها ناموفق بود")
            }
            statusError = true
        }
        return loadedOk
    }

    LaunchedEffect(Unit) { load() }

    /**
     * Builds the cmd 24 payload on a copy; local state ([ipBand],
     * [reservations]) is never mutated before the modem confirms.
     * Unrelated bindings and orphan IP Reservation bindings are kept.
     */
    fun buildBindingDatas(): JSONArray {
        val kept = JSONArray()
        val keptKeys = mutableSetOf<String>()
        for (i in 0 until ipBand.length()) {
            val obj = ipBand.optJSONObject(i) ?: continue
            val key = Validators.normalizeMac(obj.optString("mac")) + "|" +
                Validators.normalizeDigits(obj.optString("ip")).trim()
            if (obj.optString("remark") != "IP Reservation" ||
                key in orphanBindingKeys
            ) {
                kept.put(JSONObject(obj.toString()))
                keptKeys.add(key)
            }
        }
        reservations.forEach { reservation ->
            val mac = Validators.normalizeMac(reservation.mac)
            val ip = Validators.normalizeDigits(reservation.ip).trim()
            if ((mac + "|" + ip) in keptKeys) return@forEach
            // Reuse the modem's original binding object (unknown
            // fields preserved) only for the exact IP+MAC pair.
            val original = originalReservationBinding(ip, mac, ipBand)
            kept.put(
                Validators.mergedJson(
                    original,
                    JSONObject()
                        .put("remark", "IP Reservation")
                        .put("ip", ip)
                        .put("enableRule", true)
                        .put("ippro", "IPV4")
                        .put("mac", mac)
                        // flag:"1" is part of the panel's own reservation
                        // binding shape (staticIp.js), so it stays.
                        .put("flag", "1")
                )
            )
        }
        return kept
    }

    SectionCard(tr("رزرو IP ثابت (مثلاً برای PS5)")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (!loadedOk) {
            OutlinedButton(onClick = { scope.launch { load() } }) {
                Text(tr("تلاش دوباره"))
            }
        } else if (reservations.isEmpty()) {
            Text(tr("رزروی ثبت نشده است."), color = Muted)
        }
        reservations.forEachIndexed { index, reservation ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(reservation.ip, fontWeight = FontWeight.Bold)
                    Text(reservation.mac, color = Muted, fontSize = 13.sp)
                }
                TextButton(
                    onClick = { editingIndex = index },
                    enabled = loadedOk && !busy
                ) { Text(tr("ویرایش")) }
                TextButton(
                    onClick = { reservations.removeAt(index) },
                    enabled = loadedOk && !busy
                ) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { addingNew = true },
                enabled = loadedOk && !busy && reservations.size < 32
            ) { Text(tr("افزودن رزرو")) }
            Button(
                onClick = {
                    val invalid = reservations.any { reservation ->
                        !Validators.isValidIpv4(reservation.ip) ||
                            !Validators.isValidMac(reservation.mac) ||
                            isBadMac(reservation.mac)
                    }
                    val duplicate = reservations.map {
                        Validators.normalizeDigits(it.ip).trim()
                    }.distinct().size != reservations.size ||
                        reservations.map {
                            Validators.normalizeMac(it.mac)
                        }.distinct().size != reservations.size
                    val lanUnknown = reservations.any { reservation ->
                        ipInLanSubnet(reservation.ip, lanIp, lanNetMask) ==
                            null
                    }
                    val outsideLan = reservations.any { reservation ->
                        ipInLanSubnet(reservation.ip, lanIp, lanNetMask) ==
                            false ||
                            Validators.normalizeDigits(reservation.ip)
                                .trim() == lanIp ||
                            isLanNetworkOrBroadcast(
                                reservation.ip, lanIp, lanNetMask
                            )
                    }
                    // Conflict with an unrelated or orphan binding
                    // rule (same IP or MAC) must be resolved by the
                    // user, not overwritten or duplicated.
                    val conflict = reservations.any { reservation ->
                        reservationBindingConflict(
                            reservation.ip, reservation.mac,
                            ipBand, orphanBindingKeys
                        )
                    }
                    when {
                        invalid -> {
                            status = tr("همه‌ی رزروها باید IP و مک‌آدرس معتبر داشته باشند")
                            statusError = true
                        }
                        duplicate -> {
                            status = tr("IP یا مک‌آدرس تکراری در رزروها هست")
                            statusError = true
                        }
                        reservations.size > 32 ||
                            buildBindingDatas().length() > 32 -> {
                            status = tr("تعداد رزروها یا اتصال‌های IP و مک از سقف ۳۲ بیشتر است")
                            statusError = true
                        }
                        lanUnknown -> {
                            status = tr("آدرس LAN مودم خوانده نشد؛ اول «خواندن دوباره» را بزن تا زیرشبکه بررسی شود.")
                            statusError = true
                        }
                        outsideLan -> {
                            status = tr("IP رزروشده باید داخل زیرشبکه‌ی LAN و غیر از آدرس خود مودم باشد")
                            statusError = true
                        }
                        conflict -> {
                            status = tr("IP یا مک‌آدرس رزرو با یک قانون اتصال IP و مک دیگر تداخل دارد")
                            statusError = true
                        }
                        else -> confirmSave = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("ذخیره‌ی رزروها")) }
        }
        Text(
            tr("مک‌آدرس PS5 را از تنظیمات شبکه‌ی خودش بردار. IP رزروشده باید ") +
                tr("داخل بازه‌ی DHCP و غیر از آدرس خود مودم باشد."),
            color = Muted, fontSize = 13.sp
        )
    }

    editingIndex?.let { index ->
        if (index in reservations.indices) {
            ReservationEditDialog(
                reservation = reservations[index],
                lanIp = lanIp, lanNetMask = lanNetMask,
                onDismiss = { editingIndex = null },
                onSave = { edited ->
                    reservations[index] = edited
                    editingIndex = null
                }
            )
        }
    }

    if (addingNew) {
        // Draft only joins the list on confirm; cancel leaves no empty row.
        ReservationEditDialog(
            reservation = Reservation("", ""),
            lanIp = lanIp, lanNetMask = lanNetMask,
            onDismiss = { addingNew = false },
            onSave = { edited ->
                reservations.add(edited)
                addingNew = false
            }
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("ذخیره‌ی رزروهای IP؟"),
            text = tr("رزروها روی مودم اعمال می‌شود؛ دستگاه موردنظر بعد از ") +
                tr("اتصال دوباره همان IP را می‌گیرد."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val bindingDatas = buildBindingDatas()
                    val datas = JSONArray()
                    reservations.forEach { reservation ->
                        datas.put(
                            Validators.mergedJson(
                                reservation.raw,
                                JSONObject()
                                    .put(
                                        "ip",
                                        Validators.normalizeDigits(
                                            reservation.ip
                                        ).trim()
                                    )
                                    .put(
                                        "mac",
                                        Validators.normalizeMac(
                                            reservation.mac
                                        )
                                    )
                            )
                        )
                    }
                    // Panel order: binding (24) first, then apply-filter
                    // (20), then the lease itself (115, judged flag=="0").
                    // Stop at the first failed stage and report exactly
                    // which stages already went through.
                    val bindingResult = withContext(Dispatchers.IO) {
                        client.postCmd(
                            24, tr("اتصال IP و مک"),
                            JSONObject().put("success", true)
                                .put("datas", bindingDatas)
                        )
                    }
                    // cmd 24 and cmd 20 are judged by success==1.
                    val bindingOk =
                        ModemClient.successOneSuccess(bindingResult)
                    val applyResult = if (bindingOk) {
                        withContext(Dispatchers.IO) {
                            client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                        }
                    } else {
                        null
                    }
                    val applyOk = applyResult != null &&
                        ModemClient.successOneSuccess(applyResult)
                    val leaseResult = if (applyOk) {
                        withContext(Dispatchers.IO) {
                            client.postCmd(
                                115, tr("رزرو IP"),
                                JSONObject().put("success", true)
                                    .put("datas", datas)
                            )
                        }
                    } else {
                        null
                    }
                    val ok = bindingOk && applyOk &&
                        leaseResult?.ok == true
                    val stageError = when {
                        ok -> null
                        !bindingOk -> bindingResult.error
                            ?: tr("اتصال IP و مک (مرحله‌ی اول) ناموفق بود؛ چیزی اعمال نشد")
                        !applyOk -> applyResult?.error
                            ?: tr("اتصال IP و مک ذخیره شد ولی اعمال فیلتر (مرحله‌ی دوم) ناموفق بود و رزرو IP فرستاده نشد؛ فهرست دوباره خوانده شد")
                        else -> leaseResult?.error
                            ?: tr("اتصال و فیلتر اعمال شد ولی ذخیره‌ی رزرو IP (مرحله‌ی سوم) ناموفق بود؛ فهرست دوباره خوانده شد")
                    }
                    // busy held through the delay and the reload.
                    if (ok) {
                        delay(5000)
                        load()
                        status = tr("رزروها ذخیره شد؛ چند ثانیه طول می‌کشد تا مودم اعمال کند.")
                        statusError = false
                    } else if (bindingOk) {
                        // Partial success: reload so the list shows the
                        // modem's real state, then keep the stage error.
                        load()
                        status = stageError
                        statusError = true
                    } else {
                        status = stageError
                        statusError = true
                    }
                    busy = false
                }
            }
        )
    }
}

@Composable
private fun ReservationEditDialog(
    reservation: Reservation,
    lanIp: String = "",
    lanNetMask: String = "",
    onDismiss: () -> Unit,
    onSave: (Reservation) -> Unit
) {
    var ip by remember { mutableStateOf(reservation.ip) }
    var mac by remember { mutableStateOf(reservation.mac) }
    var error by remember { mutableStateOf<String?>(null) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("رزرو IP")) },
        text = {
            Column {
                OutlinedTextField(
                    value = ip, onValueChange = { ip = it.trim() },
                    label = { Text(tr("IP ثابت، مثل 192.168.70.50")) },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mac, onValueChange = { mac = it.trim().uppercase() },
                    label = { Text(tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")) },
                    singleLine = true
                )
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(trStatus(it), color = Color(0xFFFCA5A5), fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when {
                    !Validators.isValidIpv4(ip) ->
                        error = tr("IP ثابت معتبر نیست")
                    !Validators.isValidMac(mac) || isBadMac(mac) ->
                        error = tr("مک‌آدرس معتبر نیست")
                    ipInLanSubnet(ip, lanIp, lanNetMask) == null ->
                        error = tr("آدرس LAN مودم خوانده نشد؛ اول «خواندن دوباره» را بزن تا زیرشبکه بررسی شود.")
                    ipInLanSubnet(ip, lanIp, lanNetMask) == false ||
                        Validators.normalizeDigits(ip).trim() == lanIp ||
                        isLanNetworkOrBroadcast(ip, lanIp, lanNetMask) ->
                        error = tr("IP رزروشده باید داخل زیرشبکه‌ی LAN و غیر از آدرس خود مودم باشد")
                    else -> onSave(
                        reservation.copy(
                            ip = Validators.normalizeDigits(ip).trim(),
                            mac = Validators.normalizeMac(mac)
                        )
                    )
                }
            }) {
                Text(tr("ثبت در لیست"))
            }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
        }
    )
}

@Composable
internal fun FirewallSwitchCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var fwSwitch by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf("low") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(367, tr("فایروال"), JSONObject().put("success", true))
        }
        val json = result.json
        // Gate on both payload fields; a missing level must not be
        // written back as the "low" default.
        if (result.ok && json != null &&
            json.optString("fw_switch") in listOf("0", "1") &&
            json.optString("level") in listOf("low", "medium", "high")
        ) {
            fwSwitch = json.optString("fw_switch") == "1"
            level = json.optString("level")
            loaded = true
            loadFailed = false
            status = null
            statusError = false
            return true
        } else if (keepFormOnFailure && loaded) {
            status = tr("ذخیره انجام شد ولی خواندن دوباره ناموفق بود؛ فرم با مقادیر فعلی نگه داشته شد.")
            statusError = true
            return false
        } else {
            loaded = false
            loadFailed = true
            status = result.error ?: tr("خواندن فایروال ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("فایروال مودم")) {
        StatusLine(status, statusError)
        if (!loaded) {
            if (loadFailed) {
                OutlinedButton(onClick = { scope.launch { load() } }) {
                    Text(tr("تلاش دوباره"))
                }
            } else {
                Text(tr("در حال خواندن از مودم…"), color = Muted)
            }
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("فایروال روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = fwSwitch, onCheckedChange = { fwSwitch = it },
                enabled = !busy
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("low" to tr("کم"), "medium" to tr("متوسط"), "high" to tr("زیاد"))
                .forEach { (value, label) ->
                    FilterChip(
                        selected = level == value,
                        onClick = { level = value },
                        enabled = !busy,
                        label = { Text(tr("سطح %s").format(tr(label))) }
                    )
                }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ذخیره‌ی فایروال")) }
        Text(
            tr("پورت‌فوروارد، DMZ و UPnP در بخش فایروال همین اپ در دسترس‌اند."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال تنظیمات فایروال؟"),
            text = (if (!fwSwitch) {
                tr("هشدار جدی: فایروال مودم خاموش می‌شود و شبکه‌ی خانه بی‌حفاظ‌تر می‌شود؛ فقط اگر دلیل مشخصی داری خاموشش کن. مطمئنی؟") + " "
            } else {
                ""
            }) + tr("صفحه‌ی پنل بعد از این تغییر تازه‌سازی می‌شود و ممکن است ") +
                tr("لازم باشد دوباره وارد اپ شوی."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            367, tr("فایروال"),
                            JSONObject()
                                .put("fw_switch", if (fwSwitch) "1" else "0")
                                .put("level", level)
                                .put("success", true)
                        )
                    }
                    // busy held through the reload; success status is
                    // set after it so the reload cannot erase it.
                    if (result.ok) {
                        if (load(keepFormOnFailure = true)) {
                            status = tr("فایروال ذخیره شد.")
                            statusError = false
                        }
                    } else {
                        status = result.error ?: tr("ذخیره ناموفق بود")
                        statusError = true
                    }
                    busy = false
                }
            }
        )
    }
}

/** True when [target] lies inside the inclusive IPv4 range begin..end. */
internal fun ipRangeContains(begin: String, end: String, target: String): Boolean {
    fun toLong(ip: String): Long? {
        val parts = Validators.normalizeDigits(ip).trim().split(".")
        if (parts.size != 4) return null
        var value = 0L
        for (part in parts) {
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            value = (value shl 8) or octet.toLong()
        }
        return value
    }
    val b = toLong(begin) ?: return false
    val e = toLong(end) ?: return false
    val t = toLong(target) ?: return false
    return t in minOf(b, e)..maxOf(b, e)
}
