package com.abadanvpn.x28manager

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ------------------------------------------------------------ generic rules

internal data class RuleField(
    val key: String,
    val label: String,
    val defaultValue: String = ""
)

@Composable
internal fun GenericRulesCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    fields: List<RuleField>,
    summary: (JSONObject) -> String,
    note: String? = null,
    newRuleExtra: JSONObject = JSONObject()
) {
    val scope = rememberCoroutineScope()
    val rules = remember(cmd) { mutableStateListOf<JSONObject>() }
    var loaded by remember(cmd) { mutableStateOf(false) }
    var status by remember(cmd) { mutableStateOf<String?>(null) }
    var statusError by remember(cmd) { mutableStateOf(false) }
    var busy by remember(cmd) { mutableStateOf(false) }
    var confirmSave by remember(cmd) { mutableStateOf(false) }
    var editingIndex by remember(cmd) { mutableStateOf<Int?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("getfun", true))
        }
        rules.clear()
        val datas = result.json?.optJSONArray("datas")
        if (datas != null) {
            for (i in 0 until datas.length()) {
                datas.optJSONObject(i)?.let { rules.add(it) }
            }
        }
        loaded = true
        if (!result.ok) {
            status = result.error ?: tr("خواندن %s ناموفق بود").format(title)
            statusError = true
        }
    }

    LaunchedEffect(cmd) { load() }

    SectionCard(title) {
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
                    checked = rule.optBoolean("enableRule", true),
                    onCheckedChange = { checked ->
                        rules[index] = JSONObject(rule.toString())
                            .put("enableRule", checked)
                    }
                )
                Text(
                    summary(rule),
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp
                )
                TextButton(onClick = { editingIndex = index }) { Text(tr("ویرایش")) }
                TextButton(onClick = { rules.removeAt(index) }) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val obj = JSONObject(newRuleExtra.toString())
                fields.forEach { obj.put(it.key, it.defaultValue) }
                obj.put("enableRule", true)
                rules.add(obj)
                editingIndex = rules.lastIndex
            }) { Text(tr("افزودن قانون")) }
            Button(
                onClick = { confirmSave = true },
                enabled = !busy
            ) { Text(tr("اعمال قانون‌ها")) }
        }
        if (note != null) {
            Text(note, color = Muted, fontSize = 13.sp)
        }
    }

    editingIndex?.let { index ->
        if (index in rules.indices) {
            GenericRuleEditDialog(
                title = title,
                fields = fields,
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
            title = tr("اعمال قانون‌های %s؟").format(title),
            text = tr("قانون‌ها روی مودم ذخیره و فیلتر دوباره اعمال می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val datas = JSONArray()
                    rules.forEach { datas.put(it) }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            cmd, title,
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
private fun GenericRuleEditDialog(
    title: String,
    fields: List<RuleField>,
    rule: JSONObject,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit
) {
    val values = remember {
        mutableStateListOf<String>().apply {
            fields.forEach { add(rule.optString(it.key, it.defaultValue)) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = {
            Column {
                fields.forEachIndexed { index, field ->
                    OutlinedTextField(
                        value = values[index],
                        onValueChange = { values[index] = it },
                        label = { Text(tr(field.label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val edited = JSONObject(rule.toString())
                fields.forEachIndexed { index, field ->
                    edited.put(field.key, values[index].trim())
                }
                onSave(edited)
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف")) }
        }
    )
}

@Composable
internal fun FiltersTab(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 32, title = tr("فیلتر IP و پورت"),
        fields = listOf(
            RuleField("ip", tr("IP مبدأ یا بازه، مثل 192.168.70.50-192.168.70.60")),
            RuleField("destIp", tr("IP مقصد (اختیاری)")),
            RuleField("srcPort", tr("پورت مبدأ (اختیاری)")),
            RuleField("destPort", tr("پورت مقصد (اختیاری)")),
            RuleField("protocol", tr("پروتکل: TCP یا UDP یا All"), "TCP"),
            RuleField("remark", tr("توضیح"))
        ),
        summary = { rule ->
            "${rule.optString("protocol")} ${rule.optString("ip")} " +
                "→ ${rule.optString("destIp")} ${rule.optString("remark")}"
        },
        note = tr("قانون فعال یعنی ترافیک منطبق مسدود می‌شود؛ مراقب باش IP خودت را نبندی."),
        newRuleExtra = JSONObject()
            .put("enableLink", true).put("ippro", "IPV4")
    )
    GenericRulesCard(
        client = client, cmd = 26, title = tr("فیلتر سایت (URL)"),
        fields = listOf(
            RuleField("url", tr("دامنه، مثل example.com")),
            RuleField("remark", tr("توضیح"))
        ),
        summary = { rule ->
            "${rule.optString("url")} ${rule.optString("remark")}"
        },
        note = tr("دامنه‌های این لیست برای دستگاه‌های خانه مسدود می‌شوند."),
        newRuleExtra = JSONObject()
            .put("enableLink", true).put("ippro", "IPV4")
    )
    GenericRulesCard(
        client = client, cmd = 23, title = tr("فیلتر مک‌آدرس"),
        fields = listOf(
            RuleField("mac", tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")),
            RuleField("remark", tr("توضیح"))
        ),
        summary = { rule ->
            "${rule.optString("mac")} ${rule.optString("remark")}"
        },
        note = tr("دستگاه با این مک‌آدرس از اینترنت محروم می‌شود؛ مک گوشی خودت را وارد نکن."),
        newRuleExtra = JSONObject()
            .put("enableLink", true).put("ippro", "IPV4")
    )
}

@Composable
internal fun ParentalTab(client: ModemClient) {
    ParentalSwitchCard(client)
    GenericRulesCard(
        client = client, cmd = 385, title = tr("محدودیت زمانی"),
        fields = listOf(
            RuleField("mac", tr("مک‌آدرس دستگاه")),
            RuleField("startTime", tr("شروع، مثل 22:00"), "22:00"),
            RuleField("endTime", tr("پایان، مثل 07:00"), "07:00"),
            RuleField(
                "scheduleDays",
                tr("روزها با کاما (۰=یکشنبه تا ۶=شنبه)"),
                "0,1,2,3,4,5,6"
            )
        ),
        summary = { rule ->
            "${rule.optString("mac")} • ${rule.optString("startTime")}" +
                tr(" تا ") + rule.optString("endTime")
        },
        note = tr("در این بازه‌ی زمانی اینترنت آن دستگاه قطع می‌شود.")
    )
    GenericRulesCard(
        client = client, cmd = 383, title = tr("سایت‌های ممنوع برای دستگاه"),
        fields = listOf(
            RuleField("mac", tr("مک‌آدرس دستگاه")),
            RuleField("url", tr("دامنه، مثل example.com"))
        ),
        summary = { rule ->
            "${rule.optString("mac")} • ${rule.optString("url")}"
        },
        newRuleExtra = JSONObject()
            .put("enableLink", false).put("ippro", "IPV4V6")
    )
    GenericRulesCard(
        client = client, cmd = 382, title = tr("محدودیت سرعت دستگاه"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه")),
            RuleField("maxSpeed", tr("حداکثر سرعت (کیلوبیت بر ثانیه)"), "1024")
        ),
        summary = { rule ->
            rule.optString("ip") + tr(" • حداکثر ") + rule.optString("maxSpeed") + " kbps"
        },
        newRuleExtra = JSONObject().put("ippro", "IPV4")
    )
}

@Composable
private fun ParentalSwitchCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(391, tr("کنترل والدین"))
        }
        val json = result.json
        if (json != null && json.has("enable")) {
            enabled = json.optString("enable") == "1"
            loaded = true
        } else {
            status = result.error ?: tr("خواندن کنترل والدین ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("کنترل والدین")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("کنترل والدین روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = enabled,
                onCheckedChange = { target ->
                    enabled = target
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(
                                391, tr("کنترل والدین"),
                                JSONObject().put("enable", if (target) "1" else "0")
                            )
                        }
                        busy = false
                        status = if (result.ok) {
                            if (target) tr("کنترل والدین روشن شد.")
                            else tr("کنترل والدین خاموش شد.")
                        } else {
                            result.error ?: tr("تغییر ناموفق بود")
                        }
                        statusError = !result.ok
                        load()
                    }
                },
                enabled = !busy
            )
        }
        Text(
            tr("قانون‌های پایین فقط وقتی این گزینه روشن است اعمال می‌شوند."),
            color = Muted, fontSize = 13.sp
        )
    }
}

// ------------------------------------------------------------ VPN + system

@Composable
internal fun VpnSystemTab(
    client: ModemClient,
    onLoggedOut: () -> Unit
) {
    VpnCard(client)
    ChangePasswordCard(client, onLoggedOut)
    ConfigBackupCard(client)
    FactoryResetCard(client, onLoggedOut)
}

@Composable
internal fun VpnCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var vpnSwitch by remember { mutableStateOf(false) }
    var vpnMode by remember { mutableStateOf("0") } // 0 L2TP, 1 PPTP
    var vpnUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var passwd by remember { mutableStateOf("") }
    var mtu by remember { mutableStateOf("") }
    var vpnNat by remember { mutableStateOf(false) }
    var vpnDefault by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf<Boolean?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(272, tr("VPN مودم"))
        }
        val json = result.json
        if (json != null && json.has("vpn_switch")) {
            vpnSwitch = json.optString("vpn_switch") == "1"
            vpnMode = json.optString("vpn_mode", "0").ifEmpty { "0" }
            vpnUrl = json.optString("vpn_url")
            username = json.optString("username")
            passwd = json.optString("passwd")
            mtu = json.optString("vpn_mtu")
            vpnNat = json.optString("vpn_nat") == "1"
            vpnDefault = json.optString("vpn_defualt") == "1"
            connected = json.optString("vpn_status") == "1"
            loaded = true
        } else {
            status = result.error ?: tr("خواندن VPN ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("VPN روی مودم (L2TP/PPTP)")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        KeyValueRow(
            tr("وضعیت اتصال VPN"),
            when (connected) {
                true -> tr("متصل")
                false -> tr("قطع")
                null -> "-"
            }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("VPN روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = vpnSwitch, onCheckedChange = { vpnSwitch = it })
        }
        if (vpnSwitch) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = vpnMode == "0",
                    onClick = { vpnMode = "0" },
                    label = { Text("L2TP") }
                )
                FilterChip(
                    selected = vpnMode == "1",
                    onClick = { vpnMode = "1" },
                    label = { Text("PPTP") }
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = vpnUrl, onValueChange = { vpnUrl = it.trim() },
                label = { Text(tr("آدرس سرور VPN")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = username, onValueChange = { username = it.trim() },
                label = { Text(tr("نام کاربری VPN")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = passwd, onValueChange = { passwd = it },
                label = { Text(tr("رمز VPN")) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mtu,
                onValueChange = { mtu = it.filter { c -> c.isDigit() } },
                label = { Text("MTU") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("NAT روی VPN"), modifier = Modifier.weight(1f))
                Switch(checked = vpnNat, onCheckedChange = { vpnNat = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("مسیر پیش‌فرض از VPN"), modifier = Modifier.weight(1f))
                Switch(checked = vpnDefault, onCheckedChange = { vpnDefault = it })
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال VPN")) }
        Text(
            tr("این VPN قدیمی L2TP/PPTP است و بیشتر سرویس‌های امروزی پشتیبانی‌اش ") +
                tr("نمی‌کنند؛ اگر سرور اشتباه باشد اینترنت خانه قطع می‌شود تا VPN را خاموش کنی."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال تنظیمات VPN؟"),
            text = tr("اتصال اینترنت خانه ممکن است چند لحظه قطع شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val extra = JSONObject()
                    if (vpnSwitch) {
                        extra.put("subcmd", vpnMode)
                            .put("vpn_switch", "1")
                            .put("vpn_mode", vpnMode)
                            .put("vpn_nat", if (vpnNat) "1" else "0")
                            .put("vpn_defualt", if (vpnDefault) "1" else "0")
                            .put("vpn_url", vpnUrl)
                            .put("username", username)
                            .put("passwd", passwd)
                            .put("vpn_mtu", mtu)
                    } else {
                        extra.put("vpn_switch", "0")
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(272, tr("VPN مودم"), extra)
                    }
                    busy = false
                    status = if (result.ok) tr("VPN اعمال شد.")
                    else result.error ?: tr("اعمال ناموفق بود")
                    statusError = !result.ok
                    if (result.ok) {
                        delay(2000)
                        load()
                    }
                }
            }
        )
    }
}

@Composable
internal fun ChangePasswordCard(
    client: ModemClient,
    onLoggedOut: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var oldPass by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }
    var newPass2 by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    SectionCard(tr("تغییر رمز پنل مودم")) {
        StatusLine(status, statusError)
        OutlinedTextField(
            value = oldPass, onValueChange = { oldPass = it },
            label = { Text(tr("رمز فعلی")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = newPass, onValueChange = { newPass = it },
            label = { Text(tr("رمز جدید")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = newPass2, onValueChange = { newPass2 = it },
            label = { Text(tr("تکرار رمز جدید")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                when {
                    oldPass.isEmpty() || newPass.isEmpty() -> {
                        status = tr("رمز فعلی و جدید را کامل کن")
                        statusError = true
                    }
                    newPass != newPass2 -> {
                        status = tr("رمز جدید و تکرارش یکی نیست")
                        statusError = true
                    }
                    newPass == oldPass -> {
                        status = tr("رمز جدید با رمز فعلی یکی است")
                        statusError = true
                    }
                    else -> confirmSave = true
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("تغییر رمز")) }
        Text(
            tr("بعد از تغییر رمز، از اپ خارج می‌شوی و باید با رمز جدید وارد شوی. ") +
                tr("رمز جدید را جایی یادداشت کن؛ بازیابی‌اش فقط با ریست کارخانه‌ای است."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("تغییر رمز پنل؟"),
            text = tr("رمز admin عوض می‌شود و نشست فعلی بسته می‌شود."),
            confirmLabel = tr("رمز را عوض کن"),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            102, tr("تغییر رمز"),
                            JSONObject()
                                .put("subcmd", 0)
                                .put("newPasswd", b64Encode(newPass))
                                .put("old_passwd", b64Encode(oldPass))
                        )
                    }
                    busy = false
                    if (result.json?.optString("message") == "success") {
                        onLoggedOut()
                    } else {
                        status = when (result.json?.optString("message")) {
                            "passwd error" -> tr("رمز فعلی اشتباه است")
                            "username passwd same" ->
                                tr("رمز نباید با نام کاربری یکی باشد")
                            else -> result.error ?: tr("تغییر رمز ناموفق بود")
                        }
                        statusError = true
                    }
                }
            }
        )
    }
}

@Composable
internal fun ConfigBackupCard(client: ModemClient) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    SectionCard(tr("پشتیبان‌گیری از تنظیمات مودم")) {
        StatusLine(status, statusError)
        Button(
            onClick = {
                busy = true
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) {
                        client.downloadConfig()
                    }
                    busy = false
                    if (bytes == null || bytes.isEmpty()) {
                        status = tr("گرفتن فایل تنظیمات از مودم ناموفق بود")
                        statusError = true
                    } else {
                        val file = saveAndShareConfig(context, bytes)
                        status = if (file != null) {
                            tr("فایل تنظیمات گرفته شد (%s بایت) و آماده‌ی اشتراک است.").format(bytes.size)
                        } else {
                            tr("فایل گرفته شد ولی ذخیره‌اش روی گوشی ناموفق بود")
                        }
                        statusError = file == null
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("گرفتن فایل پشتیبان تنظیمات")) }
        Text(
            tr("فایل تنظیمات ممکن است رمزهای وای‌فای و VPN را داخل خودش داشته باشد؛ ") +
                tr("جای امنی نگهش دار و برای کسی نفرست. برگرداندن فایل (Restore) ") +
                tr("فعلاً از پنل وب انجام می‌شود."),
            color = Muted, fontSize = 13.sp
        )
    }
}

private fun saveAndShareConfig(context: Context, bytes: ByteArray): File? {
    return try {
        val dir = File(context.getExternalFilesDir(null), "backup")
        dir.mkdirs()
        val file = File(dir, "x28-config-backup.conf")
        file.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, tr("ذخیره فایل تنظیمات")))
        file
    } catch (e: Exception) {
        null
    }
}

@Composable
internal fun FactoryResetCard(
    client: ModemClient,
    onLoggedOut: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var confirmStep by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    SectionCard(tr("بازگشت به تنظیمات کارخانه")) {
        Text(
            tr("همه‌ی تنظیمات مودم پاک می‌شود: وای‌فای، APN، رزروها، قفل باند و ") +
                tr("رمز پنل به حالت اول برمی‌گردد و مودم ری‌استارت می‌شود. ") +
                tr("قبلش حتماً فایل پشتیبان بگیر."),
            color = Color(0xFFFCA5A5), fontSize = 14.sp
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmStep = 1 },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ریست کارخانه‌ای مودم")) }
    }

    if (confirmStep == 1) {
        ConfirmDialog(
            title = tr("مطمئنی؟"),
            text = tr("همه‌ی تنظیمات پاک می‌شود و اینترنت خانه تا تنظیم دوباره قطع است."),
            confirmLabel = tr("ادامه"),
            onDismiss = { confirmStep = 0 },
            onConfirm = { confirmStep = 2 }
        )
    }
    if (confirmStep == 2) {
        ConfirmDialog(
            title = tr("تأیید نهایی ریست کارخانه‌ای"),
            text = tr("این کار برگشت ندارد. فایل پشتیبان را گرفته‌ای؟"),
            confirmLabel = tr("بله، ریست کن"),
            onDismiss = { confirmStep = 0 },
            onConfirm = {
                confirmStep = 0
                busy = true
                scope.launch {
                    withContext(Dispatchers.IO) {
                        client.postCmd(112, tr("ریست کارخانه‌ای"), JSONObject())
                    }
                    busy = false
                    onLoggedOut()
                }
            }
        )
    }
}
