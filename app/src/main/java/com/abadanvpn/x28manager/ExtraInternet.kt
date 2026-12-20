package com.abadanvpn.x28manager

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ------------------------------------------------------------ helpers

@Composable
private fun ExtraSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(tr(label), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ExtraChoiceRow(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    onChange: (String) -> Unit
) {
    Text(tr(label), color = Muted, fontSize = 13.sp)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (optValue, optLabel) ->
            FilterChip(
                selected = value == optValue,
                onClick = { onChange(optValue) },
                label = { Text(tr(optLabel)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFF2563EB),
                    selectedLabelColor = Color.White,
                    containerColor = Color(0x99131E3A)
                )
            )
        }
    }
}

private fun formatFlowMb(mb: Double): String = when {
    mb >= 1048576.0 -> "%.2f TB".format(mb / 1048576.0)
    mb >= 1024.0 -> "%.2f GB".format(mb / 1024.0)
    else -> "%.0f MB".format(mb)
}

private fun JSONObject?.str(key: String): String {
    val v = this?.optString(key).orEmpty().trim()
    return if (v == "null" || v == "NULL") "" else v
}

// ------------------------------------------------------------ traffic

@Composable
internal fun TrafficCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var limitOn by remember { mutableStateOf(false) }
    var limitSize by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("1") }
    var startDate by remember { mutableStateOf("1") }
    var usedMb by remember { mutableStateOf<Double?>(null) }
    var calibrateValue by remember { mutableStateOf("") }
    var calibrateUnit by remember { mutableStateOf("1") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(337, tr("ترافیک")) }
        val json = result.json
        if (json != null) {
            limitOn = json.str("limitSwitch") == "1"
            limitSize = json.str("limitSize")
            unit = json.str("flow_limit_unit").ifEmpty { "1" }
            startDate = json.str("startDate").ifEmpty { "1" }
            usedMb = json.str("mon_download_flow").toDoubleOrNull()
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("ترافیک و سقف مصرف")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        usedMb?.let { KeyValueRow(tr("مصرف این دوره"), formatFlowMb(it)) }
        ExtraSwitchRow(tr("سقف مصرف فعال باشد"), limitOn) { limitOn = it }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = limitSize,
            onValueChange = { limitSize = it },
            label = { Text(tr("مقدار سقف")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        ExtraChoiceRow(
            tr("واحد سقف"), unit,
            listOf("0" to "MB", "1" to "GB", "2" to "TB")
        ) { unit = it }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = startDate,
            onValueChange = { startDate = it },
            label = { Text(tr("روز شروع دوره (۱ تا ۲۸)")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            tr("تغییر روز شروع دوره، مصرف ثبت‌شده را پاک می‌کند."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirmAction = "save" }, enabled = !busy) {
                Text(tr("ذخیره"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("کالیبره کردن مصرف"), fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = calibrateValue,
            onValueChange = { calibrateValue = it },
            label = { Text(tr("مصرف واقعی تا الان")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        ExtraChoiceRow(
            tr("واحد کالیبره"), calibrateUnit,
            listOf("0" to "MB", "1" to "GB", "2" to "TB")
        ) { calibrateUnit = it }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { confirmAction = "calibrate" }, enabled = !busy) {
                Text(tr("ثبت مصرف واقعی"))
            }
            OutlinedButton(onClick = { confirmAction = "clear" }, enabled = !busy) {
                Text(tr("پاک کردن مصرف"), color = Color(0xFFFCA5A5))
            }
        }
    }

    confirmAction?.let { action ->
        ConfirmDialog(
            title = when (action) {
                "clear" -> tr("پاک کردن مصرف؟")
                "calibrate" -> tr("ثبت مصرف واقعی؟")
                else -> tr("ذخیره‌ی سقف مصرف؟")
            },
            text = when (action) {
                "clear" -> tr("آمار مصرف این دوره صفر می‌شود.")
                "calibrate" -> tr("مصرف ثبت‌شده با مقدار واردشده جایگزین می‌شود.")
                else -> tr("این تنظیمات روی مودم اعمال می‌شود.")
            },
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                val day = startDate.trim().toIntOrNull()
                if (action == "save" && (day == null || day !in 1..28)) {
                    status = tr("روز شروع دوره باید بین ۱ تا ۲۸ باشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val payload = when (action) {
                        "clear" -> JSONObject().put("statisticsReset", "1")
                        "calibrate" -> {
                            val value = calibrateValue.trim().toDoubleOrNull() ?: 0.0
                            val mb = when (calibrateUnit) {
                                "1" -> value * 1024.0
                                "2" -> value * 1048576.0
                                else -> value
                            }
                            JSONObject()
                                .put("statisticsReset", "1")
                                .put("usedFlow", mb.toLong().toString())
                        }
                        else -> JSONObject()
                            .put("limitSwitch", if (limitOn) 1 else 0)
                            .put("limitSize", limitSize.trim())
                            .put("flow_limit_unit", unit)
                            .put("startDate", startDate.trim())
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(337, tr("ترافیک"), payload)
                    }
                    busy = false
                    status = if (result.ok) tr("انجام شد.")
                    else result.error ?: tr("ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}

// ------------------------------------------------------------ SIM PIN

@Composable
internal fun SimPinCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var pinLocked by remember { mutableStateOf(false) }
    var pukLocked by remember { mutableStateOf(false) }
    var pinSwitchOn by remember { mutableStateOf(false) }
    var pinLeft by remember { mutableStateOf("") }
    var pukLeft by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var puk by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(134, tr("وضعیت سیم‌کارت")) }
        val json = result.json
        if (json != null) {
            pinLocked = json.str("lock_pin_flag") == "1"
            pukLocked = json.str("lock_puk_flag") == "1"
            pinSwitchOn = json.str("lock_pin_switch") == "1"
            pinLeft = json.str("pin_left_times")
            pukLeft = json.str("puk_left_times")
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    @Composable
    fun pinField(label: String, value: String, onChange: (String) -> Unit) {
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(8)) },
            label = { Text(tr(label)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
    }

    SectionCard(tr("PIN سیم‌کارت")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(
            tr("بررسی PIN"),
            if (pinSwitchOn) tr("روشن") else tr("خاموش")
        )
        if (pinLocked) KeyValueRow(tr("وضعیت"), tr("منتظر وارد کردن PIN"))
        if (pukLocked) KeyValueRow(tr("وضعیت"), tr("قفل شده؛ PUK لازم است"))
        if (pinLeft.isNotEmpty()) KeyValueRow(tr("تلاش باقی‌مانده‌ی PIN"), pinLeft)
        if (pukLeft.isNotEmpty()) KeyValueRow(tr("تلاش باقی‌مانده‌ی PUK"), pukLeft)
        Text(
            tr("هشدار: PIN اشتباه چند بار پشت سر هم، سیم‌کارت را قفل می‌کند و PUK اشتباه آن را برای همیشه می‌سوزاند."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        pinField(tr("PIN فعلی"), pin) { pin = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { confirmAction = if (pinSwitchOn) "disable" else "enable" },
                enabled = !busy
            ) {
                Text(if (pinSwitchOn) tr("خاموش کردن بررسی PIN") else tr("روشن کردن بررسی PIN"))
            }
            if (pinLocked) {
                OutlinedButton(onClick = { confirmAction = "unlock" }, enabled = !busy) {
                    Text(tr("باز کردن قفل با PIN"))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("تغییر PIN"), fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(6.dp))
        pinField(tr("PIN جدید"), newPin) { newPin = it }
        pinField(tr("تکرار PIN جدید"), confirmPin) { confirmPin = it }
        Button(onClick = { confirmAction = "change" }, enabled = !busy) {
            Text(tr("تغییر PIN"))
        }
        if (pukLocked) {
            Spacer(Modifier.height(12.dp))
            Text(tr("باز کردن با PUK"), fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(6.dp))
            pinField(tr("کد PUK (۸ رقم)"), puk) { puk = it }
            Button(onClick = { confirmAction = "puk" }, enabled = !busy) {
                Text(tr("باز کردن قفل با PUK و ثبت PIN جدید"))
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
            Text(tr("خواندن دوباره"))
        }
    }

    confirmAction?.let { action ->
        ConfirmDialog(
            title = tr("انجام شود؟"),
            text = tr("اگر PIN یا PUK اشتباه باشد، سیم‌کارت ممکن است قفل شود. مطمئنی؟"),
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                val validPin = pin.length in 4..8
                val validNew = newPin.length in 4..8 && newPin == confirmPin
                val problem = when (action) {
                    "enable", "disable", "unlock" ->
                        if (!validPin) tr("PIN باید ۴ تا ۸ رقم باشد.") else null
                    "change" -> when {
                        !validPin -> tr("PIN فعلی باید ۴ تا ۸ رقم باشد.")
                        newPin != confirmPin -> tr("PIN جدید و تکرارش یکی نیست.")
                        newPin.length !in 4..8 -> tr("PIN جدید باید ۴ تا ۸ رقم باشد.")
                        else -> null
                    }
                    "puk" -> when {
                        puk.length != 8 -> tr("PUK باید دقیقاً ۸ رقم باشد.")
                        !validNew -> tr("PIN جدید و تکرارش را درست وارد کن.")
                        else -> null
                    }
                    else -> null
                }
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    // Panel quirk: enable "0" turns PIN verification ON, "1" turns it OFF.
                    val payload = when (action) {
                        "enable" -> JSONObject().put("subcmd", "1").put("enable", "0").put("pin", pin)
                        "disable" -> JSONObject().put("subcmd", "1").put("enable", "1").put("pin", pin)
                        "unlock" -> JSONObject().put("subcmd", "2").put("pin", pin)
                        "puk" -> JSONObject().put("subcmd", "3").put("puk", puk).put("pin", newPin)
                        else -> JSONObject().put("subcmd", "4").put("enable", "2")
                            .put("pin", pin).put("pinPasswordChange", newPin)
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(51, tr("PIN سیم‌کارت"), payload)
                    }
                    busy = false
                    val ok = result.json?.str("message") == "0" || result.ok
                    status = if (ok) tr("انجام شد؛ چند ثانیه صبر کن و دوباره بخوان.")
                    else result.error ?: tr("ناموفق بود؛ PIN را بررسی کن.")
                    statusError = !ok
                    pin = ""; puk = ""; newPin = ""; confirmPin = ""
                    load()
                }
            }
        )
    }
}

// ------------------------------------------------------------ SIM switch / display / UE

@Composable
internal fun SimSwitchCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("تعویض سیم‌کارت"),
            cmd = 246,
            fields = listOf(
                FField(
                    "current_card_type", tr("سیم فعال"), FType.CHOICE,
                    options = listOf(
                        "0" to tr("سیم‌کارت خارجی"),
                        "1" to tr("سیم داخلی (eSIM)")
                    ),
                    defaultValue = "0"
                )
            ),
            note = tr("هشدار: تعویض سیم اتصال را قطع می‌کند و مودم ممکن است ری‌استارت شود. اگر سیم داخلی فعال نیست، اینترنت قطع می‌ماند.")
        )
    )
}

@Composable
internal fun DisplaySolutionCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf("A") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(235, tr("نمایش 4G/5G")) }
        value = result.json.str("buffer").ifEmpty { "A" }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("نحوه‌ی نمایش 4G/5G")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        ExtraChoiceRow(
            tr("حالت نمایش"), value,
            listOf("A" to "A", "B" to "B", "C" to "C", "D" to "D")
        ) { value = it }
        Spacer(Modifier.height(6.dp))
        Text(
            tr("این تنظیم فقط تعیین می‌کند مودم در چه شرایطی نشان 5G نشان دهد؛ سرعت واقعی را عوض نمی‌کند. A سخت‌گیرانه‌ترین و D خوش‌بینانه‌ترین حالت است."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirm = true }, enabled = !busy) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی نحوه‌ی نمایش؟"),
            text = tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(235, tr("نمایش 4G/5G"), JSONObject().put("value", value))
                    }
                    busy = false
                    status = if (result.ok) tr("ذخیره شد.") else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}

@Composable
internal fun UeConfigCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("تنظیمات آنتن و MIMO"),
            cmd = 287,
            fields = listOf(
                FField("srs_sw", tr("چرخش آنتن SRS"), FType.SWITCH),
                FField("lteSwitch", tr("MIMO در 4G"), FType.SWITCH),
                FField("nrSwitch", tr("MIMO در 5G"), FType.SWITCH)
            ),
            note = tr("طبق راهنمای پنل، این تنظیم‌ها بیشتر در حالت 5G SA اثر دارند.")
        )
    )
}

// ------------------------------------------------------------ network extras

@Composable
internal fun NetworkExtrasCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var roaming by remember { mutableStateOf(false) }
    var flight by remember { mutableStateOf(false) }
    var lteCa by remember { mutableStateOf(false) }
    var nrCa by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(218, tr("حالت شبکه")) }
        val json = result.json
        if (json != null) {
            roaming = json.str("roamingEnable") == "1"
            flight = json.str("flightMode") == "1"
            lteCa = json.str("lteCA") == "1"
            nrCa = json.str("nrCA") == "1"
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("رومینگ، حالت پرواز و تجمیع")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        ExtraSwitchRow(tr("دیتای رومینگ"), roaming) { roaming = it }
        ExtraSwitchRow(tr("حالت پرواز"), flight) { flight = it }
        ExtraSwitchRow(tr("تجمیع فرکانسی 4G (LTE CA)"), lteCa) { lteCa = it }
        ExtraSwitchRow(tr("تجمیع فرکانسی 5G (NR CA)"), nrCa) { nrCa = it }
        Text(
            tr("حالت پرواز اینترنت و پیامک را کامل قطع می‌کند. رومینگ ممکن است هزینه‌ی اضافه داشته باشد."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirmAction = "save" }, enabled = !busy) {
                Text(tr("ذخیره"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("جست‌وجوی دوباره‌ی شبکه"), fontWeight = FontWeight.Bold, color = Color.White)
        Text(
            tr("تاریخچه‌ی شبکه پاک و جست‌وجو از اول انجام می‌شود؛ اتصال چند دقیقه قطع می‌شود."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { confirmAction = "rescan" }, enabled = !busy) {
            Text(tr("جست‌وجوی دوباره"))
        }
    }

    confirmAction?.let { action ->
        ConfirmDialog(
            title = if (action == "rescan") tr("جست‌وجوی دوباره‌ی شبکه؟")
            else tr("ذخیره‌ی تنظیمات شبکه؟"),
            text = if (action == "rescan")
                tr("اتصال چند دقیقه قطع می‌شود؛ مطمئنی؟")
            else tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                busy = true
                scope.launch {
                    var ok = true
                    var error: String? = null
                    suspend fun post(cmd: Int, payload: JSONObject) {
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(cmd, tr("تنظیمات شبکه"), payload)
                        }
                        if (!result.ok) {
                            ok = false
                            error = result.error
                        }
                    }
                    if (action == "rescan") {
                        val result = withContext(Dispatchers.IO) {
                            client.getCmd(288, tr("جست‌وجوی شبکه"))
                        }
                        ok = result.json.str("message") == "0" || result.ok
                        error = result.error
                    } else {
                        post(220, JSONObject().put("roamingEnable", if (roaming) "1" else "0"))
                        post(226, JSONObject().put("flightMode", if (flight) "1" else "0"))
                        post(226, JSONObject().put("lteCA", if (lteCa) "1" else "0"))
                        post(226, JSONObject().put("nrCA", if (nrCa) "1" else "0"))
                    }
                    busy = false
                    status = if (ok) tr("انجام شد.") else error ?: tr("ناموفق بود")
                    statusError = !ok
                    load()
                }
            }
        )
    }
}

// ------------------------------------------------------------ PLMN

private data class PlmnEntry(
    val status: String,
    val operator: String,
    val name: String,
    val plmn: String,
    val act: String
)

@Composable
internal fun PlmnCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val entries = remember { mutableStateListOf<PlmnEntry>() }
    var loaded by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<PlmnEntry?>(null) }

    fun parseList(json: JSONObject?) {
        entries.clear()
        val raw = json.str("sccan_plmn_list")
        raw.split("|").forEach { entry ->
            val parts = entry.split(",")
            if (parts.size >= 5 && parts[1].isNotBlank()) {
                entries.add(PlmnEntry(parts[0], parts[1], parts[2], parts[3], parts[4]))
            }
        }
    }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(228, tr("اپراتورها")) }
        parseList(result.json)
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("اپراتور و PLMN")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else if (entries.isEmpty()) {
            Text(tr("لیستی ثبت نشده؛ اول اسکن کن."), color = Muted)
        } else {
            entries.forEach { entry ->
                val actLabel = when {
                    (entry.act.toIntOrNull() ?: 0) >= 10 -> "5G"
                    (entry.act.toIntOrNull() ?: 0) >= 4 -> "4G"
                    else -> "3G"
                }
                val stateLabel = when (entry.status) {
                    "2" -> tr("فعلی")
                    "1" -> tr("قابل انتخاب")
                    else -> tr("در دسترس نیست")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            listOf(entry.operator, entry.name)
                                .filter { it.isNotBlank() }.joinToString(" • "),
                            fontSize = 14.sp, color = Color.White
                        )
                        Text(
                            "PLMN ${entry.plmn} • $actLabel • $stateLabel",
                            fontSize = 12.sp, color = Muted
                        )
                    }
                    if (entry.status == "1") {
                        TextButton(
                            onClick = {
                                selected = entry
                                confirmAction = "select"
                            },
                            enabled = !busy
                        ) { Text(tr("انتخاب")) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirmAction = "scan" }, enabled = !busy) {
                Text(tr("اسکن اپراتورها"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
        Text(
            tr("اسکن و انتخاب دستی اپراتور اتصال را قطع می‌کند و ممکن است چند دقیقه طول بکشد."),
            color = Muted, fontSize = 13.sp
        )
    }

    GenericFormCard(
        client,
        FormSpec(
            title = tr("قفل PLMN"),
            cmd = 219,
            fields = listOf(
                FField("lockPlmn", tr("قفل PLMN فعال باشد"), FType.SWITCH),
                FField("lockPlmnList", tr("لیست PLMNها با کاما"), FType.TEXT)
            ),
            note = tr("هر PLMN پنج یا شش رقم است؛ حداکثر ۶۴ مورد. قفل اشتباه یعنی قطع کامل اینترنت.")
        )
    )

    confirmAction?.let { action ->
        ConfirmDialog(
            title = if (action == "scan") tr("اسکن اپراتورها؟") else tr("انتخاب این اپراتور؟"),
            text = tr("اتصال قطع می‌شود و برگشت به حالت خودکار ممکن است چند دقیقه طول بکشد؛ مطمئنی؟"),
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (action == "scan") {
                            client.postCmd(
                                228, tr("اسکن اپراتورها"),
                                JSONObject().put("sccan_plmn", "1")
                            )
                        } else {
                            val entry = selected
                            client.postCmd(
                                228, tr("انتخاب اپراتور"),
                                JSONObject()
                                    .put("plmn_select_cmd", "4")
                                    .put("plmn", entry?.plmn.orEmpty())
                                    .put("act", entry?.act.orEmpty())
                            )
                        }
                    }
                    busy = false
                    val ok = if (action == "scan") {
                        result.json.str("sccan_plmn_list").isNotEmpty() || result.ok
                    } else {
                        result.json.str("message") == "0" || result.ok
                    }
                    status = if (ok) tr("انجام شد؛ لیست را دوباره بخوان.")
                    else result.error ?: tr("ناموفق بود")
                    statusError = !ok
                    if (result.json != null) parseList(result.json)
                    load()
                }
            }
        )
    }
}

// ------------------------------------------------------------ phonebook

@Composable
internal fun PhonebookTab(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val contacts = remember { mutableStateListOf<JSONObject>() }
    var loaded by remember { mutableStateOf(false) }
    var total by remember { mutableStateOf("") }
    var capacity by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }

    suspend fun load() {
        contacts.clear()
        var page = 1
        var totalCount = Int.MAX_VALUE
        var lastOk = true
        var lastError: String? = null
        while (contacts.size < totalCount && page <= 100) {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(
                    361, tr("دفترچه تلفن"),
                    JSONObject().put("subcmd", 0).put("per_page", 10).put("page_num", page)
                )
            }
            val json = result.json
            if (!result.ok || json == null) {
                lastOk = false
                lastError = result.error
                break
            }
            total = json.str("dev_used_record_number")
            capacity = json.str("dev_max_record_number")
            totalCount = total.toIntOrNull() ?: 0
            val data = json.optJSONArray("data")
            if (data == null || data.length() == 0) break
            for (i in 0 until data.length()) {
                data.optJSONObject(i)?.let { contacts.add(it) }
            }
            page++
        }
        loaded = true
        if (!lastOk) {
            status = lastError ?: tr("خواندن دفترچه تلفن ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    fun groupLabel(group: String): String = when (group) {
        "family" -> tr("خانواده")
        "friend" -> tr("دوستان")
        "colleague" -> tr("همکاران")
        else -> tr("عمومی")
    }

    SectionCard(tr("دفترچه تلفن")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (total.isNotEmpty()) {
            KeyValueRow(
                tr("تعداد مخاطب"),
                if (capacity.isNotEmpty()) "$total / $capacity" else total
            )
        }
        if (contacts.isEmpty()) {
            Text(tr("مخاطبی ثبت نشده است."), color = Muted)
        }
        contacts.forEach { contact ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        contact.str("name").ifEmpty { tr("بدون نام") },
                        fontSize = 14.sp, color = Color.White
                    )
                    Text(
                        listOf(
                            contact.str("mobilNumber"),
                            contact.str("homeNumber"),
                            contact.str("officeNumber"),
                            contact.str("email"),
                            groupLabel(contact.str("group"))
                        ).filter { it.isNotBlank() }.joinToString(" • "),
                        fontSize = 12.sp, color = Muted
                    )
                }
                TextButton(onClick = { editing = contact }, enabled = !busy) {
                    Text(tr("ویرایش"))
                }
                TextButton(onClick = { deleting = contact }, enabled = !busy) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { adding = true }, enabled = !busy) {
                Text(tr("افزودن مخاطب"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (adding || editing != null) {
        PhonebookEditDialog(
            contact = editing,
            onDismiss = {
                adding = false
                editing = null
            },
            onSave = { payload ->
                val isEdit = editing != null
                adding = false
                editing = null
                busy = true
                scope.launch {
                    payload.put("subcmd", if (isEdit) 1 else 0)
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(360, tr("دفترچه تلفن"), payload)
                    }
                    busy = false
                    val ok = result.json.str("message") == "0" || result.ok
                    status = if (ok) tr("ذخیره شد.") else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }

    deleting?.let { contact ->
        ConfirmDialog(
            title = tr("حذف مخاطب؟"),
            text = tr("«%s» از دفترچه تلفن مودم حذف می‌شود.").format(contact.str("name")),
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            362, tr("دفترچه تلفن"),
                            JSONObject().put("subcmd", 0)
                                .put("delId", contact.str("Id"))
                        )
                    }
                    busy = false
                    val ok = result.json.str("message") == "0" || result.ok
                    status = if (ok) tr("حذف شد.") else result.error ?: tr("حذف ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

@Composable
private fun PhonebookEditDialog(
    contact: JSONObject?,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit
) {
    var name by remember(contact) { mutableStateOf(contact.str("name")) }
    var mobile by remember(contact) { mutableStateOf(contact.str("mobilNumber")) }
    var home by remember(contact) { mutableStateOf(contact.str("homeNumber")) }
    var office by remember(contact) { mutableStateOf(contact.str("officeNumber")) }
    var email by remember(contact) { mutableStateOf(contact.str("email")) }
    var group by remember(contact) {
        mutableStateOf(contact.str("group").ifEmpty { "common" })
    }
    var error by remember(contact) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (contact == null) tr("افزودن مخاطب") else tr("ویرایش مخاطب"))
        },
        text = {
            Column {
                StatusLine(error, true)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(23) },
                    label = { Text(tr("نام")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = mobile,
                    onValueChange = { mobile = it.take(25) },
                    label = { Text(tr("موبایل")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = home,
                    onValueChange = { home = it.take(25) },
                    label = { Text(tr("تلفن خانه")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = office,
                    onValueChange = { office = it.take(25) },
                    label = { Text(tr("تلفن محل کار")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it.take(99) },
                    label = { Text(tr("ایمیل")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                ExtraChoiceRow(
                    tr("گروه"), group,
                    listOf(
                        "common" to tr("عمومی"),
                        "family" to tr("خانواده"),
                        "friend" to tr("دوستان"),
                        "colleague" to tr("همکاران")
                    )
                ) { group = it }
            }
        },
        confirmButton = {
            Button(onClick = {
                val phonePattern = Regex("^[\\d\\+]\\d{1,30}$")
                error = when {
                    name.isBlank() -> tr("نام لازم است.")
                    !phonePattern.matches(mobile.trim()) ->
                        tr("شماره موبایل درست نیست.")
                    home.isNotBlank() && !phonePattern.matches(home.trim()) ->
                        tr("تلفن خانه درست نیست.")
                    office.isNotBlank() && !phonePattern.matches(office.trim()) ->
                        tr("تلفن محل کار درست نیست.")
                    email.isNotBlank() && !email.contains("@") ->
                        tr("ایمیل درست نیست.")
                    else -> null
                }
                if (error == null) {
                    val payload = JSONObject()
                    contact?.let { payload.put("Id", it.str("Id")) }
                    payload
                        .put("location", "1")
                        .put("name", name.trim())
                        .put("mobilNumber", mobile.trim())
                        .put("homeNumber", home.trim())
                        .put("officeNumber", office.trim())
                        .put("email", email.trim())
                        .put("group", group)
                    onSave(payload)
                }
            }) { Text(tr("ذخیره")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف")) }
        }
    )
}

// ------------------------------------------------------------ status extras

@Composable
internal fun StatusExtrasCard(client: ModemClient, results: Map<Int, CmdResult>) {
    val radio = results[205]?.json
    val device = results[207]?.json

    fun pair(a: String, b: String): String {
        val va = radio.str(a)
        val vb = radio.str(b)
        return when {
            va.isNotEmpty() && vb.isNotEmpty() -> "$va / $vb"
            va.isNotEmpty() -> va
            else -> vb
        }
    }

    val rows = mutableListOf<Pair<String, String>>()
    fun add(label: String, value: String) {
        if (value.isNotBlank() && value != "0 / 0") rows.add(label to value)
    }

    add(tr("eNodeB / gNodeB"), pair("ENODEBID", "ENODEBID_5G"))
    add(tr("شناسه سلول (Cell ID)"), pair("CELL_ID", "CELL_ID_5G"))
    add("CQI", pair("CQI", "CQI_5G"))
    add(tr("MCS آپلود"), pair("ul_mcs", "ul_mcs_5g"))
    add(tr("MCS دانلود"), pair("dl_mcs", "dl_mcs_5g"))
    add(tr("پهنای باند کانال"), pair("bandwidth", "bandwidth_5g"))
    add("ECGI / NCGI", pair("ECGI", "NCGI"))
    add(tr("باند فعلی"), pair("currentband", "currentband_5g"))
    add(tr("حداکثر QAM آپلود"), pair("max_ul_qam", "max_ul_qam_5g"))
    add(tr("حداکثر QAM دانلود"), pair("max_dl_qam", "max_dl_qam_5g"))
    if (radio.str("ul64qam_support").isNotEmpty()) {
        add(
            tr("پشتیبانی 64QAM آپلود"),
            if (radio.str("ul64qam_support") == "1") tr("بله") else tr("نه")
        )
    }
    if (radio.str("dl256qam_support").isNotEmpty()) {
        add(
            tr("پشتیبانی 256QAM دانلود"),
            if (radio.str("dl256qam_support") == "1") tr("بله") else tr("نه")
        )
    }
    add("Rank", pair("rank_4g", "rank_5g"))
    add("TAC", pair("tac_4g", "tac_5g"))
    add(tr("PLMN اپراتور"), radio.str("PLMN"))
    add(tr("مدت اتصال فعلی"), radio.str("dial_time"))
    val sessionMb = (radio.str("flow_dl").toDoubleOrNull() ?: 0.0) +
        (radio.str("flow_ul").toDoubleOrNull() ?: 0.0)
    if (sessionMb > 0) add(tr("ترافیک این اتصال"), formatFlowMb(sessionMb))
    radio.str("mon_total_flow").toDoubleOrNull()?.let {
        if (it > 0) add(tr("ترافیک این ماه"), formatFlowMb(it))
    }

    val deviceRows = mutableListOf<Pair<String, String>>()
    fun addDevice(label: String, value: String) {
        if (value.isNotBlank()) deviceRows.add(label to value)
    }
    device.str("cpu_usage").let { if (it.isNotEmpty()) addDevice(tr("مصرف پردازنده"), "$it%") }
    val memoryParts = device.str("memory").split(",")
        .mapNotNull { it.trim().toLongOrNull() }
    if (memoryParts.size >= 4 && memoryParts[0] > 0) {
        val usedPercent = (memoryParts[0] - memoryParts[3]) * 100 / memoryParts[0]
        addDevice(tr("مصرف حافظه"), "$usedPercent%")
    } else {
        addDevice(tr("حافظه آزاد"), device.str("memoryFree"))
    }
    device.str("device_temperature").let {
        if (it.isNotEmpty()) addDevice(tr("دمای دستگاه"), "$it°C")
    }
    val flashTotal = device.str("flash_total").toDoubleOrNull()
    val flashFree = device.str("flash_availeble").toDoubleOrNull()
    if (flashTotal != null && flashFree != null && flashTotal > 0) {
        addDevice(
            tr("حافظه داخلی"),
            tr("%s از %s استفاده شده").format(
                formatFlowMb((flashTotal - flashFree) / 1024.0),
                formatFlowMb(flashTotal / 1024.0)
            )
        )
    }
    addDevice(tr("سرعت پورت‌ها (Mbps)"), device.str("negotiatton_rate"))
    addDevice(tr("مدل برد"), device.str("board_type"))
    addDevice(tr("نسخه سیستم"), device.str("system_version"))

    if (rows.isEmpty() && deviceRows.isEmpty()) return

    if (rows.isNotEmpty()) {
        SectionCard(tr("جزئیات رادیویی شبکه")) {
            rows.forEach { (label, value) -> KeyValueRow(label, value) }
        }
    }
    if (deviceRows.isNotEmpty()) {
        SectionCard(tr("وضعیت سخت‌افزار مودم")) {
            deviceRows.forEach { (label, value) -> KeyValueRow(label, value) }
        }
    }
}

// ------------------------------------------------------------ neighbor cells

@Composable
internal fun NeighborCard(client: ModemClient) {
    var result by remember { mutableStateOf<CmdResult?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    LaunchedEffect(reloadKey) {
        result = withContext(Dispatchers.IO) { client.getCmd(282, tr("دکل‌های همسایه")) }
    }

    SectionCard(tr("دکل‌های همسایه")) {
        val r = result
        if (r == null) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (!r.ok && r.json == null) {
            StatusLine(r.error, true)
        } else {
            val json = r.json
            val networkType = json.str("network_type_str")
            if (networkType.isNotEmpty()) KeyValueRow(tr("نوع شبکه"), networkType)

            @Composable
            fun showCells(title: String, raw: String, isWcdma: Boolean) {
                val cells = raw.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                if (cells.isEmpty()) return
                Spacer(Modifier.height(8.dp))
                Text(tr(title), fontWeight = FontWeight.Bold, color = Color.White)
                cells.forEach { cell ->
                    val parts = cell.split(",").map { it.trim() }
                    val text = if (isWcdma) {
                        "ARFCN ${parts.getOrElse(0) { "-" }} • PSC ${parts.getOrElse(1) { "-" }} • " +
                            "RSCP ${parts.getOrElse(2) { "-" }} • Ec/No ${parts.getOrElse(3) { "-" }}"
                    } else {
                        "ARFCN ${parts.getOrElse(0) { "-" }} • PCI ${parts.getOrElse(1) { "-" }} • " +
                            "RSRP ${parts.getOrElse(2) { "-" }} • RSRQ ${parts.getOrElse(3) { "-" }} • " +
                            "SINR ${parts.getOrElse(4) { "-" }}"
                    }
                    Text(text, fontSize = 13.sp, color = Color.White,
                        modifier = Modifier.padding(vertical = 2.dp))
                }
            }

            showCells(tr("سلول‌های 4G"), json.str("lte_info"), false)
            showCells(tr("سلول‌های 5G"), json.str("nr_info"), false)
            showCells(tr("سلول‌های 3G"), json.str("wcdmaInfo"), true)
            if (json.str("lte_info").isEmpty() && json.str("nr_info").isEmpty() &&
                json.str("wcdmaInfo").isEmpty()
            ) {
                Text(tr("دکل همسایه‌ای گزارش نشده است."), color = Muted)
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            result = null
            reloadKey++
        }) { Text(tr("خواندن دوباره")) }
    }
}

// ------------------------------------------------------------ calibration

@Composable
internal fun CalibrationCard(client: ModemClient) {
    Text(
        tr("این بخش اطلاعات خام کالیبراسیون رادیویی مودم است و برای کاربر عادی لازم نیست؛ پاسخ مودم متن ساده است و ممکن است به‌صورت خام نمایش داده شود."),
        color = Muted, fontSize = 13.sp
    )
    InfoCard(client, 266, tr("کالیبراسیون LTE"))
    InfoCard(client, 267, tr("کالیبراسیون NR"))
    InfoCard(client, 273, tr("اطلاعات ENDC"))
    InfoCard(client, 274, tr("حافظه و فایل‌سیستم"))
}
