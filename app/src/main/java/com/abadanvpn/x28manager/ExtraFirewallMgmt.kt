package com.abadanvpn.x28manager

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Extra Firewall + Management features (panel Section D). Firmware upload and
// config restore-from-file are intentionally NOT implemented here; see
// FirmwareNoteCard at the end of this file.

private suspend fun applyFilterExtra(client: ModemClient): Boolean =
    withContext(Dispatchers.IO) {
        client.postCmd(20, tr("اعمال فیلتر"), JSONObject()).ok
    }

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
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun ExtraTextField(
    label: String,
    value: String,
    password: Boolean = false,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(tr(label)) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation()
        else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(6.dp))
}

// ------------------------------------------------------------ Firewall

@Composable
internal fun IpMacBindingCard(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 24, title = tr("اتصال IP به مک‌آدرس"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه، مثل 192.168.70.50")),
            RuleField("mac", tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")),
            RuleField("remark", tr("توضیح")),
            RuleField("ippro", tr("نوع IP: IPV4 یا IPV6"), "IPV4")
        ),
        summary = { rule ->
            "${rule.optString("ip")} • ${rule.optString("mac")} ${rule.optString("remark")}"
        },
        note = tr("همین لیست برای رزرو IP ثابت هم استفاده می‌شود؛ قانون‌های رزرو را اینجا حذف نکن. حداکثر حدود ۳۲ قانون.")
    )
}

@Composable
internal fun DdosCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("محافظت DDOS"),
            cmd = 275,
            fields = listOf(FField("ddosSwich", tr("محافظت DDOS روشن باشد"), FType.SWITCH)),
            note = tr("جلوی حمله‌های سیل‌آسا (flood) به مودم را می‌گیرد.")
        )
    )
}

@Composable
internal fun SpeedLimitCard(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 25, title = tr("محدودیت سرعت بر اساس IP"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه، مثل 192.168.70.50")),
            RuleField("maxSpeed", tr("حداکثر سرعت (کیلوبایت بر ثانیه، ۱ تا ۱۰۰۰۰)"), "1024"),
            RuleField("remark", tr("توضیح")),
            RuleField("ippro", tr("نوع IP: IPV4 یا IPV6"), "IPV4")
        ),
        summary = { rule ->
            rule.optString("ip") + tr(" • حداکثر ") + rule.optString("maxSpeed") + " kB/s " +
                rule.optString("remark")
        },
        note = tr("سرعت اینترنت آن IP محدود می‌شود؛ واحد این بخش کیلوبایت بر ثانیه است. حداکثر ۳۲ قانون.")
    )
}

@Composable
internal fun GameAccelCard(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 506, title = tr("شتاب‌دهنده‌ی ترافیک بازی"),
        fields = listOf(
            RuleField("destIp", tr("IP سرور بازی (مقصد)")),
            RuleField("remark", tr("توضیح، مثل اسم بازی")),
            RuleField("ippro", tr("نوع IP: IPV4 یا IPV6"), "IPV4")
        ),
        summary = { rule ->
            "${rule.optString("destIp")} ${rule.optString("remark")}"
        },
        note = tr("ترافیک به IP سرور بازی در اولویت قرار می‌گیرد تا پینگ و لگ کمتر شود. حداکثر ۳۲ قانون.")
    )
}

@Composable
internal fun RemoteWebCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember("remoteWeb") { mutableStateOf(false) }
    var httpType by remember("remoteWeb") { mutableStateOf("") }
    var port by remember("remoteWeb") { mutableStateOf("") }
    var status by remember("remoteWeb") { mutableStateOf<String?>(null) }
    var statusError by remember("remoteWeb") { mutableStateOf(false) }
    var busy by remember("remoteWeb") { mutableStateOf(false) }
    var confirm by remember("remoteWeb") { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(334, tr("دسترسی از راه دور به پنل"))
        }
        val json = result.json
        httpType = json?.optString("http_type").orEmpty()
        port = if (httpType == "2") json?.optString("remoteHttpsPort").orEmpty()
        else json?.optString("remotePort").orEmpty()
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect("remoteWeb") { load() }

    SectionCard(tr("دسترسی از راه دور به پنل")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(
            tr("نوع اتصال فعلی"),
            if (httpType == "2") "HTTPS" else "HTTP"
        )
        ExtraTextField(
            if (httpType == "2") tr("پورت HTTPS از راه دور (۱ تا ۶۵۵۳۵)")
            else tr("پورت HTTP از راه دور (۱ تا ۶۵۵۳۵)"),
            port, onChange = { port = it }
        )
        Text(
            tr("این پورت برای باز کردن پنل مودم از بیرون خانه است؛ فقط وقتی لازم داری عوضش کن. ") +
                tr("با CGNAT اپراتور، از اینترنت به این پورت نمی‌رسی و باز کردنش هم خطر امنیتی دارد."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirm = true }, enabled = !busy) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی پورت دسترسی از راه دور؟"),
            text = tr("پورت پنل از راه دور عوض می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val portNum = port.trim().toIntOrNull()
                if (portNum == null || portNum !in 1..65535) {
                    status = tr("پورت باید عددی بین ۱ تا ۶۵۵۳۵ باشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val field = if (httpType == "2") "remoteHttpsPort" else "remotePort"
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            334, tr("دسترسی از راه دور به پنل"),
                            JSONObject().put(field, portNum)
                        )
                    }
                    val applied = if (save.ok) applyFilterExtra(client) else false
                    busy = false
                    val ok = save.ok && applied
                    status = if (ok) tr("ذخیره شد.") else save.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

@Composable
internal fun AccessControlCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val switchKeys = listOf(
        "enable_web_login_from_lan_sw",
        "enable_icmp_from_lan_sw",
        "enable_web_login_from_wan_sw",
        "enable_icmp_from_wan_sw"
    )
    val ipPrefixes = listOf(
        "lan_ip_for_web_login_",
        "lan_ip_for_icmp_",
        "wan_ip_for_web_login_",
        "wan_ip_for_icmp_"
    )
    val rowLabels = listOf(
        tr("بستن ورود به پنل از شبکه‌ی خانه (LAN)"),
        tr("بستن پینگ از شبکه‌ی خانه (LAN)"),
        tr("اجازه‌ی ورود به پنل از اینترنت (WAN)"),
        tr("اجازه‌ی پینگ از اینترنت (WAN)")
    )
    var loaded by remember("accessControl") { mutableStateOf(false) }
    val switches = remember("accessControl") { mutableStateListOf(false, false, false, false) }
    val firstIps = remember("accessControl") { mutableStateListOf("", "", "", "") }
    var preserved by remember("accessControl") { mutableStateOf(JSONObject()) }
    var status by remember("accessControl") { mutableStateOf<String?>(null) }
    var statusError by remember("accessControl") { mutableStateOf(false) }
    var busy by remember("accessControl") { mutableStateOf(false) }
    var confirm by remember("accessControl") { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(345, tr("کنترل دسترسی"))
        }
        val json = result.json ?: JSONObject()
        preserved = JSONObject(json.toString())
        switchKeys.forEachIndexed { index, key ->
            switches[index] = json.optString(key) == "1"
        }
        ipPrefixes.forEachIndexed { index, prefix ->
            firstIps[index] = json.optString(prefix + "0")
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect("accessControl") { load() }

    SectionCard(tr("کنترل دسترسی")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Text(
            tr("برای هر ردیف فقط IP اول اینجا ویرایش می‌شود؛ IPهای دیگر همان مقدار فعلی مودم می‌مانند."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        rowLabels.forEachIndexed { index, label ->
            ExtraSwitchRow(label, switches[index]) { switches[index] = it }
            ExtraTextField(tr("IP اول این ردیف (اختیاری)"), firstIps[index]) {
                firstIps[index] = it
            }
        }
        Text(
            tr("هشدار: اگر ردیف اول را بدون IP روشن کنی، ورود همه‌ی دستگاه‌های خانه به پنل بسته می‌شود."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirm = true }, enabled = !busy) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        val forbidAll = switches[0] && firstIps[0].isBlank() &&
            (1..4).all { preserved.optString(ipPrefixes[0] + it).isBlank() }
        ConfirmDialog(
            title = tr("ذخیره‌ی کنترل دسترسی؟"),
            text = if (forbidAll)
                tr("ردیف اول بدون IP روشن است؛ ورود همه‌ی دستگاه‌های خانه به پنل بسته می‌شود. مطمئنی؟")
            else tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val payload = JSONObject()
                    switchKeys.forEachIndexed { index, key ->
                        payload.put(key, if (switches[index]) "1" else "0")
                    }
                    ipPrefixes.forEachIndexed { index, prefix ->
                        payload.put(prefix + "0", firstIps[index].trim())
                        for (i in 1..4) {
                            payload.put(prefix + i, preserved.optString(prefix + i))
                        }
                    }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(345, tr("کنترل دسترسی"), payload)
                    }
                    val applied = if (save.ok) applyFilterExtra(client) else false
                    busy = false
                    val ok = save.ok && applied
                    status = if (ok) tr("ذخیره شد.") else save.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

@Composable
internal fun AclCard(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 31, title = tr("فیلتر ACL"),
        fields = listOf(
            RuleField("protocol", tr("پروتکل: ALL یا TCP یا UDP"), "ALL"),
            RuleField("srcIp", tr("IP مبدأ")),
            RuleField("destIp", tr("IP مقصد")),
            RuleField("remark", tr("توضیح")),
            RuleField("ippro", tr("نوع IP: IPV4 یا IPV6"), "IPV4")
        ),
        summary = { rule ->
            "${rule.optString("protocol")} ${rule.optString("srcIp")} " +
                "→ ${rule.optString("destIp")} ${rule.optString("remark")}"
        },
        note = tr("قانون جدید به‌صورت «قبول» ساخته می‌شود؛ قانون‌های قبلی همان حالت خودشان را حفظ می‌کنند. حداکثر ۳۲ قانون."),
        newRuleExtra = JSONObject().put("enableLink", true)
    )
}

@Composable
internal fun StaticArpCard(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 83, title = tr("اتصال ثابت ARP"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه، مثل 192.168.70.50")),
            RuleField("mac", tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")),
            RuleField("remark", tr("توضیح")),
            RuleField("ippro", tr("نوع IP: IPV4 یا IPV6"), "IPV4")
        ),
        summary = { rule ->
            "${rule.optString("ip")} • ${rule.optString("mac")} ${rule.optString("remark")}"
        },
        note = tr("IP را به‌صورت ثابت به مک‌آدرس گره می‌زند تا دستگاه دیگری آن IP را نگیرد. حداکثر ۳۲ قانون.")
    )
}

@Composable
internal fun DefaultFilterCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember("defaultFilter") { mutableStateOf(false) }
    var acceptAll by remember("defaultFilter") { mutableStateOf(true) }
    var status by remember("defaultFilter") { mutableStateOf<String?>(null) }
    var statusError by remember("defaultFilter") { mutableStateOf(false) }
    var busy by remember("defaultFilter") { mutableStateOf(false) }
    var confirm by remember("defaultFilter") { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(28, tr("رفتار پیش‌فرض فیلترها"))
        }
        val first = result.json?.optJSONArray("datas")?.optJSONObject(0)
        acceptAll = when {
            first == null -> true
            first.has("acceptAll") -> {
                val raw = first.opt("acceptAll")
                raw == true || raw?.toString() == "true" || raw?.toString() == "1"
            }
            else -> true
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect("defaultFilter") { load() }

    SectionCard(tr("رفتار پیش‌فرض فیلترها")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        ExtraChoiceRow(
            tr("ترافیکی که با هیچ قانونی جور نیست"),
            if (acceptAll) "accept" else "reject",
            listOf(
                "accept" to tr("قبول شود"),
                "reject" to tr("رد شود")
            )
        ) { acceptAll = it == "accept" }
        Text(
            tr("این انتخاب برای فیلتر IP/مک، فیلتر سایت و فیلتر مک با هم ذخیره می‌شود. ") +
                tr("در پنل وب برچسب این گزینه برعکس مقدار واقعی است؛ اینجا مقدار واقعی acceptAll فرستاده می‌شود، ") +
                tr("پس بعد از ذخیره حتماً روی مودم بررسی کن. قانون‌های موجود دست نمی‌خورند."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirm = true }, enabled = !busy) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی رفتار پیش‌فرض فیلترها؟"),
            text = if (acceptAll) tr("ترافیک بدون قانون قبول می‌شود.")
            else tr("ترافیک بدون قانون رد می‌شود؛ ممکن است اینترنت دستگاه‌ها قطع شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    fun datas(): JSONArray = JSONArray()
                        .put(
                            JSONObject().put("enableRule", true)
                                .put("acceptAll", acceptAll).put("ippro", "IPV4")
                        )
                        .put(
                            JSONObject().put("enableRule", true)
                                .put("acceptAll", acceptAll).put("ippro", "IPV6")
                        )
                    var ok = true
                    var error: String? = null
                    for (cmd in listOf(28, 29, 30)) {
                        val save = withContext(Dispatchers.IO) {
                            client.postCmd(
                                cmd, tr("رفتار پیش‌فرض فیلترها"),
                                JSONObject().put("success", true).put("datas", datas())
                            )
                        }
                        if (!save.ok) {
                            ok = false
                            error = save.error
                            break
                        }
                    }
                    if (ok) ok = applyFilterExtra(client)
                    busy = false
                    status = if (ok) tr("ذخیره شد.") else error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load()
                }
            }
        )
    }
}

// ------------------------------------------------------------ Management

@Composable
internal fun UsernameCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var oldUsername by remember("username") { mutableStateOf("") }
    var newUsername by remember("username") { mutableStateOf("") }
    var confirmName by remember("username") { mutableStateOf("") }
    var targetAccount by remember("username") { mutableStateOf("3") }
    var status by remember("username") { mutableStateOf<String?>(null) }
    var statusError by remember("username") { mutableStateOf(false) }
    var busy by remember("username") { mutableStateOf(false) }
    var confirm by remember("username") { mutableStateOf(false) }

    SectionCard(tr("تغییر نام کاربری پنل")) {
        StatusLine(status, statusError)
        KeyValueRow(tr("سطح دسترسی فعلی"), client.level.ifEmpty { "-" })
        if (client.level == "3") {
            ExtraTextField(tr("نام کاربری فعلی"), oldUsername) { oldUsername = it }
        }
        ExtraTextField(
            if (client.level == "3") tr("نام کاربری جدید (۲ تا ۲۰ حرف)")
            else tr("نام کاربری جدید برای حساب انتخاب‌شده (۲ تا ۲۰ حرف)"),
            newUsername
        ) { newUsername = it }
        ExtraTextField(tr("تکرار نام کاربری جدید"), confirmName) { confirmName = it }
        if (client.level == "1") {
            ExtraChoiceRow(
                tr("کدام حساب عوض شود؟"),
                targetAccount,
                listOf(
                    "3" to tr("کاربر عادی"),
                    "2" to tr("مدیر (admin)")
                )
            ) { targetAccount = it }
        }
        Text(
            tr("بعد از تغییر، برای ورود بعدی باید با نام کاربری جدید وارد شوی؛ آن را یادداشت کن."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Button(onClick = { confirm = true }, enabled = !busy) {
            Text(tr("تغییر نام کاربری"))
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("تغییر نام کاربری پنل؟"),
            text = tr("نام کاربری ورود به پنل عوض می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val name = newUsername.trim()
                when {
                    name.length !in 2..20 -> {
                        status = tr("نام کاربری باید ۲ تا ۲۰ حرف باشد.")
                        statusError = true
                    }
                    name != confirmName.trim() -> {
                        status = tr("تکرار نام کاربری با نام جدید یکی نیست.")
                        statusError = true
                    }
                    client.level == "3" && oldUsername.isBlank() -> {
                        status = tr("نام کاربری فعلی را وارد کن.")
                        statusError = true
                    }
                    else -> {
                        busy = true
                        scope.launch {
                            val payload = when (client.level) {
                                "3" -> JSONObject().put("subcmd", 0)
                                    .put("oldUsername", oldUsername.trim())
                                    .put("newUsername", name)
                                "1" -> JSONObject().put("subcmd", 2)
                                    .put("setUsername", name)
                                    .put("tz_account", targetAccount)
                                else -> JSONObject().put("subcmd", 1)
                                    .put("setUsername", name)
                            }
                            val result = withContext(Dispatchers.IO) {
                                client.postCmd(98, tr("تغییر نام کاربری پنل"), payload)
                            }
                            busy = false
                            val message = result.json?.optString("message").orEmpty()
                            val ok = message == "success"
                            status = when {
                                ok -> tr("نام کاربری عوض شد؛ دفعه‌ی بعد با نام جدید وارد شو.")
                                message == "-1" -> tr("این نام کاربری قبلاً استفاده شده است.")
                                message == "passwd username" ->
                                    tr("نام کاربری فعلی درست نیست.")
                                else -> result.error ?: tr("تغییر نام کاربری ناموفق بود")
                            }
                            statusError = !ok
                        }
                    }
                }
            }
        )
    }
}

@Composable
internal fun SystemSwitchesCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("لاگ مودم"),
            cmd = 236,
            fields = listOf(
                FField("modemLogSwitch", tr("لاگ مودم روشن باشد"), FType.SWITCH),
                FField(
                    "outputMode", tr("خروجی لاگ"), FType.CHOICE,
                    options = listOf("0" to "USB", "1" to tr("شبکه (اترنت)")),
                    defaultValue = "0"
                )
            )
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("دسترسی ADB"),
            cmd = 237,
            fields = listOf(FField("adbSwitch", tr("ADB روشن باشد"), FType.SWITCH)),
            note = tr("خطرناک: ADB دسترسی عمیق به سیستم مودم می‌دهد؛ فقط برای عیب‌یابی روشنش کن و بعد خاموشش کن.")
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("ری‌استارت خودکار هنگام خطا"),
            cmd = 328,
            fields = listOf(
                FField(
                    "sysUnormalRebootSwitch",
                    tr("اگر مودم دچار خطای غیرعادی شد خودش ری‌استارت شود"),
                    FType.SWITCH
                )
            )
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("خاموشی چراغ‌ها در شب"),
            cmd = 378,
            fields = listOf(
                FField("lights_out_sw", tr("خاموشی زمان‌دار چراغ‌ها"), FType.SWITCH),
                FField("lights_out_start_hour", tr("ساعت شروع (۰ تا ۲۳)"), FType.NUMBER, defaultValue = "23"),
                FField("lights_out_start_min", tr("دقیقه‌ی شروع (۰ تا ۵۹)"), FType.NUMBER, defaultValue = "0"),
                FField("lights_out_end_hour", tr("ساعت پایان (۰ تا ۲۳)"), FType.NUMBER, defaultValue = "7"),
                FField("lights_out_end_min", tr("دقیقه‌ی پایان (۰ تا ۵۹)"), FType.NUMBER, defaultValue = "0")
            ),
            note = tr("چراغ‌های مودم در این بازه خاموش می‌مانند؛ خود مودم و اینترنت کار می‌کنند.")
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("دسترسی SSH"),
            cmd = 409,
            fields = listOf(FField("ssh", tr("SSH روشن باشد"), FType.SWITCH)),
            note = tr("خطرناک: SSH درِ ورود به خط فرمان مودم است؛ روشن ماندنش خطر امنیتی دارد.")
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("دسترسی Telnet"),
            cmd = 234,
            fields = listOf(FField("telnet_orca", tr("Telnet روشن باشد"), FType.SWITCH)),
            note = tr("خطرناک و ناامن: Telnet رمز را بدون رمزنگاری می‌فرستد؛ خاموش بماند بهتر است.")
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("پشتیبان لاگ ارتباطی"),
            cmd = 262,
            fields = listOf(
                FField("backup_time", tr("فاصله‌ی پشتیبان‌گیری (دقیقه، ۱ تا ۱۰۰۸۰)"), FType.NUMBER),
                FField(
                    "comm_level", tr("سطح لاگ"), FType.CHOICE,
                    options = listOf("0" to "0", "1" to "1", "2" to "2", "3" to "3", "4" to "4"),
                    defaultValue = "0"
                )
            )
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = tr("لاگ TR-069"),
            cmd = 268,
            fields = listOf(FField("switch", tr("لاگ TR-069 روشن باشد"), FType.SWITCH))
        )
    )
}

@Composable
internal fun DstCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("ساعت تابستانی (DST)"),
            cmd = 351,
            fields = listOf(
                FField("dst_switch", tr("ساعت تابستانی فعال باشد"), FType.SWITCH),
                FField("dst_start_mon", tr("ماه شروع (۱ تا ۱۲)"), FType.NUMBER, defaultValue = "3"),
                FField("dst_start_day", tr("روز شروع"), FType.NUMBER, defaultValue = "21"),
                FField("dst_start_hour", tr("ساعت شروع (۱ تا ۲۴)"), FType.NUMBER, defaultValue = "24"),
                FField("dst_end_mon", tr("ماه پایان (۱ تا ۱۲)"), FType.NUMBER, defaultValue = "9"),
                FField("dst_end_day", tr("روز پایان"), FType.NUMBER, defaultValue = "21"),
                FField("dst_end_hour", tr("ساعت پایان (۱ تا ۲۴)"), FType.NUMBER, defaultValue = "24"),
                FField("daylight_saving_time", tr("وضعیت فعلی در مودم"), FType.READONLY)
            ),
            note = tr("ایران ساعت تابستانی ندارد؛ معمولاً باید خاموش باشد.")
        )
    )
}

@Composable
internal fun TimeCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember("timeSetting") { mutableStateOf(false) }
    var sysTime by remember("timeSetting") { mutableStateOf("") }
    var ntpOn by remember("timeSetting") { mutableStateOf(true) }
    val servers = remember("timeSetting") { mutableStateListOf("", "", "", "") }
    var timezone by remember("timeSetting") { mutableStateOf("UTC-3:30") }
    var manualDateTime by remember("timeSetting") { mutableStateOf("") }
    var status by remember("timeSetting") { mutableStateOf<String?>(null) }
    var statusError by remember("timeSetting") { mutableStateOf(false) }
    var busy by remember("timeSetting") { mutableStateOf(false) }
    var confirmSave by remember("timeSetting") { mutableStateOf(false) }
    var confirmSync by remember("timeSetting") { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(11, tr("تنظیم ساعت مودم"))
        }
        val json = result.json
        sysTime = json?.optString("systime").orEmpty()
        ntpOn = json?.optString("ntpSwitch") == "1"
        servers[0] = json?.optString("timeServer").orEmpty()
        servers[1] = json?.optString("timeServer2").orEmpty()
        servers[2] = json?.optString("timeServer3").orEmpty()
        servers[3] = json?.optString("timeServer4").orEmpty()
        val tz = json?.optString("timezone").orEmpty()
        if (tz.isNotEmpty()) timezone = tz
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect("timeSetting") { load() }

    SectionCard(tr("تنظیم ساعت مودم")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(tr("ساعت فعلی مودم"), sysTime.ifEmpty { "-" })
        ExtraSwitchRow(tr("تنظیم خودکار ساعت با NTP"), ntpOn) { ntpOn = it }
        if (ntpOn) {
            for (i in 0..3) {
                ExtraTextField(
                    tr("سرور زمان %s").format((i + 1).toString()),
                    servers[i]
                ) { servers[i] = it }
            }
        }
        ExtraTextField(tr("منطقه‌ی زمانی (برای تهران UTC-3:30)"), timezone) { timezone = it }
        ExtraTextField(
            tr("ساعت دستی، مثل 2026-12-20 01:30:00 (اختیاری)"),
            manualDateTime
        ) { manualDateTime = it }
        Text(
            tr("اگر ساعت دستی خالی باشد، فقط سرورهای زمان و منطقه‌ی زمانی ذخیره می‌شوند."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirmSave = true }, enabled = !busy) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { confirmSync = true }, enabled = !busy) {
                Text(tr("همگام با ساعت گوشی"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("ذخیره‌ی تنظیم ساعت؟"),
            text = tr("تنظیم ساعت مودم عوض می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                val manual = manualDateTime.trim()
                val transformed = if (manual.isEmpty()) null else {
                    val digits = manual.replace("-", "").replace(":", "").replace(" ", "")
                    if (digits.length == 14 && digits.all { it.isDigit() }) {
                        digits.substring(4) + digits.substring(0, 4)
                    } else {
                        status = tr("قالب ساعت دستی درست نیست؛ مثل 2026-12-20 01:30:00 وارد کن.")
                        statusError = true
                        return@ConfirmDialog
                    }
                }
                busy = true
                scope.launch {
                    val payload = JSONObject()
                        .put("timezone", timezone.trim())
                        .put("ntpSwitch", if (ntpOn) "1" else "0")
                        .put("timeServer", servers[0].trim())
                        .put("timeServer2", servers[1].trim())
                        .put("timeServer3", servers[2].trim())
                        .put("timeServer4", servers[3].trim())
                    if (transformed != null) payload.put("datetime", transformed)
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(11, tr("تنظیم ساعت مودم"), payload)
                    }
                    busy = false
                    status = if (result.ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }

    if (confirmSync) {
        ConfirmDialog(
            title = tr("همگام‌سازی ساعت مودم با گوشی؟"),
            text = tr("ساعت مودم برابر ساعت فعلی گوشی می‌شود."),
            onDismiss = { confirmSync = false },
            onConfirm = {
                confirmSync = false
                busy = true
                scope.launch {
                    val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            321, tr("همگام‌سازی ساعت"),
                            JSONObject().put("clientTime", now)
                        )
                    }
                    busy = false
                    status = if (result.ok) tr("ساعت مودم با گوشی همگام شد.")
                    else result.error ?: tr("همگام‌سازی ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}

@Composable
internal fun SfpCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("حالت SFP / IPA"),
            cmd = 255,
            fields = listOf(
                FField(
                    "sfpIpaSwitch", tr("حالت"), FType.CHOICE,
                    options = listOf(
                        "0" to tr("خاموش"),
                        "1" to "SFP",
                        "2" to "IPA"
                    ),
                    defaultValue = "0"
                )
            ),
            note = tr("فقط برای اتصال‌های خاص فیبر/شبکه است؛ اگر نمی‌دانی چیست، خاموش بماند.")
        )
    )
}

@Composable
internal fun ScheduleRebootCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("ری‌استارت زمان‌دار"),
            cmd = 263,
            fields = listOf(
                FField("timrRestartSwitch", tr("ری‌استارت خودکار زمان‌دار"), FType.SWITCH),
                FField("restartHour", tr("ساعت (۰ تا ۲۳)"), FType.NUMBER, defaultValue = "4"),
                FField("restartMinute", tr("دقیقه (۰ تا ۵۹)"), FType.NUMBER, defaultValue = "0"),
                FField("restartSecond", tr("ثانیه (۰ تا ۵۹)"), FType.NUMBER, defaultValue = "0"),
                FField(
                    "restartWeek",
                    tr("روزهای هفته با کاما، مثل 0,1,2,3,4,5,6"),
                    FType.TEXT,
                    defaultValue = "0,1,2,3,4,5,6"
                )
            ),
            note = tr("مودم در ساعت انتخاب‌شده در آن روزها خودش ری‌استارت می‌شود و چند دقیقه اینترنت قطع است. ") +
                tr("نگاشت دقیق عدد روزها در پنل مشخص نیست؛ برای هر روز هفته همه‌ی عددها را بگذار.")
        )
    )
}

@Composable
internal fun LogsCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var logText by remember("logs") { mutableStateOf<String?>(null) }
    var status by remember("logs") { mutableStateOf<String?>(null) }
    var statusError by remember("logs") { mutableStateOf(false) }
    var busy by remember("logs") { mutableStateOf(false) }
    var confirmClear by remember("logs") { mutableStateOf(false) }
    var grade by remember("logs") { mutableStateOf("0") }
    var sizeKb by remember("logs") { mutableStateOf("") }
    var gradeLoaded by remember("logs") { mutableStateOf(false) }

    suspend fun loadGrade() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(322, tr("تنظیمات لاگ"))
        }
        val json = result.json
        if (json != null) {
            grade = json.optString("logGrade").ifEmpty { "0" }
            val size = json.optString("logSize").toLongOrNull()
            if (size != null) sizeKb = (size / 1000).toString()
        }
        gradeLoaded = true
    }

    LaunchedEffect("logs") { loadGrade() }

    SectionCard(tr("لاگ سیستم")) {
        StatusLine(status, statusError)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            client.getCmd(17, tr("لاگ سیستم"))
                        }
                        busy = false
                        logText = when {
                            result.json != null && result.ok ->
                                result.json.toString(2)
                            result.json != null ->
                                result.json.toString(2)
                            else -> result.error ?: tr("لاگ خوانده نشد.")
                        }
                        status = if (result.ok) tr("لاگ خوانده شد.")
                        else tr("پاسخ لاگ متن خام است و در اپ کامل نمایش داده نمی‌شود؛ برای دیدن کامل از پنل وب استفاده کن.")
                        statusError = !result.ok
                    }
                },
                enabled = !busy
            ) { Text(tr("مشاهده‌ی لاگ")) }
            OutlinedButton(onClick = { confirmClear = true }, enabled = !busy) {
                Text(tr("پاک کردن لاگ"))
            }
        }
        if (logText != null) {
            Spacer(Modifier.height(8.dp))
            Text(logText.orEmpty().take(4000), fontSize = 12.sp, color = Muted)
        }
        Spacer(Modifier.height(10.dp))
        if (!gradeLoaded) {
            Text(tr("در حال خواندن تنظیمات لاگ…"), color = Muted)
        } else {
            ExtraChoiceRow(
                tr("سطح لاگ"),
                grade,
                listOf(
                    "0" to tr("پیش‌فرض"),
                    "1" to tr("خطا"),
                    "2" to tr("هشدار"),
                    "3" to tr("اشکال‌زدایی"),
                    "4" to tr("اطلاعات")
                )
            ) { grade = it }
            ExtraTextField(tr("حجم لاگ (کیلوبایت، ۱ تا ۲۰۰۰)"), sizeKb) { sizeKb = it }
            Button(
                onClick = {
                    val size = sizeKb.trim().toIntOrNull()
                    if (size == null || size !in 1..2000) {
                        status = tr("حجم لاگ باید عددی بین ۱ تا ۲۰۰۰ کیلوبایت باشد.")
                        statusError = true
                        return@Button
                    }
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(
                                322, tr("تنظیمات لاگ"),
                                JSONObject().put("logGrade", grade)
                                    .put("logSize", size * 1000)
                            )
                        }
                        busy = false
                        status = if (result.ok) tr("تنظیمات لاگ ذخیره شد.")
                        else result.error ?: tr("ذخیره ناموفق بود")
                        statusError = !result.ok
                        if (result.ok) loadGrade()
                    }
                },
                enabled = !busy
            ) { Text(tr("ذخیره‌ی تنظیمات لاگ")) }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            tr("خروجی گرفتن از فایل لاگ (Export Log) از پنل وب انجام می‌شود؛ فایل آنجا دانلود می‌شود."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = tr("پاک کردن لاگ سیستم؟"),
            text = tr("همه‌ی لاگ‌های ثبت‌شده‌ی مودم پاک می‌شوند."),
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(17, tr("پاک کردن لاگ"), JSONObject())
                    }
                    busy = false
                    logText = null
                    status = if (result.ok) tr("لاگ پاک شد.")
                    else result.error ?: tr("پاک کردن لاگ ناموفق بود")
                    statusError = !result.ok
                }
            }
        )
    }
}

@Composable
internal fun FotaCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("به‌روزرسانی از راه دور (FOTA)"),
            cmd = 480,
            fields = listOf(
                FField("fotaSwitch", tr("FOTA روشن باشد"), FType.SWITCH),
                FField("serverRule", tr("قانون سرور (عدد)"), FType.NUMBER, defaultValue = "0"),
                FField("url", tr("نشانی سرور به‌روزرسانی")),
                FField("backupUrl", tr("نشانی پشتیبان")),
                FField("username", tr("نام کاربری سرور")),
                FField("password", tr("رمز سرور"), FType.PASSWORD),
                FField("checkTime", tr("فاصله‌ی بررسی (عدد)"), FType.NUMBER, defaultValue = "0"),
                FField("idleTime", tr("زمان بیکاری (عدد)"), FType.NUMBER, defaultValue = "0")
            ),
            note = tr("این تنظیمات را اپراتور تعیین می‌کند؛ بدون دانستن نشانی درست سرور، روشنش نکن.")
        )
    )
}

@Composable
internal fun AutoUpgradeCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = tr("به‌روزرسانی خودکار سیستم"),
            cmd = 240,
            fields = listOf(
                FField("autoValue", tr("به‌روزرسانی خودکار روشن باشد"), FType.SWITCH),
                FField("tr069Enabld", tr("وضعیت TR-069"), FType.READONLY)
            )
        )
    )
    InfoCard(
        client = client,
        cmd = 238,
        title = tr("بررسی نسخه‌ی جدید"),
        note = tr("اگر نسخه‌ی جدیدی باشد، شماره‌اش در پاسخ بالا دیده می‌شود.")
    )
    ActionCard(
        title = tr("به‌روزرسانی آنلاین همین حالا"),
        note = tr("مودم نسخه‌ی جدید را دانلود و نصب می‌کند و ری‌استارت می‌شود؛ وسط کار برق مودم را قطع نکن."),
        buttonLabel = tr("شروع به‌روزرسانی"),
        danger = true
    ) {
        val start = withContext(Dispatchers.IO) {
            client.getCmd(
                239, tr("به‌روزرسانی آنلاین"),
                JSONObject().put("subcmd", 1)
            )
        }
        val statusResult = withContext(Dispatchers.IO) {
            client.getCmd(239, tr("وضعیت به‌روزرسانی"))
        }
        val state = statusResult.json?.optString("upgrade_from_web").orEmpty()
        val stateText = when (state) {
            "2" -> tr("در حال دانلود نسخه‌ی جدید است.")
            "3" -> tr("در حال نصب نسخه‌ی جدید است.")
            "4" -> tr("دانلود نسخه‌ی جدید ناموفق بود.")
            "5" -> tr("مودم در حال ری‌استارت است.")
            "7" -> tr("در حال بارگذاری خودکار است.")
            else -> tr("درخواست فرستاده شد؛ وضعیت را از پنل وب دنبال کن.")
        }
        (start.ok || statusResult.ok) to stateText
    }
}

@Composable
internal fun AtCommandCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var command by remember("atCommand") { mutableStateOf("") }
    var resultText by remember("atCommand") { mutableStateOf<String?>(null) }
    var status by remember("atCommand") { mutableStateOf<String?>(null) }
    var statusError by remember("atCommand") { mutableStateOf(false) }
    var busy by remember("atCommand") { mutableStateOf(false) }
    var confirm by remember("atCommand") { mutableStateOf(false) }

    SectionCard(tr("دستور AT")) {
        StatusLine(status, statusError)
        ExtraTextField(tr("دستور AT، مثل AT+CSQ"), command) { command = it }
        Text(
            tr("خطرناک: دستور اشتباه می‌تواند اتصال یا تنظیمات مودم را به‌هم بزند. ") +
                tr("فقط دستوری را بفرست که دقیقاً می‌دانی چه می‌کند."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Spacer(Modifier.height(6.dp))
        Button(onClick = { confirm = true }, enabled = !busy) {
            Text(tr("فرستادن دستور"))
        }
        if (resultText != null) {
            Spacer(Modifier.height(8.dp))
            Text(tr("پاسخ مودم:"), color = Muted, fontSize = 13.sp)
            Text(resultText.orEmpty(), fontSize = 13.sp)
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("فرستادن دستور AT؟"),
            text = command.trim(),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val cmdText = command.trim()
                val forbidden = listOf('`', '$', '&', '(', ')', '|', '{', '}', ';')
                when {
                    cmdText.isEmpty() -> {
                        status = tr("دستور را وارد کن.")
                        statusError = true
                    }
                    forbidden.any { cmdText.contains(it) } -> {
                        status = tr("دستور نباید شامل این نویسه‌ها باشد: ` $ & ( ) | { } ;")
                        statusError = true
                    }
                    else -> {
                        busy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                client.postCmd(
                                    270, tr("دستور AT"),
                                    JSONObject().put("atInfo", b64Encode(cmdText))
                                )
                            }
                            busy = false
                            val flag = result.json?.optString("flag").orEmpty()
                            resultText = flag.ifEmpty {
                                result.json?.optString("message").orEmpty()
                            }
                            val ok = flag.isNotEmpty() || result.ok
                            status = if (ok) tr("دستور فرستاده شد.")
                            else result.error ?: tr("فرستادن دستور ناموفق بود")
                            statusError = !ok
                        }
                    }
                }
            }
        )
    }
}

@Composable
internal fun DiagnosisCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var pingUrl by remember("diagnosis") { mutableStateOf("8.8.8.8") }
    var pingTimes by remember("diagnosis") { mutableStateOf("20") }
    var traceUrl by remember("diagnosis") { mutableStateOf("") }
    var tracePort by remember("diagnosis") { mutableStateOf("") }
    var tcpInterface by remember("diagnosis") { mutableStateOf("") }
    var captureOn by remember("diagnosis") { mutableStateOf(false) }
    var capturePort by remember("diagnosis") { mutableStateOf("") }
    var captureLoaded by remember("diagnosis") { mutableStateOf(false) }
    var status by remember("diagnosis") { mutableStateOf<String?>(null) }
    var statusError by remember("diagnosis") { mutableStateOf(false) }
    var busy by remember("diagnosis") { mutableStateOf(false) }
    var pendingAction by remember("diagnosis") { mutableStateOf<String?>(null) }

    LaunchedEffect("diagnosis") {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(245, tr("ضبط بسته از راه دور"))
        }
        captureOn = result.json?.optString("rpcapd_enable") == "1"
        capturePort = result.json?.optString("rpcapd_port").orEmpty()
        captureLoaded = true
    }

    suspend fun runAction(action: String): Pair<Boolean, String> {
        return when (action) {
            "pingStart" -> {
                val times = pingTimes.trim().toIntOrNull()
                if (pingUrl.isBlank() || times == null || times < 1) {
                    false to tr("نشانی و تعداد پینگ (حداقل ۱) را درست وارد کن.")
                } else {
                    val r = withContext(Dispatchers.IO) {
                        client.postCmd(
                            168, tr("پینگ"),
                            JSONObject().put("subcmd", 0)
                                .put("pingTimes", times)
                                .put("url", pingUrl.trim())
                        )
                    }
                    r.ok to if (r.ok) tr("پینگ شروع شد؛ نتیجه در پنل وب دیده می‌شود.")
                    else r.error ?: tr("شروع پینگ ناموفق بود")
                }
            }
            "pingStop" -> {
                val r = withContext(Dispatchers.IO) {
                    client.postCmd(
                        168, tr("توقف پینگ"),
                        JSONObject().put("subcmd", 0).put("pingTimes", 0).put("url", "")
                    )
                }
                r.ok to if (r.ok) tr("پینگ متوقف شد.") else r.error ?: tr("توقف ناموفق بود")
            }
            "traceStart" -> {
                val port = tracePort.trim().toIntOrNull() ?: -1
                if (traceUrl.isBlank() || (tracePort.isNotBlank() && port !in 1..65535)) {
                    false to tr("نشانی مقصد و پورت درست (۱ تا ۶۵۵۳۵ یا خالی) وارد کن.")
                } else {
                    val r = withContext(Dispatchers.IO) {
                        client.postCmd(
                            168, tr("ردیابی مسیر"),
                            JSONObject().put("subcmd", 2).put("stopped", "0")
                                .put("port", port).put("url", traceUrl.trim())
                        )
                    }
                    r.ok to if (r.ok) tr("ردیابی مسیر شروع شد؛ نتیجه در پنل وب دیده می‌شود.")
                    else r.error ?: tr("شروع ردیابی ناموفق بود")
                }
            }
            "traceStop" -> {
                val r = withContext(Dispatchers.IO) {
                    client.postCmd(
                        168, tr("توقف ردیابی مسیر"),
                        JSONObject().put("subcmd", 2).put("stopped", "1")
                            .put("port", -1).put("url", "")
                    )
                }
                r.ok to if (r.ok) tr("ردیابی مسیر متوقف شد.")
                else r.error ?: tr("توقف ناموفق بود")
            }
            "tcpStart" -> {
                val r = withContext(Dispatchers.IO) {
                    client.postCmd(
                        168, tr("ضبط ترافیک (tcpdump)"),
                        JSONObject().put("subcmd", 1).put("stopped", "0")
                            .put("need_verify", "1").put("if", tcpInterface.trim())
                    )
                }
                val message = r.json?.optString("message").orEmpty()
                if (message == "not_verified") {
                    false to tr("مودم ضبط ترافیک را تأیید نکرد؛ شروع نشد.")
                } else {
                    r.ok to if (r.ok) tr("ضبط ترافیک شروع شد؛ فایلش بعد از توقف از پنل وب دانلود می‌شود.")
                    else r.error ?: tr("شروع ضبط ناموفق بود")
                }
            }
            "tcpStop" -> {
                val r = withContext(Dispatchers.IO) {
                    client.postCmd(
                        168, tr("توقف ضبط ترافیک"),
                        JSONObject().put("subcmd", 1).put("stopped", "1")
                            .put("need_verify", "0").put("if", tcpInterface.trim())
                    )
                }
                r.ok to if (r.ok) tr("ضبط ترافیک متوقف شد؛ فایل از پنل وب دانلود می‌شود.")
                else r.error ?: tr("توقف ناموفق بود")
            }
            "captureSave" -> {
                val port = capturePort.trim().toIntOrNull()
                if (captureOn && (port == null || port !in 1..65535)) {
                    false to tr("پورت ضبط از راه دور باید بین ۱ تا ۶۵۵۳۵ باشد.")
                } else {
                    val r = withContext(Dispatchers.IO) {
                        client.postCmd(
                            245, tr("ضبط بسته از راه دور"),
                            JSONObject()
                                .put("rpcapd_enable", if (captureOn) "1" else "0")
                                .put("rpcapd_port", capturePort.trim())
                        )
                    }
                    val saveFail = r.json?.optBoolean("saveFail", false) == true ||
                        r.json?.optString("saveFail") == "1" ||
                        r.json?.optString("saveFail") == "true"
                    val ok = !saveFail && (r.ok || r.json != null)
                    ok to if (ok) tr("تنظیم ضبط از راه دور ذخیره شد.")
                    else r.error ?: tr("ذخیره ناموفق بود")
                }
            }
            else -> false to tr("عملیات نامشخص است.")
        }
    }

    SectionCard(tr("ابزار تشخیص شبکه")) {
        StatusLine(status, statusError)
        Text(tr("پینگ"), fontSize = 15.sp)
        ExtraTextField(tr("نشانی مقصد پینگ"), pingUrl) { pingUrl = it }
        ExtraTextField(tr("تعداد پینگ"), pingTimes) { pingTimes = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pendingAction = "pingStart" }, enabled = !busy) {
                Text(tr("شروع پینگ"))
            }
            OutlinedButton(onClick = { pendingAction = "pingStop" }, enabled = !busy) {
                Text(tr("توقف پینگ"))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("ردیابی مسیر (Tracepath)"), fontSize = 15.sp)
        ExtraTextField(tr("نشانی مقصد ردیابی"), traceUrl) { traceUrl = it }
        ExtraTextField(tr("پورت (اختیاری)"), tracePort) { tracePort = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pendingAction = "traceStart" }, enabled = !busy) {
                Text(tr("شروع ردیابی"))
            }
            OutlinedButton(onClick = { pendingAction = "traceStop" }, enabled = !busy) {
                Text(tr("توقف ردیابی"))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("ضبط ترافیک (tcpdump)"), fontSize = 15.sp)
        ExtraTextField(tr("نام رابط شبکه (اختیاری)"), tcpInterface) { tcpInterface = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pendingAction = "tcpStart" }, enabled = !busy) {
                Text(tr("شروع ضبط"))
            }
            OutlinedButton(onClick = { pendingAction = "tcpStop" }, enabled = !busy) {
                Text(tr("توقف ضبط"))
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("ضبط بسته از راه دور"), fontSize = 15.sp)
        if (!captureLoaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else {
            ExtraSwitchRow(tr("ضبط از راه دور روشن باشد"), captureOn) { captureOn = it }
            ExtraTextField(tr("پورت ضبط از راه دور"), capturePort) { capturePort = it }
            Button(onClick = { pendingAction = "captureSave" }, enabled = !busy) {
                Text(tr("ذخیره‌ی ضبط از راه دور"))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            tr("نتیجه‌ی پینگ، ردیابی و فایل ضبط در پنل وب مودم دیده و دانلود می‌شود؛ اینجا فقط شروع و توقف انجام می‌شود."),
            color = Muted, fontSize = 13.sp
        )
    }

    pendingAction?.let { action ->
        ConfirmDialog(
            title = tr("انجام این عملیات؟"),
            text = tr("این ابزار روی خود مودم اجرا می‌شود."),
            onDismiss = { pendingAction = null },
            onConfirm = {
                pendingAction = null
                busy = true
                scope.launch {
                    val (ok, message) = runAction(action)
                    busy = false
                    status = message
                    statusError = !ok
                }
            }
        )
    }
}

@Composable
internal fun SelfCheckCard(client: ModemClient) {
    InfoCard(
        client = client,
        cmd = 484,
        title = tr("خودآزمایی دستگاه"),
        note = tr("وضعیت سیم‌کارت، آنتن، دما، حافظه، باندها و اتصال‌های وای‌فای در پاسخ بالا آمده است.")
    )
}

@Composable
internal fun FirmwareNoteCard() {
    SectionCard(tr("آپلود فریمور و برگرداندن تنظیمات")) {
        Text(
            tr("آپلود فایل فریمور و برگرداندن فایل تنظیمات عمداً در اپ نیست و فقط از پنل وب مودم انجام می‌شود؛ ") +
                tr("چون قطع شدن این کار وسط راه می‌تواند مودم را از کار بیندازد. ") +
                tr("برای این دو کار با مرورگر وارد پنل مودم شو و از بخش Management استفاده کن."),
            color = Muted, fontSize = 13.sp
        )
    }
}
