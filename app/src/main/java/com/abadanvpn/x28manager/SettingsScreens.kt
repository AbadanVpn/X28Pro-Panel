package com.abadanvpn.x28manager

import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun b64Encode(text: String): String =
    Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

internal fun b64Decode(text: String): String = try {
    String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8)
} catch (e: Exception) {
    text
}

@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = tr("اعمال کن"),
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = { Text(text) },
        confirmButton = {
            Button(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف")) }
        }
    )
}

@Composable
internal fun StatusLine(message: String?, isError: Boolean = false) {
    if (!message.isNullOrEmpty()) {
        Text(
            message,
            color = if (isError) Color(0xFFFCA5A5) else Color(0xFF6EE7B7),
            fontSize = 14.sp
        )
        Spacer(Modifier.height(8.dp))
    }
}

// ---------------------------------------------------------------- Wi-Fi

@Composable
internal fun WifiSettingsTab(client: ModemClient) {
    WifiBandCard(client, cmd = 2, title = tr("وای‌فای ۲٫۴ گیگاهرتز"))
    WifiBandCard(client, cmd = 211, title = tr("وای‌فای ۵ گیگاهرتز"))
    Text(
        tr("نوع امنیت (WPA2/WPA3 و…) در این نسخه دست نمی‌خورد و همان مقدار فعلی ") +
            tr("مودم دوباره فرستاده می‌شود؛ تغییرش در فاز بعدی اضافه می‌شود."),
        color = Muted, fontSize = 13.sp
    )
}

@Composable
private fun WifiBandCard(client: ModemClient, cmd: Int, title: String) {
    val scope = rememberCoroutineScope()
    var loaded by remember(cmd) { mutableStateOf(false) }
    var wifiOpen by remember(cmd) { mutableStateOf(false) }
    var broadcast by remember(cmd) { mutableStateOf(true) }
    var ssid by remember(cmd) { mutableStateOf("") }
    var key by remember(cmd) { mutableStateOf("") }
    var authType by remember(cmd) { mutableStateOf("") }
    var wifiSames by remember(cmd) { mutableStateOf(false) }
    var status by remember(cmd) { mutableStateOf<String?>(null) }
    var statusError by remember(cmd) { mutableStateOf(false) }
    var confirmSave by remember(cmd) { mutableStateOf(false) }
    var busy by remember(cmd) { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("subcmd", 0))
        }
        val json = result.json
        if (result.ok && json != null) {
            wifiOpen = json.optString("wifiOpen") == "1"
            broadcast = json.optString("broadcast") == "1"
            ssid = b64Decode(json.optString("ssid"))
            key = json.optString("key")
            authType = json.optString("authenticationType")
            wifiSames = json.optString("wifiSames") == "1"
            loaded = true
        } else {
            status = result.error ?: tr("خواندن تنظیمات وای‌فای ناموفق بود")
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("وای‌فای روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = wifiOpen, onCheckedChange = { wifiOpen = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("نام شبکه دیده شود (Broadcast)"), modifier = Modifier.weight(1f))
            Switch(checked = broadcast, onCheckedChange = { broadcast = it })
        }
        if (wifiSames) {
            Text(
                tr("این باند با باند دیگر هم‌نام است (حالت یکپارچه مودم)."),
                color = Muted, fontSize = 13.sp
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = ssid, onValueChange = { ssid = it },
            label = { Text(tr("نام شبکه (SSID)")) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = key, onValueChange = { key = it },
            label = { Text(tr("رمز وای‌فای")) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        KeyValueRow(tr("کد نوع امنیت فعلی"), authType.ifEmpty { "-" })
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ذخیره‌ی %s").format(title)) }
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال تنظیمات وای‌فای؟"),
            text = tr("با ذخیره، دستگاه‌های وصل به این باند ممکن است قطع شوند و ") +
                tr("باید با نام/رمز جدید دوباره وصل شوند. گوشی خودت هم اگر روی ") +
                tr("همین باند است قطع می‌شود."),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val init = withContext(Dispatchers.IO) {
                        client.getCmd(417, tr("وضعیت وای‌فای"))
                    }
                    if (init.json?.optString("wifiStatus") != "1") {
                        status = tr("مودم می‌گوید وای‌فای آماده‌ی تغییر نیست؛ کمی صبر کن.")
                        statusError = true
                        busy = false
                        return@launch
                    }
                    val extra = JSONObject()
                        .put("subcmd", 0)
                        .put("wifiOpen", if (wifiOpen) "1" else "0")
                        .put("broadcast", if (broadcast) "1" else "0")
                        .put("ssid", b64Encode(ssid))
                        .put("key", key)
                        .put("authenticationType", authType)
                        .put("wifiSames", if (wifiSames) "1" else "0")
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(cmd, title, extra)
                    }
                    busy = false
                    if (result.ok) {
                        status = tr("ذخیره شد؛ در حال خواندن دوباره از مودم…")
                        statusError = false
                        delay(3000)
                        load()
                        status = tr("تنظیمات %s اعمال و تأیید شد.").format(title)
                    } else {
                        status = result.error ?: tr("ذخیره ناموفق بود")
                        statusError = true
                    }
                }
            }
        )
    }
}

// ---------------------------------------------------------------- APN

private data class ApnItem(
    var name: String,
    var apnName: String,
    var auth: String,
    var user: String,
    var password: String,
    var editable: Boolean,
    var isDefault: Boolean
)

@Composable
internal fun ApnTab(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<ApnItem>() }
    var loaded by remember { mutableStateOf(false) }
    var mtu by remember { mutableStateOf("") }
    var ipType by remember { mutableStateOf("IP") }
    var nat by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSaveList by remember { mutableStateOf(false) }
    var confirmSaveSettings by remember { mutableStateOf(false) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }

    suspend fun load() {
        val listResult = withContext(Dispatchers.IO) {
            client.getCmd(248, tr("لیست APN"))
        }
        val settingsResult = withContext(Dispatchers.IO) {
            client.getCmd(213, tr("تنظیمات APN"), JSONObject().put("subcmd", 3))
        }
        items.clear()
        val array = listResult.json?.optJSONArray("apn_list")
        if (array != null) {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                items.add(
                    ApnItem(
                        name = obj.optString("name"),
                        apnName = obj.optString("apnName"),
                        auth = obj.optString("selectAuthtication", "0"),
                        user = obj.optString("apnUserName"),
                        password = obj.optString("apnUserPassword"),
                        editable = obj.optString("edit_flag") == "1",
                        isDefault = obj.optString("default_flag") == "1"
                    )
                )
            }
        }
        settingsResult.json?.let { json ->
            mtu = json.optString("apnMTU")
            ipType = json.optString("selectType", "IP").ifEmpty { "IP" }
            nat = json.optString("apnNatName") == "1"
        }
        loaded = true
        if (!listResult.ok) {
            status = listResult.error ?: tr("خواندن APN ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("APN اینترنت سیم‌کارت")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (items.isEmpty()) {
            Text(tr("لیست APN خالی برگشت."), color = Muted)
        }
        items.forEachIndexed { index, item ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                RadioButton(
                    selected = item.isDefault,
                    onClick = {
                        items.forEachIndexed { i, other ->
                            items[i] = other.copy(isDefault = i == index)
                        }
                    }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name.ifEmpty { item.apnName },
                        fontWeight = FontWeight.Bold, fontSize = 15.sp
                    )
                    Text(
                        tr("APN: %s • احراز هویت: %s").format(item.apnName, apnAuthName(item.auth)) +
                            if (item.isDefault) tr(" • پیش‌فرض") else "",
                        color = Muted, fontSize = 13.sp
                    )
                }
                if (item.editable) {
                    TextButton(onClick = { editingIndex = index }) { Text(tr("ویرایش")) }
                    TextButton(onClick = { items.removeAt(index) }) {
                        Text(tr("حذف"), color = Color(0xFFFCA5A5))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                items.add(ApnItem("", "", "0", "", "", editable = true, isDefault = false))
                editingIndex = items.lastIndex
            }) { Text(tr("افزودن APN")) }
            Button(
                onClick = { confirmSaveList = true },
                enabled = !busy && items.isNotEmpty()
            ) { Text(tr("ذخیره‌ی لیست APN")) }
        }
        Text(
            tr("APN اشتباه یعنی قطع اینترنت؛ APN فعلی ایرانسل تو mtnirancell است. ") +
                tr("قبل از تغییر، مقدار فعلی را یادداشت کن."),
            color = Muted, fontSize = 13.sp
        )
    }

    SectionCard(tr("تنظیمات APN (MTU و نوع IP)")) {
        OutlinedTextField(
            value = mtu, onValueChange = { mtu = it.filter { c -> c.isDigit() } },
            label = { Text(tr("MTU (۵۷۶ تا ۱۵۰۰)")) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("IP" to "IPv4", "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6")
                .forEach { (value, label) ->
                    FilterChip(
                        selected = ipType == value,
                        onClick = { ipType = value },
                        label = { Text(tr(label)) }
                    )
                }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("NAT روی APN"), modifier = Modifier.weight(1f))
            Switch(checked = nat, onCheckedChange = { nat = it })
        }
        Button(
            onClick = { confirmSaveSettings = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ذخیره‌ی تنظیمات APN")) }
    }

    editingIndex?.let { index ->
        if (index in items.indices) {
            ApnEditDialog(
                item = items[index],
                onDismiss = { editingIndex = null },
                onSave = { edited ->
                    items[index] = edited
                    editingIndex = null
                }
            )
        }
    }

    if (confirmSaveList) {
        ConfirmDialog(
            title = tr("ذخیره‌ی لیست APN؟"),
            text = tr("APN پیش‌فرض و ویرایش‌ها روی مودم اعمال می‌شود و اتصال ") +
                tr("اینترنت ممکن است چند لحظه قطع و وصل شود."),
            onDismiss = { confirmSaveList = false },
            onConfirm = {
                confirmSaveList = false
                busy = true
                scope.launch {
                    val array = JSONArray()
                    items.forEach { item ->
                        array.put(
                            JSONObject()
                                .put("name", item.name)
                                .put("apnName", item.apnName)
                                .put("selectAuthtication", item.auth)
                                .put("apnUserName", item.user)
                                .put("apnUserPassword", item.password)
                                .put("edit_flag", if (item.editable) "1" else "0")
                                .put("default_flag", if (item.isDefault) "1" else "0")
                        )
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            248, tr("لیست APN"),
                            JSONObject().put("apn_list", array)
                        )
                    }
                    busy = false
                    if (result.ok) {
                        status = tr("لیست APN ذخیره شد.")
                        statusError = false
                        delay(2000)
                        load()
                    } else {
                        status = result.error ?: tr("ذخیره‌ی APN ناموفق بود")
                        statusError = true
                    }
                }
            }
        )
    }

    if (confirmSaveSettings) {
        ConfirmDialog(
            title = tr("ذخیره‌ی تنظیمات APN؟"),
            text = tr("MTU و نوع IP و NAT روی مودم اعمال می‌شود."),
            onDismiss = { confirmSaveSettings = false },
            onConfirm = {
                confirmSaveSettings = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            213, tr("تنظیمات APN"),
                            JSONObject()
                                .put("subcmd", 3)
                                .put("selectType", ipType)
                                .put("apnMTU", mtu)
                                .put("apnNatName", if (nat) "1" else "0")
                        )
                    }
                    busy = false
                    status = if (result.ok) {
                        tr("تنظیمات APN ذخیره شد.")
                    } else {
                        result.error ?: tr("ذخیره ناموفق بود")
                    }
                    statusError = !result.ok
                    if (result.ok) load()
                }
            }
        )
    }
}

private fun apnAuthName(code: String): String = when (code) {
    "0" -> tr("بدون احراز هویت")
    "1" -> "PAP"
    "2" -> "CHAP"
    "3" -> "PAP/CHAP"
    else -> code
}

@Composable
private fun ApnEditDialog(
    item: ApnItem,
    onDismiss: () -> Unit,
    onSave: (ApnItem) -> Unit
) {
    var name by remember { mutableStateOf(item.name) }
    var apnName by remember { mutableStateOf(item.apnName) }
    var auth by remember { mutableStateOf(item.auth) }
    var user by remember { mutableStateOf(item.user) }
    var password by remember { mutableStateOf(item.password) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("ویرایش APN")) },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(tr("نام نمایشی")) }, singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apnName, onValueChange = { apnName = it.trim() },
                    label = { Text("APN") }, singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("0", "1", "2", "3").forEach { code ->
                        FilterChip(
                            selected = auth == code,
                            onClick = { auth = code },
                            label = { Text(apnAuthName(code), fontSize = 12.sp) }
                        )
                    }
                }
                if (auth != "0") {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = user, onValueChange = { user = it },
                        label = { Text(tr("نام کاربری APN")) }, singleLine = true
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text(tr("رمز APN")) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    item.copy(
                        name = name, apnName = apnName, auth = auth,
                        user = user, password = password
                    )
                )
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("انصراف")) }
        }
    )
}

// ---------------------------------------------------------------- SMS / USSD

private data class SmsItem(
    val index: String,
    val flag: String,
    val phone: String,
    val date: String,
    val text: String
)

private fun parseSmsList(json: JSONObject?): List<SmsItem> {
    val raw = json?.optString("sms_list").orEmpty()
    if (raw.isEmpty()) return emptyList()
    return raw.split(",").mapNotNull { entry ->
        val parts = b64Decode(entry).split(" ")
        if (parts.size < 5) return@mapNotNull null
        SmsItem(
            index = parts[0],
            flag = parts[1],
            phone = parts[2].replace("$", " "),
            date = parts[3] + " " + parts[4],
            text = parts.drop(5).joinToString(" ")
        )
    }
}

@Composable
internal fun SmsUssdTab(client: ModemClient, showUssd: Boolean = true) {
    val scope = rememberCoroutineScope()
    var box by remember { mutableStateOf(0) } // 0 inbox, 1 outbox
    val messages = remember { mutableStateListOf<SmsItem>() }
    var total by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }
    var smsText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SmsItem?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(
                12, tr("پیامک‌ها"),
                JSONObject().put("page_num", 1).put("subcmd", box)
            )
        }
        messages.clear()
        messages.addAll(parseSmsList(result.json))
        total = result.json?.optString("sms_total").orEmpty()
        if (!result.ok) {
            status = result.error ?: tr("خواندن پیامک‌ها ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(box) { load() }

    SectionCard(tr("پیامک‌های سیم‌کارت مودم")) {
        StatusLine(status, statusError)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = box == 0, onClick = { box = 0 },
                label = { Text(tr("صندوق ورودی")) }
            )
            FilterChip(
                selected = box == 1, onClick = { box = 1 },
                label = { Text(tr("ارسال‌شده‌ها")) }
            )
            OutlinedButton(onClick = { scope.launch { load() } }) {
                Text(tr("تازه‌سازی"))
            }
        }
        if (total.isNotEmpty()) {
            Text(tr("تعداد کل: %s").format(total), color = Muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
        if (messages.isEmpty()) {
            Text(tr("پیامکی نیست."), color = Muted)
        }
        messages.forEach { sms ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sms.phone,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(sms.date, color = Muted, fontSize = 12.sp)
                }
                Text(sms.text, fontSize = 14.sp)
                Row {
                    if (box == 0 && sms.flag != "1") {
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    client.postCmd(
                                        12, tr("خوانده‌شده"),
                                        JSONObject().put("index", sms.index)
                                    )
                                }
                                load()
                            }
                        }) { Text(tr("خوانده شد")) }
                    }
                    TextButton(onClick = {
                        phone = sms.phone
                    }) { Text(tr("پاسخ")) }
                    TextButton(onClick = { deleteTarget = sms }) {
                        Text(tr("حذف"), color = Color(0xFFFCA5A5))
                    }
                }
            }
        }
    }

    SectionCard(tr("ارسال پیامک")) {
        OutlinedTextField(
            value = phone, onValueChange = { phone = it.trim() },
            label = { Text(tr("شماره گیرنده")) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = smsText, onValueChange = { smsText = it },
            label = { Text(tr("متن پیامک")) },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                if (phone.isEmpty() || smsText.isEmpty()) {
                    status = tr("شماره و متن پیامک را کامل کن")
                    statusError = true
                    return@Button
                }
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            13, tr("ارسال پیامک"),
                            JSONObject()
                                .put("phoneNo", phone)
                                .put("content", b64Encode(smsText))
                        )
                    }
                    busy = false
                    status = if (result.ok) {
                        smsText = ""
                        tr("پیامک ارسال شد.")
                    } else {
                        result.error ?: tr("ارسال پیامک ناموفق بود")
                    }
                    statusError = !result.ok
                    if (result.ok && box == 1) load()
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ارسال پیامک")) }
    }

    if (showUssd) UssdCard(client)

    deleteTarget?.let { sms ->
        ConfirmDialog(
            title = tr("حذف پیامک؟"),
            text = tr("پیامک %s از روی سیم‌کارت مودم حذف می‌شود.").format(sms.phone),
            confirmLabel = tr("حذف کن"),
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            14, tr("حذف پیامک"),
                            JSONObject()
                                .put("index", sms.index)
                                .put("subcmd", box)
                        )
                    }
                    status = if (result.ok) tr("پیامک حذف شد.")
                    else result.error ?: tr("حذف ناموفق بود")
                    statusError = !result.ok
                    load()
                }
            }
        )
    }
}

private fun decodeUssdMessage(raw: String): String {
    if (raw.isEmpty()) return ""
    // Panel sends UCS-2 hex; plain text passes through unchanged.
    if (!raw.matches(Regex("[0-9A-Fa-f]+")) || raw.length % 4 != 0) return raw
    val builder = StringBuilder()
    var i = 0
    while (i + 4 <= raw.length) {
        val chunk = raw.substring(i, i + 4)
        if (chunk != "0009" && chunk != "0000") {
            builder.append(chunk.toInt(16).toChar())
        }
        i += 4
    }
    return builder.toString()
}

@Composable
internal fun UssdCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var response by remember { mutableStateOf("") }
    var needReply by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun pollResponse() {
        delay(3000)
        val result = withContext(Dispatchers.IO) {
            client.getCmd(350, tr("پاسخ USSD"))
        }
        val message = result.json?.optString("message").orEmpty()
        when {
            message.isEmpty() -> {
                status = tr("پاسخی از اپراتور نیامد.")
                statusError = true
            }
            message == "507" -> {
                status = tr("مهلت پاسخ USSD تمام شد.")
                statusError = true
            }
            message == "506" -> {
                status = tr("خطای USSD از طرف اپراتور.")
                statusError = true
            }
            else -> {
                response = decodeUssdMessage(message)
                needReply = result.json?.optString("need_reply") == "1"
                status = null
            }
        }
    }

    suspend fun send(ussdCode: String) {
        busy = true
        val result = withContext(Dispatchers.IO) {
            client.postCmd(
                350, "USSD",
                JSONObject().put("subcmd", "0").put("ussd_code", ussdCode)
            )
        }
        if (result.ok) {
            status = tr("ارسال شد؛ منتظر پاسخ اپراتور…")
            statusError = false
            pollResponse()
        } else {
            status = result.error ?: tr("ارسال USSD ناموفق بود")
            statusError = true
        }
        busy = false
    }

    SectionCard(tr("کد USSD")) {
        StatusLine(status, statusError)
        OutlinedTextField(
            value = code, onValueChange = { code = it.trim() },
            label = { Text(tr("کد USSD، مثل *555#")) },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { scope.launch { send(code) } },
                enabled = !busy && code.isNotEmpty()
            ) { Text(tr("اجرا")) }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            client.postCmd(
                                350, tr("لغو USSD"),
                                JSONObject().put("subcmd", "1")
                            )
                        }
                        response = ""
                        needReply = false
                        status = tr("جلسه USSD بسته شد.")
                        statusError = false
                    }
                },
                enabled = !busy
            ) { Text(tr("لغو جلسه")) }
        }
        if (response.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(tr("پاسخ اپراتور:"), fontWeight = FontWeight.Bold)
            Text(response, fontSize = 15.sp)
        }
        if (needReply) {
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = reply, onValueChange = { reply = it.trim() },
                label = { Text(tr("پاسخ تو")) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch {
                        send(reply)
                        reply = ""
                    }
                },
                enabled = !busy && reply.isNotEmpty()
            ) { Text(tr("ارسال پاسخ")) }
        }
    }
}

// ---------------------------------------------------------------- Network / system

@Composable
internal fun NetworkSystemTab(
    client: ModemClient,
    results: Map<Int, CmdResult>,
    showReboot: Boolean = true,
    showData: Boolean = true,
    onRebooted: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var dataOn by remember { mutableStateOf<Boolean?>(null) }
    var networkMode by remember { mutableStateOf("") }
    var flightMode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var confirmData by remember { mutableStateOf<Boolean?>(null) }
    var confirmReboot by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(218, tr("حالت شبکه"))
        }
        result.json?.let { json ->
            dataOn = json.optString("dialMode") == "1"
            networkMode = json.optString("networkMode")
            flightMode = json.optString("flightMode")
        }
        if (!result.ok) {
            status = result.error ?: tr("خواندن حالت شبکه ناموفق بود")
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    if (showData) SectionCard(tr("اینترنت سیم‌کارت")) {
        StatusLine(status, statusError)
        KeyValueRow(tr("کد حالت شبکه فعلی"), networkMode.ifEmpty { "-" })
        KeyValueRow(
            tr("حالت پرواز"),
            when (flightMode) {
                "1" -> tr("روشن")
                "0" -> tr("خاموش")
                else -> "-"
            }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("دیتای موبایل روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = dataOn == true,
                onCheckedChange = { confirmData = it },
                enabled = dataOn != null && !busy
            )
        }
        Text(
            tr("خاموش‌کردن دیتا اینترنت همه‌ی دستگاه‌های خانه را قطع می‌کند؛ ") +
                tr("دسترسی به خود مودم از وای‌فای سر جایش می‌ماند."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (showReboot) SectionCard(tr("سیستم")) {
        Text(
            tr("ری‌استارت مودم حدود دو دقیقه طول می‌کشد و اینترنت خانه در این مدت قطع است."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { confirmReboot = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("ری‌استارت مودم")) }
    }

    confirmData?.let { target ->
        ConfirmDialog(
            title = if (target) tr("روشن‌کردن دیتا؟") else tr("خاموش‌کردن دیتا؟"),
            text = if (target) {
                tr("اتصال اینترنت سیم‌کارت برقرار می‌شود.")
            } else {
                tr("اینترنت همه‌ی دستگاه‌های خانه قطع می‌شود.")
            },
            onDismiss = { confirmData = null },
            onConfirm = {
                confirmData = null
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            222, tr("دیتای موبایل"),
                            JSONObject().put("dialMode", if (target) "1" else "0")
                        )
                    }
                    busy = false
                    status = if (result.ok) {
                        if (target) tr("دیتا روشن شد.") else tr("دیتا خاموش شد.")
                    } else {
                        result.error ?: tr("تغییر دیتا ناموفق بود")
                    }
                    statusError = !result.ok
                    delay(3000)
                    load()
                }
            }
        )
    }

    if (confirmReboot) {
        ConfirmDialog(
            title = tr("ری‌استارت مودم؟"),
            text = tr("مودم خاموش و روشن می‌شود و حدود دو دقیقه اینترنت قطع است. ") +
                tr("بعد از بالا آمدن، دوباره در اپ وارد شو."),
            confirmLabel = tr("ری‌استارت کن"),
            onDismiss = { confirmReboot = false },
            onConfirm = {
                confirmReboot = false
                busy = true
                scope.launch {
                    withContext(Dispatchers.IO) {
                        client.postCmd(
                            6, tr("ری‌استارت"),
                            JSONObject().put("rebootType", 1)
                        )
                    }
                    busy = false
                    onRebooted()
                }
            }
        )
    }
}
