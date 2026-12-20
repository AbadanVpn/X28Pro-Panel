package com.abadanvpn.x28manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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

private data class Reservation(var ip: String, var mac: String)

@Composable
internal fun DhcpFirewallTab(client: ModemClient) {
    DhcpCard(client)
    ReservationCard(client)
    FirewallSwitchCard(client)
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

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(3, tr("تنظیمات DHCP")) }
        val json = result.json
        if (result.ok && json != null) {
            raw = json
            dhcpServer = json.optString("dhcpServer") == "1"
            ipBegin = json.optString("ipBegin")
            ipEnd = json.optString("ipEnd")
            mainDns = json.optString("main_dns")
            viceDns = json.optString("vice_dns")
            expireHours = json.optString("expireTime").removeSuffix("h")
            loaded = true
        } else {
            status = result.error ?: tr("خواندن DHCP ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("سرور DHCP و شبکه خانه")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(tr("آدرس خود مودم (LAN)"), raw?.optString("lanIp").orEmpty())
        KeyValueRow(tr("ماسک شبکه"), raw?.optString("netMask").orEmpty())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("سرور DHCP روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = dhcpServer, onCheckedChange = { dhcpServer = it })
        }
        if (dhcpServer) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ipBegin, onValueChange = { ipBegin = it.trim() },
                label = { Text(tr("شروع بازه IP")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ipEnd, onValueChange = { ipEnd = it.trim() },
                label = { Text(tr("پایان بازه IP")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mainDns, onValueChange = { mainDns = it.trim() },
                label = { Text(tr("DNS اصلی")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = viceDns, onValueChange = { viceDns = it.trim() },
                label = { Text(tr("DNS دوم")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = expireHours,
                onValueChange = { expireHours = it.filter { c -> c.isDigit() } },
                label = { Text(tr("مدت اجاره IP (ساعت)")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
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
                        .put("lanIp", current.optString("lanIp"))
                        .put("netMask", current.optString("netMask"))
                        .put("dhcpServer", if (dhcpServer) "1" else "0")
                    if (dhcpServer) {
                        extra.put("main_dns", mainDns)
                            .put("vice_dns", viceDns)
                            .put("ipBegin", ipBegin)
                            .put("ipEnd", ipEnd)
                            .put("expireTime", expireHours + "h")
                            .put("ipv6_mode", current.optString("ipv6_mode"))
                            .put("ipv6_startIp", current.optString("ipv6_startIp"))
                            .put("ipv6_endIp", current.optString("ipv6_endIp"))
                            .put("ipv6_main_dns", current.optString("ipv6_main_dns"))
                            .put("ipv6_vice_dns", current.optString("ipv6_vice_dns"))
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(3, tr("تنظیمات DHCP"), extra)
                    }
                    busy = false
                    status = if (result.ok) tr("تنظیمات DHCP ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) {
                        delay(3000)
                        load()
                    }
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

    suspend fun load() {
        val lease = withContext(Dispatchers.IO) {
            client.getCmd(115, tr("رزرو IP"))
        }
        val binding = withContext(Dispatchers.IO) {
            client.getCmd(24, tr("اتصال IP و مک"), JSONObject().put("getfun", true))
        }
        reservations.clear()
        val datas = lease.json?.optJSONArray("datas")
        if (datas != null) {
            for (i in 0 until datas.length()) {
                val obj = datas.optJSONObject(i) ?: continue
                reservations.add(
                    Reservation(obj.optString("ip"), obj.optString("mac"))
                )
            }
        }
        ipBand = binding.json?.optJSONArray("datas") ?: JSONArray()
        loaded = true
        if (!lease.ok) {
            status = lease.error ?: tr("خواندن رزروها ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    fun syncBinding() {
        // Keep unrelated IP-MAC binding rules; refresh reservation entries.
        val kept = JSONArray()
        for (i in 0 until ipBand.length()) {
            val obj = ipBand.optJSONObject(i) ?: continue
            if (obj.optString("remark") != "IP Reservation") {
                kept.put(obj)
            }
        }
        reservations.forEach { reservation ->
            kept.put(
                JSONObject()
                    .put("remark", "IP Reservation")
                    .put("ip", reservation.ip)
                    .put("enableRule", true)
                    .put("ippro", "IPV4")
                    .put("mac", reservation.mac)
                    .put("flag", "1")
            )
        }
        ipBand = kept
    }

    SectionCard(tr("رزرو IP ثابت (مثلاً برای PS5)")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (reservations.isEmpty()) {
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
                TextButton(onClick = { editingIndex = index }) { Text(tr("ویرایش")) }
                TextButton(onClick = { reservations.removeAt(index) }) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                reservations.add(Reservation("", ""))
                editingIndex = reservations.lastIndex
            }) { Text(tr("افزودن رزرو")) }
            Button(
                onClick = { confirmSave = true },
                enabled = !busy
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
                onDismiss = { editingIndex = null },
                onSave = { edited ->
                    reservations[index] = edited
                    editingIndex = null
                }
            )
        }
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
                    syncBinding()
                    val datas = JSONArray()
                    reservations.forEach { reservation ->
                        datas.put(
                            JSONObject()
                                .put("ip", reservation.ip)
                                .put("mac", reservation.mac)
                        )
                    }
                    val bindingResult = withContext(Dispatchers.IO) {
                        client.postCmd(
                            24, tr("اتصال IP و مک"),
                            JSONObject().put("success", true).put("datas", ipBand)
                        )
                    }
                    val applyResult = withContext(Dispatchers.IO) {
                        client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                    }
                    val leaseResult = withContext(Dispatchers.IO) {
                        client.postCmd(
                            115, tr("رزرو IP"),
                            JSONObject().put("success", true).put("datas", datas)
                        )
                    }
                    busy = false
                    val ok = bindingResult.ok && applyResult.ok && leaseResult.ok
                    status = if (ok) {
                        tr("رزروها ذخیره شد؛ چند ثانیه طول می‌کشد تا مودم اعمال کند.")
                    } else {
                        leaseResult.error ?: bindingResult.error
                        ?: tr("ذخیره‌ی رزرو ناموفق بود")
                    }
                    statusError = !ok
                    if (ok) {
                        delay(5000)
                        load()
                    }
                }
            }
        )
    }
}

@Composable
private fun ReservationEditDialog(
    reservation: Reservation,
    onDismiss: () -> Unit,
    onSave: (Reservation) -> Unit
) {
    var ip by remember { mutableStateOf(reservation.ip) }
    var mac by remember { mutableStateOf(reservation.mac) }
    AlertDialog(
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
            }
        },
        confirmButton = {
            Button(onClick = { onSave(Reservation(ip, mac)) }) {
                Text(tr("ثبت در لیست"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف")) }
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

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(367, tr("فایروال"), JSONObject().put("success", true))
        }
        val json = result.json
        if (json != null && json.has("fw_switch")) {
            fwSwitch = json.optString("fw_switch") == "1"
            level = json.optString("level", "low").ifEmpty { "low" }
            loaded = true
        } else {
            status = result.error ?: tr("خواندن فایروال ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("فایروال مودم")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("فایروال روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = fwSwitch, onCheckedChange = { fwSwitch = it })
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("low" to tr("کم"), "medium" to tr("متوسط"), "high" to tr("زیاد"))
                .forEach { (value, label) ->
                    FilterChip(
                        selected = level == value,
                        onClick = { level = value },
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
            tr("پورت‌فوروارد، DMZ و UPnP در نسخه بعدی می‌آید؛ فایل‌های آن بخش ") +
                tr("پنل در capture قبلی جا مانده و ابزار گرفتنشان را هم آماده کرده‌ام."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال تنظیمات فایروال؟"),
            text = tr("صفحه‌ی پنل بعد از این تغییر تازه‌سازی می‌شود و ممکن است ") +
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
                    busy = false
                    status = if (result.ok) tr("فایروال ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}
