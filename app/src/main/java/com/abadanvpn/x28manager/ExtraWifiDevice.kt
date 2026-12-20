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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Extra Wi-Fi + Device Settings pages (see PANEL-API-MAP.md Sections B and C).
// GenericFormCard translates labels/notes itself, so form strings stay raw Persian.

private fun sw(key: String, label: String, invert: Boolean = false) =
    FField(key, label, FType.SWITCH, invert = invert)

private fun tx(key: String, label: String, def: String = "") =
    FField(key, label, FType.TEXT, defaultValue = def)

private fun nm(key: String, label: String, def: String = "") =
    FField(key, label, FType.NUMBER, defaultValue = def)

private fun pw(key: String, label: String) = FField(key, label, FType.PASSWORD)

private fun ro(key: String, label: String) = FField(key, label, FType.READONLY)

private fun ch(key: String, label: String, vararg options: Pair<String, String>) =
    FField(key, label, FType.CHOICE, options = options.toList())

private val authOptions = listOf(
    "0" to "بدون رمز (Open)", "1" to "WPA-PSK", "2" to "WPA2-PSK",
    "3" to "WPA/WPA2-PSK", "4" to "WPA3-PSK", "5" to "WPA2/WPA3-PSK", "6" to "WEP"
)

private val ipVersionOptions = arrayOf(
    "IPV4" to "IPv4", "IPV6" to "IPv6", "IPV4V6" to "IPv4+IPv6"
)

/** Form whose field list depends on an indexed count read from the modem. */
@Composable
private fun DynamicIndexedCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    note: String?,
    indexBase: Int,
    allowAddRemove: Boolean,
    detectCount: (JSONObject?) -> Int,
    fieldsFor: (Int) -> List<FField>,
    postExtraFor: (Int, JSONObject?) -> JSONObject? = { _, _ -> null }
) {
    var loadedJson by remember(title) { mutableStateOf<JSONObject?>(null) }
    var loaded by remember(title) { mutableStateOf(false) }
    var count by remember(title) { mutableStateOf(0) }
    LaunchedEffect(title) {
        val result = withContext(Dispatchers.IO) { client.getCmd(cmd, title) }
        loadedJson = result.json
        count = detectCount(result.json).coerceIn(0, 16)
        loaded = true
    }
    if (!loaded) {
        SectionCard(title) { Text(tr("در حال خواندن از مودم…"), color = Muted) }
        return
    }
    if (allowAddRemove) {
        SectionCard(tr(title) + tr(" — تعداد")) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr("تعداد فعلی: %s").format(count.toString()),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { if (count > 0) count-- },
                    enabled = count > 0
                ) { Text(tr("کم کردن")) }
                OutlinedButton(
                    onClick = { if (count < 16) count++ },
                    enabled = count < 16
                ) { Text(tr("افزودن")) }
            }
            Text(
                tr("بعد از تغییر تعداد، فرم پایین را ذخیره کن تا روی مودم اعمال شود."),
                color = Muted, fontSize = 13.sp
            )
        }
    }
    GenericFormCard(
        client,
        FormSpec(
            title = title,
            cmd = cmd,
            fields = (indexBase until indexBase + count).flatMap { fieldsFor(it) },
            note = note,
            postExtra = postExtraFor(count, loadedJson)
        )
    )
}

// ------------------------------------------------------------------ Wi-Fi

/** Auxiliary SSID (subcmd 1..3 on cmd 2/211); SSID travels Base64 like the main one. */
@Composable
internal fun AuxSsidCard(client: ModemClient, cmd: Int, subcmd: Int, title: String) {
    val scope = rememberCoroutineScope()
    var loaded by remember(title) { mutableStateOf(false) }
    var wifiOpen by remember(title) { mutableStateOf(false) }
    var broadcast by remember(title) { mutableStateOf(true) }
    var ssid by remember(title) { mutableStateOf("") }
    var key by remember(title) { mutableStateOf("") }
    var auth by remember(title) { mutableStateOf("5") }
    var status by remember(title) { mutableStateOf<String?>(null) }
    var statusError by remember(title) { mutableStateOf(false) }
    var busy by remember(title) { mutableStateOf(false) }
    var confirm by remember(title) { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("subcmd", subcmd))
        }
        val json = result.json
        wifiOpen = json?.optString("wifiOpen") == "1"
        broadcast = json?.optString("broadcast") != "0"
        ssid = b64Decode(json?.optString("ssid").orEmpty())
        key = json?.optString("key").orEmpty()
        auth = json?.optString("authenticationType").orEmpty().ifEmpty { "5" }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(title) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("این شبکه روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = wifiOpen, onCheckedChange = { wifiOpen = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("نام شبکه دیده شود (Broadcast)"), modifier = Modifier.weight(1f))
            Switch(checked = broadcast, onCheckedChange = { broadcast = it })
        }
        OutlinedTextField(
            value = ssid, onValueChange = { ssid = it },
            label = { Text(tr("نام شبکه (SSID)")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Text(tr("نوع امنیت"), color = Muted, fontSize = 13.sp)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            authOptions.forEach { (value, label) ->
                FilterChip(
                    selected = auth == value, onClick = { auth = value },
                    label = { Text(tr(label)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF2563EB),
                        selectedLabelColor = Color.White,
                        containerColor = Color(0x99131E3A)
                    )
                )
            }
        }
        if (auth != "0") {
            OutlinedTextField(
                value = key, onValueChange = { key = it },
                label = { Text(tr("رمز وای‌فای (۸ تا ۶۳ حرف)")) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            tr("شبکه‌ی دوم فقط وقتی کار می‌کند که رادیوی اصلی همان باند روشن باشد؛ ") + tr("ممکن است فریمور تو این SSID اضافه را فعال نکرده باشد."),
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
            title = tr("ذخیره‌ی %s؟").format(tr(title)),
            text = tr("دستگاه‌های متصل به این شبکه ممکن است قطع شوند."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val payload = JSONObject()
                        .put("subcmd", subcmd)
                        .put("wifiOpen", if (wifiOpen) "1" else "0")
                        .put("broadcast", if (broadcast) "1" else "0")
                        .put("ssid", b64Encode(ssid.trim()))
                        .put("key", key)
                        .put("authenticationType", auth)
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(cmd, title, payload)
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
}

/** Wi-Fi advanced page: cmd 230 (2.4G) / 231 (5G). */
@Composable
internal fun WifiAdvancedCard(client: ModemClient, cmd: Int, title: String, is5g: Boolean) {
    val bandWidthOptions = if (is5g) arrayOf(
        "0" to "20MHz", "1" to "40MHz", "3" to "80MHz", "4" to "160MHz"
    ) else arrayOf(
        "0" to "20MHz", "1" to "40MHz", "2" to "20/40MHz"
    )
    val fields = mutableListOf(
        sw("wifiOpen", "رادیوی این باند روشن باشد"),
        sw("performance", "حالت کارایی بالا (Performance)"),
        sw("wifiwmm", "WMM"),
        tx("txPower", "قدرت ارسال (همان مقدار فعلی پنل)"),
        tx("countryCode", "کد کشور (همان مقدار فعلی پنل)"),
        tx("channel", "کانال (auto یا شماره کانال)"),
        tx("wifiWorkMode", "حالت کاری وای‌فای (کد فریمور)"),
        ch("bandWidth", "پهنای باند کانال", *bandWidthOptions),
        nm("maxNum", "حداکثر تعداد دستگاه متصل (۱ تا ۳۲)"),
        nm("connectNum", "آستانه‌ی اتصال ( ‎-۹۹ تا ۰)"),
        nm("eliminateNum", "آستانه‌ی حذف دستگاه ضعیف ( ‎-۹۹ تا ۰)")
    )
    if (is5g) {
        // Panel inverts dfsSwitch: UI on <=> stored "0".
        fields.add(sw("dfsSwitch", "کانال‌های DFS مجاز باشند", invert = true))
    }
    GenericFormCard(
        client,
        FormSpec(
            title = title, cmd = cmd, fields = fields,
            note = tr("تغییر کانال یا پهنای باند دستگاه‌های متصل را لحظه‌ای قطع می‌کند. ") + tr("آستانه‌ی اتصال باید بزرگ‌تر یا مساوی آستانه‌ی حذف باشد.")
        )
    )
}

/** Wi-Fi coverage power: cmd 411, both bands set to the same value. */
@Composable
internal fun WifiPowerCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "پوشش وای‌فای (قدرت آنتن)",
            cmd = 411,
            fields = listOf(
                ch(
                    "txPower", "محدوده‌ی پوشش هر دو باند",
                    "15" to "کم", "50" to "متوسط", "100" to "زیاد"
                ),
                ch(
                    "txPower5g", "مقدار باند ۵ گیگاهرتز (همان بالا)",
                    "15" to "کم", "50" to "متوسط", "100" to "زیاد"
                )
            ),
            note = "پنل هر دو باند را با یک مقدار تنظیم می‌کند؛ هر دو گزینه را یکسان انتخاب کن."
        )
    )
}

/** 5G TPC switch: cmd 242 (superadmin page in the panel). */
@Composable
internal fun TpcCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "کنترل توان 5G (TPC)",
            cmd = 242,
            fields = listOf(sw("tpcSwitch", "TPC روشن باشد")),
            note = "این صفحه در پنل فقط برای سوپرادمین است و ممکن است روی فریمور تو اثری نداشته باشد."
        )
    )
}

/** WPS: cmd 132 switch, cmd 243 client PIN / PBC, cmd 244 random PIN. */
@Composable
internal fun WpsCard(client: ModemClient, subcmd: Int, title: String) {
    val scope = rememberCoroutineScope()
    val switchKey = if (subcmd == 0) "wlan2g_wps_switch" else "wlan5g_wps_switch"
    var loaded by remember(title) { mutableStateOf(false) }
    var wpsOn by remember(title) { mutableStateOf(false) }
    var pin by remember(title) { mutableStateOf("") }
    var randomPin by remember(title) { mutableStateOf("") }
    var status by remember(title) { mutableStateOf<String?>(null) }
    var statusError by remember(title) { mutableStateOf(false) }
    var busy by remember(title) { mutableStateOf(false) }
    var pendingAction by remember(title) { mutableStateOf<String?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(132, title, JSONObject().put("subcmd", subcmd))
        }
        wpsOn = result.json?.optString(switchKey) == "1"
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(title) { load() }

    fun run(action: String) {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                when (action) {
                    "switch" -> client.postCmd(
                        132, title,
                        JSONObject().put("subcmd", subcmd)
                            .put(switchKey, if (wpsOn) "1" else "0")
                    )
                    "pin" -> client.postCmd(
                        243, title,
                        JSONObject().put("subcmd", subcmd).put("wpsPin", pin.trim())
                    )
                    "pbc" -> client.postCmd(
                        243, title, JSONObject().put("subcmd", subcmd + 2)
                    )
                    else -> {
                        val extra = JSONObject()
                        if (subcmd == 1) extra.put("wpsType", 1)
                        client.postCmd(244, title, extra)
                    }
                }
            }
            busy = false
            if (action == "random") {
                randomPin = result.json?.optString("random_ping").orEmpty()
            }
            status = if (result.ok) tr("انجام شد؛ روی دستگاه مقصد هم WPS را فعال کن.")
            else result.error ?: tr("ناموفق بود")
            statusError = !result.ok
            if (action == "switch" && result.ok) load()
        }
    }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr("WPS روشن باشد"), modifier = Modifier.weight(1f))
            Switch(checked = wpsOn, onCheckedChange = { wpsOn = it })
        }
        Button(onClick = { pendingAction = "switch" }, enabled = !busy) {
            Text(tr("ذخیره‌ی وضعیت WPS"))
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = pin, onValueChange = { pin = it },
            label = { Text(tr("PIN هشت‌رقمی دستگاه")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { pendingAction = "pin" },
                enabled = !busy && pin.trim().length == 8
            ) { Text(tr("اتصال با PIN")) }
            OutlinedButton(onClick = { pendingAction = "pbc" }, enabled = !busy) {
                Text(tr("اتصال دکمه‌ای (PBC)"))
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { pendingAction = "random" }, enabled = !busy) {
            Text(tr("ساخت PIN تصادفی مودم"))
        }
        if (randomPin.isNotEmpty()) {
            KeyValueRow(tr("PIN تصادفی (دو دقیقه معتبر)"), randomPin)
        }
        Text(
            tr("WPS وقتی نام شبکه مخفی یا رمزنگاری WPA3 خالص باشد کار نمی‌کند. ") + tr("برای امنیت، بعد از اتصال دستگاه WPS را خاموش کن."),
            color = Muted, fontSize = 13.sp
        )
    }

    pendingAction?.let { action ->
        ConfirmDialog(
            title = tr("WPS"),
            text = tr("این عملیات روی مودم انجام شود؟"),
            onDismiss = { pendingAction = null },
            onConfirm = {
                pendingAction = null
                run(action)
            }
        )
    }
}

/** Wi-Fi MAC black/white list: cmd 278, datas is an object (subcmd "1"=2.4G, "0"=5G). */
@Composable
internal fun WifiMacListCard(client: ModemClient, subcmd: String, title: String) {
    val scope = rememberCoroutineScope()
    val entries = remember(title) { mutableStateListOf<Pair<String, String>>() }
    var loaded by remember(title) { mutableStateOf(false) }
    var mode by remember(title) { mutableStateOf("close") }
    var newMac by remember(title) { mutableStateOf("") }
    var newRemark by remember(title) { mutableStateOf("") }
    var status by remember(title) { mutableStateOf<String?>(null) }
    var statusError by remember(title) { mutableStateOf(false) }
    var busy by remember(title) { mutableStateOf(false) }
    var confirm by remember(title) { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(278, title, JSONObject().put("subcmd", subcmd))
        }
        val datas = result.json?.optJSONObject("datas")
        mode = datas?.optString("macfilter").orEmpty().ifEmpty { "close" }
        entries.clear()
        val list = datas?.optJSONArray("maclist")
        if (list != null) {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                entries.add(item.optString("mac") to item.optString("remarks"))
            }
        }
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(title) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        Text(tr("حالت لیست"), color = Muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "close" to "خاموش", "allow" to "لیست سفید (فقط این‌ها)",
                "deny" to "لیست سیاه (به‌جز این‌ها)"
            ).forEach { (value, label) ->
                FilterChip(
                    selected = mode == value, onClick = { mode = value },
                    label = { Text(tr(label)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF2563EB),
                        selectedLabelColor = Color.White,
                        containerColor = Color(0x99131E3A)
                    )
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        if (entries.isEmpty()) Text(tr("مک‌آدرسی ثبت نشده است."), color = Muted)
        entries.forEachIndexed { index, (mac, remark) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (remark.isEmpty()) mac else "$mac • $remark",
                    modifier = Modifier.weight(1f), fontSize = 14.sp
                )
                TextButton(onClick = { entries.removeAt(index) }) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        OutlinedTextField(
            value = newMac, onValueChange = { newMac = it },
            label = { Text(tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = newRemark, onValueChange = { newRemark = it },
            label = { Text(tr("توضیح (اختیاری)")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val mac = newMac.trim().uppercase()
                    if (mac.isNotEmpty() && entries.none { it.first == mac }) {
                        entries.add(mac to newRemark.trim())
                    }
                    newMac = ""
                    newRemark = ""
                },
                enabled = newMac.isNotBlank()
            ) { Text(tr("افزودن به لیست")) }
            Button(onClick = { confirm = true }, enabled = !busy) {
                Text(tr("ذخیره روی مودم"))
            }
        }
        Text(
            tr("هشدار: در حالت لیست سفید اگر مک گوشی خودت در لیست نباشد، ") + tr("اتصال وای‌فای خودت قطع می‌شود."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی %s؟").format(tr(title)),
            text = tr("لیست مک‌آدرس روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val maclist = JSONArray()
                    entries.forEach { (mac, remark) ->
                        maclist.put(JSONObject().put("mac", mac).put("remarks", remark))
                    }
                    val payload = JSONObject()
                        .put("subcmd", subcmd)
                        .put("success", true)
                        .put(
                            "datas",
                            JSONObject().put("macfilter", mode).put("maclist", maclist)
                        )
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(278, title, payload)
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
}

/** Wi-Fi QR payload as copyable text (panel builds it client-side; no QR library here). */
@Composable
internal fun WifiQrCard(client: ModemClient) {
    val clipboard = LocalClipboardManager.current
    var payloads by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val out = mutableListOf<Pair<String, String>>()
        for ((cmd, label) in listOf(2 to "وای‌فای ۲٫۴ گیگاهرتز", 211 to "وای‌فای ۵ گیگاهرتز")) {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(cmd, label, JSONObject().put("subcmd", 0))
            }
            val json = result.json ?: continue
            val ssid = b64Decode(json.optString("ssid"))
            val key = json.optString("key")
            val auth = json.optString("authenticationType")
            val payload = if (auth == "4") "WIFI:T:SAE;S:$ssid;P:$key;;"
            else "WIFI:T:WPA;P:$key;S:$ssid;"
            out.add(label to payload)
        }
        payloads = out
        loaded = true
    }
    SectionCard(tr("متن QR وای‌فای")) {
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        payloads.forEach { (label, payload) ->
            Text(tr(label), color = Muted, fontSize = 13.sp)
            Text(payload, fontSize = 14.sp)
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(payload)) }) {
                Text(tr("کپی متن QR"))
            }
            Spacer(Modifier.height(8.dp))
        }
        Text(
            tr("این متن را در هر برنامه‌ی ساخت QR بگذار تا کد اتصال وای‌فای ساخته شود؛ ") + tr("رمز وای‌فای داخلش هست، مراقب اشتراک‌گذاری‌اش باش."),
            color = Muted, fontSize = 13.sp
        )
    }
}

/** Daily Wi-Fi on/off schedule: cmd 503. */
@Composable
internal fun WifiScheduleCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "زمان‌بندی خاموش/روشن وای‌فای",
            cmd = 503,
            fields = listOf(
                sw("wifiSwitch", "زمان‌بندی فعال باشد"),
                nm("wifi_on_start_hour", "ساعت روشن شدن (۰ تا ۲۳)", "0"),
                nm("wifi_on_start_min", "دقیقه‌ی روشن شدن", "0"),
                nm("wifi_off_start_hour", "ساعت خاموش شدن (۰ تا ۲۳)", "0"),
                nm("wifi_off_start_min", "دقیقه‌ی خاموش شدن", "0")
            ),
            note = tr("هر روز در ساعت خاموش شدن وای‌فای قطع و در ساعت روشن شدن وصل می‌شود؛ ") + tr("اتصال کابلی (مثل PS5) تحت تأثیر نیست.")
        )
    )
}

/** NFC band select: cmd 376. */
@Composable
internal fun NfcCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "NFC مودم",
            cmd = 376,
            fields = listOf(
                sw("nfcEnable", "NFC فعال باشد"),
                ch(
                    "nfcSelect", "باند NFC",
                    "0" to "وای‌فای ۲٫۴ گیگاهرتز", "1" to "وای‌فای ۵ گیگاهرتز"
                ),
                ro("wifiOpen_2G", "وضعیت رادیوی ۲٫۴ (۱=روشن)"),
                ro("wifiOpen_5G", "وضعیت رادیوی ۵ (۱=روشن)")
            ),
            note = "باند انتخابی باید روشن باشد؛ اگر هر دو باند خاموش باشند NFC کار نمی‌کند."
        )
    )
}

// ---------------------------------------------------------- Device settings

/** Multi-VLAN: cmd 290, indexed fields vlanId0.. etc. */
@Composable
internal fun VlanCard(client: ModemClient) {
    DynamicIndexedCard(
        client = client, cmd = 290, title = "VLAN",
        note = tr("هشدار: VLAN اشتباه می‌تواند دسترسی به پنل و اینترنت را قطع کند و ") + tr("برگرداندنش ممکن است فقط با ریست کارخانه‌ای ممکن باشد. ") + tr("شناسه‌ی VLAN بین ۱۰ تا ۴۰۹۵ و یکتا باشد؛ زمان اجاره با پسوند h مثل 24h."),
        indexBase = 0, allowAddRemove = true,
        detectCount = { json ->
            var n = 0
            while (json?.has("vlanId$n") == true) n++
            n
        },
        fieldsFor = { i ->
            listOf(
                nm("vlanId$i", tr("VLAN %s — شناسه (۱۰ تا ۴۰۹۵)").format(i + 1)),
                tx("vlanIp$i", tr("VLAN %s — IP").format(i + 1)),
                tx("vlanNetMask$i", tr("VLAN %s — ماسک شبکه").format(i + 1)),
                sw("vlanDhcpServer$i", tr("VLAN %s — سرور DHCP").format(i + 1)),
                tx("vlanMainDns$i", tr("VLAN %s — DNS اصلی").format(i + 1)),
                tx("vlanViceDns$i", tr("VLAN %s — DNS دوم").format(i + 1)),
                tx("vlanIpBegin$i", tr("VLAN %s — شروع بازه‌ی IP").format(i + 1)),
                tx("vlanIpEnd$i", tr("VLAN %s — پایان بازه‌ی IP").format(i + 1)),
                tx("vlanExpireTime$i", tr("VLAN %s — زمان اجاره (مثل 24h)").format(i + 1), "24h"),
                ch(
                    "ipv6_mode$i", tr("VLAN %s — حالت IPv6").format(i + 1),
                    "0" to "Stateless", "1" to "Stateful", "2" to "SLAAC"
                ),
                tx("ipv6_startIp$i", tr("VLAN %s — شروع IPv6").format(i + 1)),
                tx("ipv6_endIp$i", tr("VLAN %s — پایان IPv6").format(i + 1)),
                tx("ipv6_main_dns$i", tr("VLAN %s — DNS اصلی IPv6").format(i + 1)),
                tx("ipv6_vice_dns$i", tr("VLAN %s — DNS دوم IPv6").format(i + 1)),
                tx("vlanbindPort$i", tr("VLAN %s — پورت‌های متصل (هگز، بیت ۰=LAN1)").format(i + 1))
            )
        },
        postExtraFor = { count, json ->
            val original = json?.optString("lanMark").orEmpty()
            val low = original.toIntOrNull(16)?.and(0xFFFF) ?: 0
            val mark = if (count == 0) low
            else (((1 shl count) - 1) shl 16) or low
            JSONObject().put("lanMark", mark.toString(16))
        }
    )
}

/** Static routes: cmd 164 rule list; `valid` bool rides along untouched. */
@Composable
internal fun RouteCard(client: ModemClient) {
    GenericRulesCard(
        client = client, cmd = 164, title = tr("مسیریابی دستی (Static Route)"),
        fields = listOf(
            RuleField("ifName", tr("رابط: WAN یا LAN"), "WAN"),
            RuleField("ip", tr("IP یا شبکه‌ی مقصد")),
            RuleField("netmask", tr("ماسک شبکه")),
            RuleField("gateway", tr("دروازه (Gateway)"))
        ),
        summary = { rule ->
            "${rule.optString("ifName")} ${rule.optString("ip")}/" +
                "${rule.optString("netmask")} ← ${rule.optString("gateway")}"
        },
        note = tr("هشدار: مسیر اشتباه می‌تواند اینترنت یا دسترسی به پنل را قطع کند. ") + tr("وضعیت معتبر/نامعتبر هر مسیر همان مقدار فعلی مودم حفظ می‌شود."),
        newRuleExtra = JSONObject().put("valid", true)
    )
}

/** Smart temperature control: cmd 372. */
@Composable
internal fun TemperatureCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "کنترل هوشمند دما",
            cmd = 372,
            fields = listOf(
                ch(
                    "warmSwitch", "حالت کنترل دما",
                    "0" to "خاموش", "1" to "همیشه روشن", "2" to "هوشمند با دمای هدف"
                ),
                nm("warmValue", "دمای هدف (۵۰ تا ۹۰ درجه)", "60")
            ),
            note = "دمای هدف فقط در حالت هوشمند اثر دارد؛ در حالت‌های دیگر پنل ۶۰ می‌فرستد."
        )
    )
}

/** Voice: cmd 295 basic, 294 advance, 297 VoIP advanced. */
@Composable
internal fun VoiceCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "صدا — پایه (VoLTE/SIP)",
            cmd = 295,
            fields = listOf(
                ch("voiceType", "نوع صدا", "0" to "VoLTE", "1" to "VoIP"),
                sw("voiceAutoSw", "انتخاب خودکار نوع صدا"),
                sw("volteSw", "VoLTE فعال باشد"),
                ch("pdpType", "نوع PDP برای VoLTE", *ipVersionOptions),
                tx("ims", "IMS"),
                sw("voipSw", "VoIP فعال باشد"),
                tx("authName", "نام احراز هویت SIP"),
                tx("phoneName", "نام تلفن"),
                tx("regAccount", "حساب ثبت SIP"),
                pw("regPassword", "رمز ثبت SIP"),
                tx("regAddress", "آدرس سرور ثبت"),
                nm("regPort", "پورت ثبت"),
                tx("regDomain", "دامنه‌ی ثبت"),
                nm("domainPort", "پورت دامنه"),
                sw("proxySw", "پروکسی SIP"),
                tx("proxyAddress", "آدرس پروکسی"),
                nm("proxyPort", "پورت پروکسی"),
                sw("altServerSw", "سرور جایگزین"),
                tx("altRegAddress", "آدرس ثبت جایگزین"),
                nm("altRegPort", "پورت ثبت جایگزین"),
                tx("altRegDomain", "دامنه‌ی جایگزین"),
                nm("altDomainPort", "پورت دامنه‌ی جایگزین"),
                tx("altProxyAddress", "آدرس پروکسی جایگزین"),
                nm("altProxyPort", "پورت پروکسی جایگزین"),
                ro("voipRegStatus", "وضعیت ثبت VoIP"),
                ro("voipAuthStatus", "وضعیت احراز VoIP"),
                ro("volteRegStatus", "وضعیت ثبت VoLTE")
            ),
            note = tr("اگر تلفن ثابت به مودم وصل نیست این بخش را دست نزن؛ ") + tr("تنظیم اشتباه تماس صوتی را قطع می‌کند.")
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "صدا — پیشرفته",
            cmd = 294,
            fields = listOf(
                sw("digtiSw", "قانون شماره‌گیری فعال باشد"),
                tx("digitRules", "قانون‌های شماره‌گیری"),
                ch(
                    "slicTxGain", "بهره‌ی ارسال صدا",
                    "2" to "بیشترین", "1" to "زیاد", "0" to "معمولی",
                    "-1" to "کم", "-2" to "کمترین"
                ),
                ch(
                    "slicRxGain", "بهره‌ی دریافت صدا",
                    "2" to "بیشترین", "1" to "زیاد", "0" to "معمولی",
                    "-1" to "کم", "-2" to "کمترین"
                ),
                nm("dialDelay", "تأخیر شماره‌گیری (ثانیه، ۳ تا ۱۰)"),
                sw("polaritySw", "وارونگی قطبیت"),
                tx("hotLine", "شماره‌ی خط مستقیم (Hot Line)")
            )
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "VoIP — پیشرفته",
            cmd = 297,
            fields = listOf(
                ch(
                    "parckLabel", "PRACK",
                    "0" to "خاموش", "1" to "پشتیبانی", "2" to "الزامی"
                ),
                sw("srvSw", "SRV"),
                sw("sessionTimerSw", "تایمر جلسه"),
                sw("hashSw", "Hash"),
                sw("udpInfoSw", "اطلاعات UDP"),
                sw("routeInfoSw", "اطلاعات مسیر"),
                sw("noReinviteSw", "بدون Re-INVITE"),
                sw("authHeaderSw", "هدر احراز هویت"),
                sw("removeHeaderSw", "حذف هدر"),
                sw("rtpSw", "RTP"),
                sw("sdpSw", "SDP"),
                nm("rtpPortStart", "شروع بازه‌ی پورت RTP"),
                nm("rtpPortEnd", "پایان بازه‌ی پورت RTP"),
                nm("altRtpPortStart", "شروع RTP جایگزین"),
                nm("altRtpPortEnd", "پایان RTP جایگزین"),
                ch(
                    "dtmfMode", "حالت DTMF",
                    "1" to "RFC2833", "0" to "PCM", "2" to "SIP Info", "9" to "هیچ‌کدام"
                ),
                nm("sipTos", "TOS سیگنالینگ SIP (۰ تا ۲۵۵)"),
                nm("rtpTos", "TOS صدا RTP (۰ تا ۲۵۵)"),
                nm("expireDuration", "مدت انقضا (۱۸۰ تا ۶۵۵۳۵)"),
                nm("sessionDuration", "مدت جلسه (۱۰۰ تا ۳۶۰۰)"),
                nm("minSe", "حداقل SE (۹۰ تا ۱۸۰۰)"),
                ch(
                    "firstCompression", "کدک اول",
                    "1" to "G.711 A-law", "0" to "G.711 Mu-law", "2" to "G.729"
                ),
                ch(
                    "secondCompression", "کدک دوم",
                    "1" to "G.711 A-law", "0" to "G.711 Mu-law", "2" to "G.729"
                ),
                ch(
                    "thridCompression", "کدک سوم",
                    "1" to "G.711 A-law", "0" to "G.711 Mu-law", "2" to "G.729"
                ),
                sw("cancellationSw", "حذف پژواک"),
                sw("vadSw", "تشخیص سکوت (VAD)")
            ),
            note = "سه کدک باید با هم فرق داشته باشند."
        )
    )
}

/** TR-069 remote management: cmd 212. */
@Composable
internal fun Tr069Card(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "مدیریت از راه دور TR-069",
            cmd = 212,
            fields = listOf(
                sw("enabled", "TR-069 فعال باشد"),
                tx("url", "آدرس سرور ACS"),
                sw("noticeEnabled", "اطلاع‌رسانی دوره‌ای"),
                nm("noticeInterval", "فاصله‌ی اطلاع‌رسانی (ثانیه)"),
                sw("acsAuthEnabled", "احراز هویت ACS"),
                tx("userName", "نام کاربری ACS"),
                pw("passwd", "رمز ACS"),
                sw("cpeAuthEnabled", "احراز هویت اتصال برگشتی"),
                tx("linkUserName", "نام کاربری اتصال"),
                pw("linkPasswd", "رمز اتصال"),
                nm("connectionRequestPort", "پورت درخواست اتصال"),
                ro("tr069_connect_status", "وضعیت اتصال (۱۰۰=متصل)"),
                ro("tr069_auth_type", "نوع احراز هویت")
            ),
            note = tr("این بخش برای اپراتور است؛ فعال‌کردنش به سرور ناشناس یعنی ") + tr("دسترسی از راه دور به مودم تو.")
        )
    )
}

/** TR-369 (USP) remote management: cmd 482. */
@Composable
internal fun Tr369Card(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "مدیریت از راه دور TR-369",
            cmd = 482,
            fields = listOf(
                sw("enabled", "TR-369 فعال باشد"),
                ch(
                    "mtp", "پروتکل انتقال",
                    "MQTT" to "MQTT", "CoAP" to "CoAP",
                    "STOMP" to "STOMP", "WebSocket" to "WebSocket"
                ),
                tx("url", "آدرس سرور"),
                nm("port", "پورت"),
                ch(
                    "version", "نسخه",
                    "3.1" to "3.1", "3.1.1" to "3.1.1", "5.0" to "5.0"
                ),
                tx("loginName", "نام کاربری"),
                pw("loginPsw", "رمز"),
                ch(
                    "transProto", "پروتکل اتصال",
                    "TCP/IP" to "TCP/IP", "TLS" to "TLS",
                    "WebSocket" to "WebSocket", "WebSocketTLS" to "WebSocket TLS"
                ),
                tx("endPointID", "شناسه‌ی نقطه‌ی پایانی"),
                tx("subscriTopic", "موضوع اشتراک (Subscribe)"),
                ch(
                    "subscriTopicFormat", "قالب موضوع اشتراک",
                    "TOPIC" to "TOPIC", "TOPIC-SN" to "TOPIC-SN"
                ),
                tx("publishTopic", "موضوع انتشار (Publish)"),
                ch(
                    "publishTopicFormat", "قالب موضوع انتشار",
                    "TOPIC" to "TOPIC", "TOPIC-SN" to "TOPIC-SN"
                )
            ),
            note = "این بخش برای اپراتور است؛ به سرور ناشناس وصلش نکن."
        )
    )
}

/** Exclusive/captive portal: cmd 468. */
@Composable
internal fun PortalCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "پورتال اختصاصی (Captive Portal)",
            cmd = 468,
            fields = listOf(
                sw("protalSw", "پورتال فعال باشد"),
                nm("heartTime", "فاصله‌ی ضربان (ثانیه، ۶۰ تا ۳۶۰۰)"),
                nm("portalPort", "پورت پورتال"),
                tx("serverHostname", "نام میزبان سرور"),
                nm("serverHttpPort", "پورت HTTP سرور"),
                nm("serverSslPort", "پورت SSL سرور"),
                tx("fragmentLogin", "بخش ورود (Login)"),
                tx("fragmentPortal", "بخش پورتال"),
                tx("fragmentPing", "بخش Ping"),
                tx("fragmentAuth", "بخش احراز هویت"),
                tx("fragmentPath", "مسیر"),
                tx("whiteList", "لیست سفید (با ; جدا کن)")
            ),
            note = tr("هشدار: پورتال اشتباه می‌تواند اینترنت همه‌ی دستگاه‌ها را ") + tr("پشت صفحه‌ی ورود گیر بیندازد.")
        )
    )
}

/** Auto sleep: cmd 371. */
@Composable
internal fun AutoSleepCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "خواب خودکار مودم",
            cmd = 371,
            fields = listOf(
                ch(
                    "sleepTime", "خواب بعد از بی‌کاری",
                    "5" to "۵ دقیقه", "10" to "۱۰ دقیقه", "30" to "۳۰ دقیقه",
                    "60" to "۱ ساعت", "120" to "۲ ساعت", "0" to "هرگز"
                )
            ),
            note = "خواب مودم ممکن است اتصال بازی و دانلود را قطع کند."
        )
    )
}

/** SNMP: cmd 344. */
@Composable
internal fun SnmpCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "SNMP",
            cmd = 344,
            fields = listOf(
                sw("enable", "SNMP فعال باشد"),
                nm("port", "پورت"),
                tx("readCommunity", "Community خواندن"),
                tx("writeCommunity", "Community نوشتن"),
                tx("trapIp", "IP مقصد Trap"),
                nm("trapPort", "پورت Trap"),
                tx("authUsername", "نام کاربری احراز هویت"),
                ch(
                    "authType", "نوع احراز هویت",
                    "None" to "هیچ‌کدام", "MD5" to "MD5", "SHA" to "SHA",
                    "SHA-224" to "SHA-224", "SHA-256" to "SHA-256",
                    "SHA-384" to "SHA-384", "SHA-512" to "SHA-512"
                ),
                pw("authPass", "رمز احراز هویت"),
                ch(
                    "privType", "نوع رمزنگاری",
                    "None" to "هیچ‌کدام", "DES" to "DES", "AES-128" to "AES-128",
                    "AES-192" to "AES-192", "AES-256" to "AES-256"
                ),
                pw("privPass", "رمز رمزنگاری")
            ),
            note = tr("SNMP بدون رمز قوی یعنی اطلاعات مودم برای شبکه‌ی محلی خواناست؛ ") + tr("اگر لازمش نداری خاموش بماند.")
        )
    )
}

/** Exchange/platform integrations: cmds 257/271/339/252/299. */
@Composable
internal fun ExchangeCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "پلتفرم DM",
            cmd = 257,
            fields = listOf(sw("dm", "DM فعال باشد"))
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "پلتفرم Telecom DM",
            cmd = 271,
            fields = listOf(
                tx("receiveAdd", "آدرس دریافت"),
                tx("simCenterAdd", "آدرس مرکز پیامک")
            )
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "پلتفرم LinkDM",
            cmd = 339,
            fields = listOf(
                sw("dmp", "LinkDM فعال باشد"),
                nm("interval", "فاصله‌ی گزارش (ثانیه، ۳۰ تا ۸۶۴۰۰)")
            )
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "پلتفرم OneNET",
            cmd = 252,
            fields = listOf(sw("onenet", "OneNET فعال باشد"))
        )
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "MQTT",
            cmd = 299,
            fields = listOf(
                sw("mqttSw", "MQTT فعال باشد"),
                tx("mqttIp", "IP سرور MQTT"),
                nm("mqttPort", "پورت MQTT"),
                tx("mqttUsername", "نام کاربری MQTT"),
                pw("mqttPassword", "رمز MQTT")
            ),
            note = tr("این پلتفرم‌ها برای مدیریت سازمانی/اپراتوری‌اند؛ ") + tr("به سرور ناشناس وصلشان نکن.")
        )
    )
}

/** IP passthrough: cmd 251 single + cmd 458 multi (indexed). */
@Composable
internal fun IpPassthroughCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "IP Passthrough",
            cmd = 251,
            fields = listOf(
                sw("ipPassSwitch", "IP Passthrough فعال باشد"),
                ch(
                    "mode", "حالت",
                    "0" to "استاندارد (با مک‌آدرس)", "1" to "سازگاری"
                ),
                tx("mac", "مک‌آدرس دستگاه مقصد"),
                ro("curMode", "حالت فعلی شبکه"),
                ro("networkMode", "حالت شبکه‌ی مودم")
            ),
            note = tr("هشدار: در این حالت IP عمومی مستقیم به یک دستگاه می‌رسد و ") + tr("بقیه‌ی دستگاه‌ها و پنل ممکن است از دسترس خارج شوند. ") + tr("فقط وقتی روشنش کن که روتر دومی پشت مودم داری.")
        )
    )
    DynamicIndexedCard(
        client = client, cmd = 458, title = "IP Passthrough چندگانه",
        note = "هشدار: مثل حالت تکی، اشتباه در این بخش دسترسی به پنل را قطع می‌کند.",
        indexBase = 1, allowAddRemove = false,
        detectCount = { it?.optString("multiPassNum")?.toIntOrNull() ?: 0 },
        fieldsFor = { i ->
            listOf(
                sw("ipPassFlag$i", tr("مسیر %s فعال باشد").format(i)),
                ch(
                    "mode$i", tr("مسیر %s — حالت").format(i),
                    "0" to "استاندارد (با مک‌آدرس)", "1" to "سازگاری"
                ),
                tx("ipPassMac$i", tr("مسیر %s — مک‌آدرس مقصد").format(i))
            )
        }
    )
}

/** DDNS: cmd 221. */
@Composable
internal fun DdnsCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "DDNS (دامنه‌ی پویا)",
            cmd = 221,
            fields = listOf(
                sw("enable", "DDNS فعال باشد"),
                ch(
                    "service", "سرویس DDNS",
                    "no-ip" to "No-IP", "changeip" to "ChangeIP",
                    "dyndns" to "DynDNS", "duckdns" to "DuckDNS"
                ),
                tx("username", "نام کاربری سرویس"),
                pw("password", "رمز یا توکن سرویس"),
                tx("hostname", "نام دامنه"),
                ro("status", "وضعیت اتصال")
            ),
            note = tr("با CGNAT اپراتور، DDNS به‌تنهایی دسترسی از اینترنت نمی‌سازد؛ ") + tr("IP ثبت‌شده همان IP پشت NAT است.")
        )
    )
}

/** SIP ALG: cmd 426. */
@Composable
internal fun AlgCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "SIP ALG",
            cmd = 426,
            fields = listOf(
                sw("sipSwich", "SIP ALG فعال باشد"),
                nm("sipPort", "پورت SIP"),
                nm("sipStartPort", "شروع بازه‌ی پورت"),
                nm("sipEndPort", "پایان بازه‌ی پورت")
            ),
            note = "اگر تماس اینترنتی (VoIP) مشکل دارد، خاموش‌کردن ALG گاهی کمک می‌کند."
        )
    )
}

/** ARP aging: GET cmd 258 field `buffer`, POST field `value`. */
@Composable
internal fun ArpAgingCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) { client.getCmd(258, tr("زمان ماندگاری ARP")) }
        value = result.json?.optString("buffer").orEmpty()
        loaded = true
        if (!result.ok) {
            status = result.error
            statusError = true
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("زمان ماندگاری ARP")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        OutlinedTextField(
            value = value, onValueChange = { value = it },
            label = { Text(tr("زمان (ثانیه، ۵ تا ۸۶۴۰۰)")) }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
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
            title = tr("ذخیره‌ی زمان ARP؟"),
            text = tr("این تنظیم روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            258, tr("زمان ماندگاری ARP"),
                            JSONObject().put("value", value.trim())
                        )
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
}

/** Multi-WAN: cmd 496, indexed fields with _{i} suffix. */
@Composable
internal fun MultiWanCard(client: ModemClient) {
    DynamicIndexedCard(
        client = client, cmd = 496, title = "چند WAN (Multi-WAN)",
        note = tr("هشدار: تغییر WAN اشتباه اینترنت و دسترسی به پنل را قطع می‌کند. ") + tr("فقط وقتی دست بزن که اتصال دوم واقعی داری."),
        indexBase = 1, allowAddRemove = false,
        detectCount = { it?.optString("multiWanNum")?.toIntOrNull() ?: 0 },
        fieldsFor = { i ->
            listOf(
                sw("wan_sw_$i", tr("WAN %s فعال باشد").format(i)),
                nm("vlan_id_$i", tr("WAN %s — شناسه‌ی VLAN").format(i)),
                ch("ipversion_$i", tr("WAN %s — نسخه‌ی IP").format(i), *ipVersionOptions),
                nm("mtu_$i", tr("WAN %s — MTU").format(i)),
                ch(
                    "ipmode_$i", tr("WAN %s — حالت IP").format(i),
                    "dhcp" to "خودکار (DHCP)", "static" to "ثابت", "linkPPP" to "PPPoE"
                ),
                sw("nat_sw_$i", tr("WAN %s — NAT").format(i)),
                tx("ipaddr4_$i", tr("WAN %s — IP ثابت").format(i)),
                tx("submask4_$i", tr("WAN %s — ماسک شبکه").format(i)),
                tx("gateway4_$i", tr("WAN %s — دروازه").format(i)),
                tx("first_dns_$i", tr("WAN %s — DNS اصلی").format(i)),
                tx("sec_dns_$i", tr("WAN %s — DNS دوم").format(i)),
                tx("ipmode_v6_$i", tr("WAN %s — حالت IPv6 (کد فریمور)").format(i)),
                tx("ipaddr6_$i", tr("WAN %s — IPv6 ثابت").format(i)),
                nm("ipv6_len_$i", tr("WAN %s — طول پیشوند IPv6").format(i)),
                tx("gateway6_$i", tr("WAN %s — دروازه‌ی IPv6").format(i)),
                tx("first_dns6_$i", tr("WAN %s — DNS اصلی IPv6").format(i)),
                tx("sec_dns6_$i", tr("WAN %s — DNS دوم IPv6").format(i)),
                tx("username_$i", tr("WAN %s — نام کاربری PPPoE").format(i)),
                pw("passwd_$i", tr("WAN %s — رمز PPPoE").format(i)),
                tx("mac_clone_$i", tr("WAN %s — مک‌آدرس کلون").format(i))
            )
        }
    )
}

/** Network-mode / WAN switching: info cmds 277/302/285 + main forms. High risk. */
@Composable
internal fun NetChangeCard(client: ModemClient) {
    InfoCard(
        client, 277, tr("حالت شبکه — وضعیت فعلی"),
        note = tr("هشدار: این بخش تعیین می‌کند اینترنت از سیم‌کارت، کابل، وای‌فای یا ") + tr("حالت پل (Bridge) بیاید. انتخاب اشتباه اینترنت و پنل را قطع می‌کند و ") + tr("ممکن است مودم ری‌استارت شود.")
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "حالت شبکه — انتخاب منبع اینترنت",
            cmd = 277,
            fields = listOf(
                ch(
                    "networkMode", "منبع اینترنت",
                    "1" to "سیم‌کارت (موبایل)", "2" to "کابل (Wired WAN)",
                    "3" to "وای‌فای ۲٫۴ (دریافت‌کننده)", "4" to "وای‌فای ۵ (دریافت‌کننده)",
                    "5" to "ترکیبی", "7" to "پل موبایل (Bridge)"
                ),
                tx("priorityStrategy", "راهبرد اولویت (همان مقدار فعلی پنل)"),
                ro("apnNum", "تعداد APN"),
                ro("wanNum", "تعداد WAN")
            ),
            note = tr("هشدار جدی: فقط اگر دقیقاً می‌دانی چه می‌کنی ذخیره کن؛ ") + tr("برگرداندن حالت اشتباه ممکن است نیاز به ریست کارخانه‌ای داشته باشد.")
        )
    )
    InfoCard(client, 302, tr("اینترنت کابلی — وضعیت فعلی"))
    GenericFormCard(
        client,
        FormSpec(
            title = "اینترنت کابلی (Broadband)",
            cmd = 302,
            fields = listOf(
                sw("NatEnable", "NAT فعال باشد"),
                ch("IpVersion", "نسخه‌ی IP", *ipVersionOptions),
                ch(
                    "IpMode", "حالت IP",
                    "dhcp" to "خودکار (DHCP)", "static" to "ثابت", "linkPPP" to "PPPoE"
                ),
                nm("MTU", "MTU"),
                nm("MRU", "MRU"),
                tx("IpAddr4", "IP ثابت"),
                tx("Submask4", "ماسک شبکه"),
                tx("Gateway4", "دروازه"),
                tx("FirstDns4", "DNS اصلی"),
                tx("SecDns4", "DNS دوم"),
                tx("UserName", "نام کاربری PPPoE"),
                pw("PassWd", "رمز PPPoE"),
                tx("MacClone", "مک‌آدرس کلون"),
                nm("vlanId", "شناسه‌ی VLAN"),
                tx("Dhcpv6Mode", "حالت DHCPv6 (کد فریمور)"),
                tx("IpAddr6", "IPv6 ثابت"),
                nm("IpAddr6Len", "طول پیشوند IPv6"),
                tx("Gateway6", "دروازه‌ی IPv6"),
                tx("FirstDns6", "DNS اصلی IPv6"),
                tx("SecDns6", "DNS دوم IPv6")
            ),
            note = tr("این فرم برای وقتی است که اینترنت از کابل/روتر دیگری می‌آید، ") + tr("نه از سیم‌کارت.")
        )
    )
    InfoCard(
        client, 285, tr("وای‌فای به‌عنوان اینترنت — وضعیت"),
        getExtra = JSONObject().put("subcmd", "0"),
        note = "نام شبکه‌ای که مودم به آن وصل می‌شود تا اینترنت بگیرد."
    )
}

/** GRE tunnel: cmd 260. */
@Composable
internal fun GreCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "تونل GRE",
            cmd = 260,
            fields = listOf(
                sw("greSwitch", "تونل GRE فعال باشد"),
                tx("url", "آدرس سرور GRE"),
                tx("peerIpValue", "IP طرف مقابل"),
                tx("greIpValue", "IP داخل تونل")
            ),
            note = tr("هشدار: تونل اشتباه ترافیک را به مقصد نامعلوم می‌فرستد یا ") + tr("اینترنت را قطع می‌کند؛ هم‌زمان با VPNهای دیگر روشنش نکن.")
        )
    )
}

/** L2TPv3 tunnels: cmd 279 rule list + master switch. */
@Composable
internal fun L2tpv3Card(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "L2TPv3 — کلید اصلی",
            cmd = 279,
            fields = listOf(sw("l2tpv3Switch", "L2TPv3 فعال باشد")),
            note = "هشدار: تونل لایه‌ی دو اشتباه شبکه‌ی خانه را به شبکه‌ی دیگری وصل می‌کند."
        )
    )
    GenericRulesCard(
        client = client, cmd = 279, title = tr("L2TPv3 — تونل‌ها"),
        fields = listOf(
            RuleField("name", tr("نام تونل")),
            RuleField("localIP", tr("IP محلی")),
            RuleField("peerIP", tr("IP طرف مقابل")),
            RuleField("tunnelID", tr("شناسه‌ی تونل")),
            RuleField("peertunnelID", tr("شناسه‌ی تونل طرف مقابل")),
            RuleField("sessionID", tr("شناسه‌ی جلسه")),
            RuleField("peersessionID", tr("شناسه‌ی جلسه‌ی طرف مقابل")),
            RuleField("state", tr("وضعیت (همان مقدار پنل)"))
        ),
        summary = { rule ->
            "${rule.optString("name")} ${rule.optString("localIP")} ←→ " +
                rule.optString("peerIP")
        },
        note = tr("بعد از اعمال تونل‌ها، کلید اصلی بالا را هم ذخیره کن.")
    )
}

/** VXLAN tunnel: cmd 332. */
@Composable
internal fun VxlanCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "تونل VXLAN",
            cmd = 332,
            fields = listOf(
                sw("vxlanSwitch", "VXLAN فعال باشد"),
                tx("tunnelName", "نام تونل"),
                nm("vni", "VNI (۰ تا ۱۶۷۷۷۲۱۵)"),
                nm("dstport", "پورت مقصد"),
                tx("remoteIP", "IP طرف مقابل")
            ),
            note = tr("هشدار: VXLAN اشتباه شبکه‌ی خانه را به شبکه‌ی دیگری وصل می‌کند؛ ") + tr("هم‌زمان با VPNهای دیگر روشنش نکن.")
        )
    )
}

/** 5G network slice: cmd 254. */
@Composable
internal fun SliceCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "برش شبکه‌ی 5G (Slice)",
            cmd = 254,
            fields = listOf(
                sw("slice_sw", "برش شبکه فعال باشد"),
                tx("slice_dnn", "DNN"),
                tx("slice_appid", "شناسه‌ی برنامه (App ID)"),
                tx("slice_fqdn", "FQDN"),
                tx("ip", "IP"),
                nm("port", "پورت"),
                nm("proid", "شناسه‌ی پروتکل (۰ تا ۲۵۵)")
            ),
            note = tr("این قابلیت به پشتیبانی اپراتور نیاز دارد و روی سیم‌کارت معمولی ") + tr("معمولاً اثری ندارد؛ دست‌کم یکی از DNN یا App ID یا FQDN لازم است.")
        )
    )
}

/** eSIM: cmd 247 info, 249 reset, 250 download, 261 server URL. */
@Composable
internal fun EsimCard(client: ModemClient) {
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) { client.getCmd(247, tr("اطلاعات eSIM")) }
        info = result.json
        loaded = true
    }
    SectionCard(tr("اطلاعات eSIM")) {
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else {
            val json = info
            KeyValueRow(tr("وضعیت eSIM"), json?.optString("esim_status").orEmpty().ifEmpty { "-" })
            KeyValueRow(tr("سازنده"), json?.optString("vendor").orEmpty().ifEmpty { "-" })
            KeyValueRow(
                tr("نسخه‌ی SDK"),
                json?.optString("esim_sdk_version").orEmpty().ifEmpty { "-" }
            )
            val iccid = json?.optString("iccid").orEmpty()
            KeyValueRow(
                "ICCID",
                if (iccid.length > 6) iccid.take(4) + "…" + iccid.takeLast(2) else "-"
            )
        }
        Text(
            tr("اگر سیم‌کارت فیزیکی استفاده می‌کنی، این بخش را دست نزن."),
            color = Muted, fontSize = 13.sp
        )
    }
    ActionCard(
        title = "دانلود پروفایل eSIM",
        note = "پروفایل eSIM از سرور دانلود و نصب می‌شود؛ ممکن است اتصال فعلی قطع شود.",
        buttonLabel = "دانلود و نصب eSIM",
        danger = true
    ) {
        val result = withContext(Dispatchers.IO) { client.postCmd(250, tr("دانلود eSIM"), JSONObject()) }
        val ok = result.json?.optString("flag") == "1" &&
            result.json?.optString("isSuccess") == "0"
        ok to if (ok) tr("eSIM نصب شد.")
        else result.error ?: tr("دانلود eSIM ناموفق بود؛ کد خطا: %s")
            .format(result.json?.optString("isSuccess").orEmpty())
    }
    ActionCard(
        title = "بازنشانی eSIM",
        note = "هشدار: پروفایل eSIM پاک می‌شود و برگشت‌پذیر نیست.",
        buttonLabel = "بازنشانی eSIM",
        danger = true
    ) {
        val result = withContext(Dispatchers.IO) { client.postCmd(249, tr("بازنشانی eSIM"), JSONObject()) }
        val ok = result.json?.optString("flag") == "1" &&
            result.json?.optString("isSuccess") == "0"
        ok to if (ok) tr("eSIM بازنشانی شد.")
        else result.error ?: tr("بازنشانی eSIM ناموفق بود")
    }
    GenericFormCard(
        client,
        FormSpec(
            title = "سرور eSIM",
            cmd = 261,
            fields = listOf(tx("esimUrl", "آدرس سرور eSIM")),
            note = "فقط آدرس رسمی اپراتور/سازنده را وارد کن."
        )
    )
}

/** SIM network unlock (NCK): cmd 340. */
@Composable
internal fun SimUnlockCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "آنلاک سیم‌کارت (NCK)",
            cmd = 340,
            fields = listOf(
                ro("remainCount", "تعداد تلاش باقی‌مانده"),
                ro("functionSwitch", "وضعیت قابلیت (۰=خاموش)"),
                tx("unlock_nck_code", "کد آنلاک NCK")
            ),
            note = tr("هشدار: کد اشتباه از تلاش‌های باقی‌مانده کم می‌کند و ممکن است ") + tr("مودم برای همیشه روی اپراتور قفل شود. فقط کد رسمی را وارد کن.")
        )
    )
}

/** MESH: cmd 314 switch/pairing + cmd 315 topology info. */
@Composable
internal fun MeshCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "MESH (شبکه‌ی مش)",
            cmd = 314,
            fields = listOf(
                sw("mesh_switch", "MESH فعال باشد"),
                ro("mesh_role", "نقش فعلی"),
                ro("curMode", "حالت فعلی (۱=کنترلر، ۲=عامل)")
            ),
            note = tr("هشدار: روشن/خاموش‌کردن MESH وای‌فای را از نو راه می‌اندازد و ") + tr("ممکن است مودم ری‌استارت شود؛ تنظیمات وای‌فای هم ممکن است عوض شود."),
            postExtra = JSONObject().put("networking", "0")
        )
    )
    ActionCard(
        title = "جفت‌سازی MESH",
        note = "شروع جفت‌سازی با دستگاه مش دوم؛ اول MESH بالا باید روشن و ذخیره شده باشد.",
        buttonLabel = "شروع جفت‌سازی",
        danger = true
    ) {
        val result = withContext(Dispatchers.IO) {
            client.postCmd(
                314, tr("جفت‌سازی MESH"),
                JSONObject().put("mesh_switch", "1").put("networking", "1")
            )
        }
        result.ok to if (result.ok) tr("جفت‌سازی شروع شد؛ دستگاه دوم را نزدیک مودم روشن کن.")
        else result.error ?: tr("جفت‌سازی ناموفق بود")
    }
    InfoCard(
        client, 315, tr("نقشه‌ی شبکه‌ی MESH"),
        note = "داده‌ی خام توپولوژی از مودم؛ اگر MESH خاموش باشد ممکن است خالی باشد."
    )
}

/** Intelligent antenna: cmd 363; likely unsupported on X28. */
@Composable
internal fun AntennaCard(client: ModemClient) {
    InfoCard(
        client, 363, tr("آنتن هوشمند — وضعیت"),
        note = tr("این قابلیت در پنل برای مدل‌های X25/X12 است و روی X28 Pro ") + tr("به احتمال زیاد پشتیبانی نمی‌شود؛ وضعیت بالا فقط خواندنی است.")
    )
    GenericFormCard(
        client,
        FormSpec(
            title = "آنتن هوشمند — جهت دستی",
            cmd = 363,
            fields = listOf(
                tx("mamualDirection", "جهت آنتن (auto/front/back/all)")
            ),
            note = "اگر مودم این را پشتیبانی نکند، ذخیره یا بی‌اثر است یا خطا می‌دهد.",
            postExtra = JSONObject().put("subcmd", 2)
        )
    )
}

/** WAN link detection: cmd 336. */
@Composable
internal fun WanLinkDetectCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "تشخیص قطع اینترنت (WAN Link Detect)",
            cmd = 336,
            fields = listOf(
                sw("wanLinkDetectSwitch", "تشخیص قطع فعال باشد"),
                nm("wanLinkDetectCheckTime", "فاصله‌ی بررسی (ثانیه، ۱ تا ۱۸۰۰)"),
                ch(
                    "checkWanLinkDetectMode", "روش بررسی",
                    "0" to "خودکار", "3" to "DNS", "2" to "NTP"
                ),
                tx("wanLinkDetectIP1", "IP بررسی ۱"),
                tx("wanLinkDetectIP2", "IP بررسی ۲"),
                tx("wanLinkDetectIP3", "IP بررسی ۳"),
                ch(
                    "LinkDetectAction", "اقدام هنگام قطع",
                    "0" to "فقط بررسی", "1" to "ری‌استارت مودم"
                ),
                nm("reboot_wait_time", "انتظار پیش از ری‌استارت (دقیقه، ۳ تا ۳۰)"),
                sw("dnsv4_server_sw", "سرور DNS IPv4 دستی"),
                tx("dnsv4_server1", "DNS IPv4 اول"),
                tx("dnsv4_server2", "DNS IPv4 دوم"),
                tx("dnsv4_server3", "DNS IPv4 سوم"),
                sw("dnsv6_server_sw", "سرور DNS IPv6 دستی"),
                tx("dnsv6_server1", "DNS IPv6 اول"),
                tx("dnsv6_server2", "DNS IPv6 دوم"),
                tx("dnsv6_server3", "DNS IPv6 سوم"),
                ro("wan_mode", "حالت WAN فعلی")
            ),
            note = tr("اگر اقدام را روی ری‌استارت بگذاری، قطع موقت اینترنت اپراتور ") + tr("مودم را خودکار ری‌استارت می‌کند.")
        )
    )
}

/** NR RSRP threshold: cmd 293. */
@Composable
internal fun NrThresholdCard(client: ModemClient) {
    GenericFormCard(
        client,
        FormSpec(
            title = "آستانه‌ی سیگنال 5G (NR RSRP)",
            cmd = 293,
            fields = listOf(
                nm("rsrpThreshold", "آستانه (۰=خاموش، ‎-۱۳۰ تا ‎-۵۰)", "0")
            ),
            note = "پایین‌تر از این آستانه مودم ممکن است از 5G به 4G برگردد."
        )
    )
}
