package com.abadanvpn.x28manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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

@Composable
internal fun AdvancedTab(client: ModemClient) {
    NetworkModeCard(client)
    BandLockCard(client)
    PciLockCard(client)
    PortForwardCard(client)
    DmzCard(client)
    UpnpCard(client)
}

// ------------------------------------------------------------ network mode

private val NETWORK_MODES = listOf(
    "1" to "فقط 2G", "2" to "فقط 3G", "3" to "3G/2G",
    "4" to "فقط 4G", "40" to "فقط 4G TDD", "20" to "فقط 4G FDD",
    "6" to "4G/3G", "7" to "4G/3G/2G", "C" to "فقط 5G NSA",
    "10" to "فقط 5G SA", "1C" to "5G/4G", "E" to "5G NSA/4G/3G",
    "F" to "5G NSA/4G/3G/2G", "1E" to "5G/4G/3G", "1F" to "همه (خودکار)"
)

private val SUPPORT_MODES = mapOf(
    "3" to listOf("1", "2", "3"),
    "6" to listOf("2", "4", "6"),
    "7" to listOf("1", "2", "3", "4", "7"),
    "C" to listOf("4", "C"),
    "1C" to listOf("4", "C", "10", "1C"),
    "E" to listOf("2", "4", "6", "C", "E"),
    "1E" to listOf("2", "4", "6", "C", "10", "1C", "1E"),
    "F" to listOf("4", "7", "C", "F"),
    "1F" to listOf("4", "7", "C", "10", "1C", "1F")
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkModeCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var support by remember { mutableStateOf("1C") }
    var mode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(256, tr("حالت شبکه"))
        }
        val json = result.json
        if (json != null && json.has("networkMode")) {
            support = json.optString("display_mode", "1C").uppercase().ifEmpty { "1C" }
            mode = json.optString("networkMode", "1C").uppercase()
            loaded = true
        } else {
            status = result.error ?: tr("خواندن حالت شبکه ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("حالت شبکه (4G/5G)")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        val allowed = SUPPORT_MODES[support] ?: SUPPORT_MODES["1C"]!!
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NETWORK_MODES.forEach { (value, label) ->
                FilterChip(
                    selected = mode == value,
                    onClick = { mode = value },
                    label = { Text(tr(label)) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال حالت شبکه")) }
        Text(
            tr("برای سیم‌کارت ایرانسل تو که TD-LTE است، «فقط 4G» یا «فقط 4G TDD» ") +
                tr("معمولاً پایدارتر است؛ ولی اگر آنتن آن حالت ضعیف باشد اینترنت قطع می‌شود ") +
                tr("و باید از پنل برگردانی. اول حالت فعلی را یادداشت کن."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("تغییر حالت شبکه؟"),
            text = tr("مودم دوباره به شبکه وصل می‌شود و اینترنت چند لحظه قطع است."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            256, tr("حالت شبکه"),
                            JSONObject().put("networkMode", mode)
                        )
                    }
                    busy = false
                    status = if (result.ok) tr("حالت شبکه اعمال شد.")
                    else result.error ?: tr("اعمال ناموفق بود")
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

// ------------------------------------------------------------ band lock

private fun hexToBits(hex: String): String {
    if (hex.isEmpty()) return "0000"
    val table = listOf(
        "0000", "0001", "0010", "0011", "0100", "0101", "0110", "0111",
        "1000", "1001", "1010", "1011", "1100", "1101", "1110", "1111"
    )
    return hex.map { ch ->
        val value = ch.digitToIntOrNull(16) ?: 0
        table[value]
    }.joinToString("")
}

/** Bands are 1-indexed bits from the right, like the panel code. */
private fun supportedBands(hex: String): List<Int> {
    val bits = hexToBits(hex).reversed()
    return bits.indices.filter { bits[it] == '1' }.map { it + 1 }
}

private fun lockedBands(maskHex: String): Set<Int> = supportedBands(maskHex).toSet()

private fun bandsToHex(bands: Set<Int>): String {
    if (bands.isEmpty()) return ""
    val size = 128
    val bits = CharArray(size) { '0' }
    bands.forEach { band ->
        if (band in 1..size) bits[band - 1] = '1'
    }
    val binary = bits.joinToString("").reversed().trimStart('0')
    if (binary.isEmpty()) return ""
    val padded = binary.padStart(((binary.length + 3) / 4) * 4, '0')
    return padded.chunked(4).joinToString("") { chunk ->
        chunk.toInt(2).toString(16)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BandLockCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var lock4g by remember { mutableStateOf(false) }
    var lock5g by remember { mutableStateOf(false) }
    var supported4g by remember { mutableStateOf<List<Int>>(emptyList()) }
    var supported5g by remember { mutableStateOf<List<Int>>(emptyList()) }
    val selected4g = remember { mutableStateListOf<Int>() }
    val selected5g = remember { mutableStateListOf<Int>() }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(161, tr("قفل باند"))
        }
        val json = result.json
        if (json != null && (json.has("all_band_4g") || json.has("all_band_5g"))) {
            lock4g = json.optString("band_4g_switch") == "1"
            lock5g = json.optString("band_5g_switch") == "1"
            supported4g = supportedBands(json.optString("all_band_4g"))
            supported5g = supportedBands(json.optString("all_band_5g"))
            selected4g.clear()
            selected4g.addAll(lockedBands(json.optString("band_4g_mask")))
            selected5g.clear()
            selected5g.addAll(lockedBands(json.optString("band_5g_mask")))
            loaded = true
        } else {
            status = result.error ?: tr("خواندن قفل باند ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("قفل باند فرکانسی")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("قفل باند 4G"), modifier = Modifier.weight(1f))
            Switch(checked = lock4g, onCheckedChange = { lock4g = it })
        }
        if (lock4g) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                supported4g.forEach { band ->
                    FilterChip(
                        selected = band in selected4g,
                        onClick = {
                            if (band in selected4g) selected4g.remove(band)
                            else selected4g.add(band)
                        },
                        label = { Text("B$band") }
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("قفل باند 5G"), modifier = Modifier.weight(1f))
            Switch(checked = lock5g, onCheckedChange = { lock5g = it })
        }
        if (lock5g) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                supported5g.forEach { band ->
                    FilterChip(
                        selected = band in selected5g,
                        onClick = {
                            if (band in selected5g) selected5g.remove(band)
                            else selected5g.add(band)
                        },
                        label = { Text("N$band") }
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال قفل باند")) }
        Text(
            tr("هشدار: اگر باند اشتباه قفل شود، مودم آنتن نمی‌گیرد و اینترنت قطع ") +
                tr("می‌شود؛ برگرداندنش از پنل وب ممکن است ولی از اپ، وقتی گوشی روی ") +
                tr("وای‌فای مودم است، هنوز می‌شود قفل را برداشت. باند فعلی را از ") +
                tr("داشبورد ببین و همان را انتخاب کن."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال قفل باند؟"),
            text = tr("مودم دوباره جست‌وجوی شبکه می‌کند و اینترنت چند لحظه قطع است."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            161, tr("قفل باند"),
                            JSONObject()
                                .put("band5gRadio", if (lock5g) "1" else "0")
                                .put("band4gRadio", if (lock4g) "1" else "0")
                                .put("lock5gBand", bandsToHex(selected5g.toSet()))
                                .put("lock4gBand", bandsToHex(selected4g.toSet()))
                        )
                    }
                    busy = false
                    status = if (result.ok) tr("قفل باند اعمال شد.")
                    else result.error ?: tr("اعمال ناموفق بود")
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

// ------------------------------------------------------------ PCI lock

@Composable
internal fun PciLockCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var pciSwitch by remember { mutableStateOf(false) }
    var list4g by remember { mutableStateOf("") }
    var list5g by remember { mutableStateOf("") }
    var scanResult by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(341, tr("قفل دکل (PCI)"))
        }
        val json = result.json
        if (json != null && json.has("pciSwitch")) {
            pciSwitch = json.optString("pciSwitch") == "1"
            list4g = json.optString("pci4gList")
            list5g = json.optString("pci5gList")
            loaded = true
        } else {
            status = result.error ?: tr("خواندن قفل PCI ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("قفل دکل (PCI)")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("قفل PCI روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = pciSwitch, onCheckedChange = { pciSwitch = it })
        }
        if (pciSwitch) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = list4g, onValueChange = { list4g = it.trim() },
                label = { Text(tr("PCIهای 4G با کاما، مثل 123,456")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = list5g, onValueChange = { list5g = it.trim() },
                label = { Text(tr("PCIهای 5G با کاما")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { confirmSave = true },
                enabled = !busy
            ) { Text(tr("اعمال قفل PCI")) }
            OutlinedButton(
                onClick = {
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(
                                342, tr("اسکن دکل‌ها"),
                                JSONObject().put("sccan_pci", "1")
                            )
                        }
                        busy = false
                        val json = result.json
                        scanResult = if (json != null) {
                            val pcis = json.optString("pcid_4g").split(",")
                            val rsrps = json.optString("rsrp_4g").split(",")
                            val earfcns = json.optString("earfcn_4g").split(",")
                            pcis.indices.joinToString("\n") { i ->
                                "PCI ${pcis.getOrElse(i) { "-" }} • " +
                                    "RSRP ${rsrps.getOrElse(i) { "-" }} • " +
                                    "EARFCN ${earfcns.getOrElse(i) { "-" }}"
                            }
                        } else {
                            result.error ?: tr("اسکن ناموفق بود")
                        }
                    }
                },
                enabled = !busy
            ) { Text(tr("اسکن دکل‌های اطراف")) }
        }
        if (scanResult.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(tr("دکل‌های دیده‌شده (4G):"), fontWeight = FontWeight.Bold)
            Text(scanResult, fontSize = 14.sp)
        }
        Text(
            tr("قفل PCI مودم را به دکل‌های مشخصی محدود می‌کند؛ اگر آن دکل ضعیف ") +
                tr("شود، اتصال هم ضعیف می‌ماند. PCI فعلی در داشبورد دیده می‌شود."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال قفل PCI؟"),
            text = tr("مودم دوباره به شبکه وصل می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val extra = JSONObject().put(
                        "pciSwitch", if (pciSwitch) "1" else "0"
                    )
                    if (pciSwitch) {
                        extra.put("pci4gList", list4g)
                            .put("pci5gList", list5g)
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(341, tr("قفل دکل (PCI)"), extra)
                    }
                    busy = false
                    status = if (result.ok) tr("قفل PCI اعمال شد.")
                    else result.error ?: tr("اعمال ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}

// ------------------------------------------------------------ port forward

private data class PortRule(
    var port: String,
    var mappingIp: String,
    var mappingPort: String,
    var protocol: String,
    var remark: String,
    var enabled: Boolean
)

@Composable
internal fun PortForwardCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val rules = remember { mutableStateListOf<PortRule>() }
    var loaded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(27, tr("پورت‌فوروارد"), JSONObject().put("getfun", true))
        }
        rules.clear()
        val datas = result.json?.optJSONArray("datas")
        if (datas != null) {
            for (i in 0 until datas.length()) {
                val obj = datas.optJSONObject(i) ?: continue
                rules.add(
                    PortRule(
                        port = obj.optString("port"),
                        mappingIp = obj.optString("mappingIp"),
                        mappingPort = obj.optString("mappingPort"),
                        protocol = obj.optString("protocol", "TCP"),
                        remark = obj.optString("remark"),
                        enabled = obj.optBoolean("enableRule", true)
                    )
                )
            }
        }
        loaded = true
        if (!result.ok) {
            status = result.error ?: tr("خواندن پورت‌فوروارد ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("پورت‌فوروارد")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (rules.isEmpty()) {
            Text(tr("قانونی ثبت نشده است."), color = Muted)
        }
        rules.forEachIndexed { index, rule ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Checkbox(
                    checked = rule.enabled,
                    onCheckedChange = { rules[index] = rule.copy(enabled = it) }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        "${rule.protocol} ${rule.port} ← ${rule.mappingIp}:${rule.mappingPort}",
                        fontWeight = FontWeight.Bold, fontSize = 14.sp
                    )
                    if (rule.remark.isNotEmpty()) {
                        Text(rule.remark, color = Muted, fontSize = 13.sp)
                    }
                }
                TextButton(onClick = { editingIndex = index }) { Text(tr("ویرایش")) }
                TextButton(onClick = { rules.removeAt(index) }) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                rules.add(PortRule("", "", "", "TCP", "", true))
                editingIndex = rules.lastIndex
            }) { Text(tr("افزودن قانون")) }
            Button(
                onClick = { confirmSave = true },
                enabled = !busy
            ) { Text(tr("اعمال قانون‌ها")) }
        }
        Text(
            tr("یادآوری مهم: چون اینترنت تو پشت CGNAT ایرانسل است، پورت‌فوروارد ") +
                tr("به‌تنهایی NAT تایپ PS5 را عوض نمی‌کند؛ ولی برای شبکه‌ی داخلی ") +
                tr("و وقتی IP عمومی داشته باشی کاربرد دارد."),
            color = Muted, fontSize = 13.sp
        )
    }

    editingIndex?.let { index ->
        if (index in rules.indices) {
            PortRuleEditDialog(
                rule = rules[index],
                onDismiss = { editingIndex = null },
                onSave = { edited ->
                    rules[index] = edited
                    editingIndex = null
                }
            )
        }
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال قانون‌های پورت‌فوروارد؟"),
            text = tr("قانون‌ها روی مودم ذخیره و فیلتر فایروال دوباره اعمال می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val datas = JSONArray()
                    rules.forEach { rule ->
                        datas.put(
                            JSONObject()
                                .put("port", rule.port)
                                .put("mappingIpPort", "${rule.mappingIp}:${rule.mappingPort}")
                                .put("mappingIp", rule.mappingIp)
                                .put("mappingPort", rule.mappingPort)
                                .put("remark", rule.remark)
                                .put("enableRule", rule.enabled)
                                .put("protocol", rule.protocol)
                                .put("ifName", "DEFAULT")
                        )
                    }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            27, tr("پورت‌فوروارد"),
                            JSONObject().put("success", true).put("datas", datas)
                        )
                    }
                    val apply = withContext(Dispatchers.IO) {
                        client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                    }
                    busy = false
                    val ok = save.ok && apply.ok
                    status = if (ok) tr("قانون‌ها اعمال شد.")
                    else save.error ?: tr("اعمال ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

@Composable
private fun PortRuleEditDialog(
    rule: PortRule,
    onDismiss: () -> Unit,
    onSave: (PortRule) -> Unit
) {
    var port by remember { mutableStateOf(rule.port) }
    var mappingIp by remember { mutableStateOf(rule.mappingIp) }
    var mappingPort by remember { mutableStateOf(rule.mappingPort) }
    var protocol by remember { mutableStateOf(rule.protocol) }
    var remark by remember { mutableStateOf(rule.remark) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("قانون پورت‌فوروارد")) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("TCP", "UDP", "TCP/UDP").forEach { value ->
                        FilterChip(
                            selected = protocol == value,
                            onClick = { protocol = value },
                            label = { Text(value, fontSize = 12.sp) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c.isDigit() } },
                    label = { Text(tr("پورت بیرونی")) }, singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mappingIp, onValueChange = { mappingIp = it.trim() },
                    label = { Text(tr("IP دستگاه داخلی")) }, singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mappingPort,
                    onValueChange = { mappingPort = it.filter { c -> c.isDigit() } },
                    label = { Text(tr("پورت داخلی")) }, singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = remark, onValueChange = { remark = it },
                    label = { Text(tr("توضیح")) }, singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    rule.copy(
                        port = port, mappingIp = mappingIp,
                        mappingPort = mappingPort, protocol = protocol,
                        remark = remark
                    )
                )
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف")) }
        }
    )
}

// ------------------------------------------------------------ DMZ / UPnP

@Composable
internal fun DmzCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var dmzSwitch by remember { mutableStateOf(false) }
    var dmzIp by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(
                172, "DMZ",
                JSONObject().put("subcmd", 6).put("success", true)
            )
        }
        val json = result.json
        if (json != null && json.has("enabled")) {
            dmzSwitch = json.optString("enabled") == "1"
            dmzIp = json.optString("ip")
            loaded = true
        } else {
            status = result.error ?: tr("خواندن DMZ ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard("DMZ") {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("DMZ روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = dmzSwitch, onCheckedChange = { dmzSwitch = it })
        }
        if (dmzSwitch) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = dmzIp, onValueChange = { dmzIp = it.trim() },
                label = { Text(tr("IP دستگاه DMZ، مثل IP ثابت PS5")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال DMZ")) }
        Text(
            tr("DMZ همه‌ی ترافیک ورودی را به یک دستگاه می‌فرستد؛ با CGNAT ") +
                tr("ایرانسل اثرش روی NAT تایپ محدود است."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال DMZ؟"),
            text = tr("تنظیم DMZ روی مودم اعمال می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            172, "DMZ",
                            JSONObject()
                                .put("subcmd", 6)
                                .put("success", true)
                                .put("enabled", if (dmzSwitch) "1" else "0")
                                .put("ip", if (dmzSwitch) dmzIp else "")
                        )
                    }
                    busy = false
                    status = if (result.ok) tr("DMZ اعمال شد.")
                    else result.error ?: tr("اعمال ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}

@Composable
internal fun UpnpCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var upnpSwitch by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(333, "UPnP")
        }
        val json = result.json
        if (json != null && json.has("upnpSwitch")) {
            upnpSwitch = json.optString("upnpSwitch") == "1"
            loaded = true
        } else {
            status = result.error ?: tr("خواندن UPnP ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard("UPnP") {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("UPnP روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = upnpSwitch, onCheckedChange = { upnpSwitch = it })
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال UPnP")) }
        Text(
            tr("UPnP به دستگاه‌ها اجازه می‌دهد خودشان پورت باز کنند؛ برای بازی ") +
                tr("مفید است ولی پشت CGNAT ایرانسل محدودیت خودش را دارد."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال UPnP؟"),
            text = tr("تنظیم UPnP روی مودم اعمال می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            333, "UPnP",
                            JSONObject()
                                .put("upnpSwitch", if (upnpSwitch) "1" else "0")
                        )
                    }
                    busy = false
                    status = if (result.ok) tr("UPnP اعمال شد.")
                    else result.error ?: tr("اعمال ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}
