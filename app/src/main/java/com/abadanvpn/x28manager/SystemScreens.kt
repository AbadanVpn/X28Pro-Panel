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

private fun isBadMacAddress(mac: String): Boolean {
    val normalized = Validators.normalizeMac(mac)
    if (normalized == "FF:FF:FF:FF:FF:FF" ||
        normalized == "00:00:00:00:00:00"
    ) return true
    val firstOctet = normalized.substringBefore(":").toIntOrNull(16)
        ?: return true
    return firstOctet % 2 == 1 // multicast bit
}

/** Canonical form of one generic-rule field for validation + payload. */
private fun normalizeRuleValue(key: String, value: String): String =
    when (key) {
        "mac" -> Validators.normalizeMac(value)
        "protocol" -> when (value.trim().uppercase()) {
            "ALL" -> "All"
            else -> value.trim().uppercase()
        }
        "ip", "destIp" -> Validators.normalizeDigits(value).trim()
            .let { if (it.contains(':')) it.lowercase() else it }
        "srcPort", "destPort", "maxSpeed",
        "startTime", "endTime" ->
            Validators.normalizeDigits(value).trim()
        "scheduleDays" -> Validators.normalizeDigits(value)
            .replace('،', ',').replace(" ", "")
        "url" -> value.trim().lowercase()
        else -> value.trim()
    }

private fun normalizedRule(
    rule: JSONObject,
    fields: List<RuleField>
): JSONObject {
    val copy = JSONObject(rule.toString())
    fields.forEach { field ->
        copy.put(
            field.key,
            normalizeRuleValue(field.key, rule.optString(field.key))
        )
    }
    return copy
}

/** enableLink as a Boolean (bool / "true" / 1 forms), null if absent. */
internal fun enableLinkValue(rule: JSONObject): Boolean? =
    when (val raw = rule.opt("enableLink")) {
        is Boolean -> raw
        is Number -> raw.toInt() == 1
        is String -> when (raw.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        else -> null
    }

/** Persian accept/reject label for enableLink, null when absent. */
internal fun ruleActionLabel(rule: JSONObject): String? =
    when (enableLinkValue(rule)) {
        true -> "پذیرش"
        false -> "رد"
        null -> null
    }

/**
 * Duplicate identity of a generic rule: the editable fields plus
 * ippro and enableLink, so an IPv4 and an IPv6 rule (or an accept
 * and a reject rule) with the same field values are not duplicates.
 * [duplicateFields], when given, is the whole key instead (MAC
 * filter: the MAC alone, remark/ippro/enableLink ignored, like the
 * panel).
 */
internal fun genericRuleDuplicateKey(
    rule: JSONObject,
    fields: List<RuleField>,
    duplicateFields: List<String>? = null
): String {
    if (duplicateFields != null) {
        return duplicateFields.joinToString("|") { key ->
            normalizeRuleValue(key, rule.optString(key))
        }
    }
    val parts = fields.map { rule.optString(it.key) } +
        rule.optString("ippro").trim().uppercase() +
        when (enableLinkValue(rule)) {
            true -> "1"
            false -> "0"
            null -> ""
        }
    return parts.joinToString("|")
}

/** 16 bytes of an IPv6 address, or null when malformed. */
internal fun ipv6ToBytes(value: String): ByteArray? {
    val text = Validators.normalizeDigits(value).trim().lowercase()
    if (text.isEmpty() || text.contains('%')) return null
    val halves = text.split("::")
    if (halves.size > 2) return null
    fun groups(part: String): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val out = mutableListOf<Int>()
        val pieces = part.split(":")
        for ((index, piece) in pieces.withIndex()) {
            if (piece.contains('.')) {
                // Embedded IPv4 tail counts as two groups, last only.
                if (index != pieces.lastIndex) return null
                val v4 = Validators.ipv4ToLong(piece) ?: return null
                out.add((v4 shr 16).toInt())
                out.add((v4 and 0xFFFF).toInt())
            } else {
                if (piece.length !in 1..4 ||
                    !piece.all { it in '0'..'9' || it in 'a'..'f' }
                ) return null
                out.add(piece.toInt(16))
            }
        }
        return out
    }
    val head = groups(halves[0]) ?: return null
    val tail = if (halves.size == 2) groups(halves[1]) ?: return null
    else emptyList()
    val all = when {
        halves.size == 1 -> if (head.size == 8) head else return null
        head.size + tail.size > 7 -> return null
        else -> head + List(8 - head.size - tail.size) { 0 } + tail
    }
    val bytes = ByteArray(16)
    all.forEachIndexed { i, group ->
        bytes[i * 2] = (group shr 8).toByte()
        bytes[i * 2 + 1] = group.toByte()
    }
    return bytes
}

internal fun isValidIpv6(value: String): Boolean =
    ipv6ToBytes(value) != null

/** Single IPv6 or an inclusive "begin-end" IPv6 range, begin <= end. */
internal fun isValidIpv6OrRange(value: String): Boolean {
    val text = Validators.normalizeDigits(value).trim()
    if (!text.contains("-")) return isValidIpv6(text)
    val sides = text.split("-")
    if (sides.size != 2) return false
    val begin = ipv6ToBytes(sides[0]) ?: return false
    val end = ipv6ToBytes(sides[1]) ?: return false
    for (i in begin.indices) {
        val b = begin[i].toInt() and 0xFF
        val e = end[i].toInt() and 0xFF
        if (b != e) return b < e
    }
    return true
}

/** True when [rule] is an IPv6 rule (by ippro, or a colon in its IP). */
internal fun isIpv6Rule(rule: JSONObject): Boolean =
    rule.optString("ippro").trim().uppercase() == "IPV6" ||
        rule.optString("ip").contains(':')

/** Parental-URL panel cap: at most 10 rules per MAC address. */
internal fun parentalUrlCapExceeded(rules: List<JSONObject>): Boolean =
    rules.groupingBy { Validators.normalizeMac(it.optString("mac")) }
        .eachCount().values.any { it > 10 }

@Composable
internal fun GenericRulesCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    fields: List<RuleField>,
    summary: (JSONObject) -> String,
    note: String? = null,
    newRuleExtra: JSONObject = JSONObject(),
    /**
     * When set (firewall IP/MAC = 28, URL = 29), a new rule's enableLink
     * is `!datas[0].acceptAll` of this default-filter cmd, exactly like
     * the panel pages. If it cannot be loaded, only adding a new rule
     * is blocked; existing rules stay editable/applicable.
     */
    defaultFilterCmd: Int? = null,
    /** Returns a Persian error string for an invalid rule, else null. */
    validate: ((JSONObject) -> String?)? = null,
    /** Whole duplicate key fields, overriding fields+ippro+enableLink. */
    duplicateFields: List<String>? = null,
    /** Whole-list check (e.g. per-MAC cap); Persian error or null. */
    listValidate: ((List<JSONObject>) -> String?)? = null
) {
    val scope = rememberCoroutineScope()
    val rules = remember(cmd) { mutableStateListOf<JSONObject>() }
    var loaded by remember(cmd) { mutableStateOf(false) }
    var loadedOk by remember(cmd) { mutableStateOf(false) }
    var status by remember(cmd) { mutableStateOf<String?>(null) }
    var statusError by remember(cmd) { mutableStateOf(false) }
    var busy by remember(cmd) { mutableStateOf(false) }
    var confirmSave by remember(cmd) { mutableStateOf(false) }
    var editingIndex by remember(cmd) { mutableStateOf<Int?>(null) }
    var addingNew by remember(cmd) { mutableStateOf(false) }
    var newRuleEnableLink by remember(cmd) { mutableStateOf<Boolean?>(null) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(cmd, title, JSONObject().put("getfun", true))
        }
        // Missing/null datas = empty list (panel behaviour); only a
        // malformed datas blocks saving.
        val datasArray = ModemClient.datasList(result.json)
        val hasNonObject = result.ok && datasArray == null
        val ok = result.ok && datasArray != null
        val failure = if (hasNonObject) {
            tr("فهرست قانون‌ها مورد نامعتبر دارد؛ ذخیره غیرفعال است")
        } else {
            result.error
        }
        var defaultFilterWarning: String? = null
        if (ok && defaultFilterCmd != null) {
            val defaults = withContext(Dispatchers.IO) {
                client.getCmd(defaultFilterCmd, tr("فیلتر پیش‌فرض"))
            }
            val link = if (defaults.ok) {
                ModemClient.defaultFilterEnableLink(defaults.json)
            } else null
            if (link != null) {
                newRuleEnableLink = link
            } else {
                newRuleEnableLink = null
                defaultFilterWarning =
                    tr("فیلتر پیش‌فرض خوانده نشد؛ افزودن قانون جدید غیرفعال است ولی قانون‌های موجود قابل ویرایش و اعمال‌اند.")
            }
        }
        // Only a successful load may replace the list / enable Apply;
        // otherwise Apply would wipe modem rules with datas:[].
        loadedOk = ok
        if (ok) {
            rules.clear()
            val datas = result.json?.optJSONArray("datas")
            if (datas != null) {
                for (i in 0 until datas.length()) {
                    datas.optJSONObject(i)?.let { rules.add(it) }
                }
            }
            status = defaultFilterWarning
            statusError = defaultFilterWarning != null
        } else {
            status = failure ?: tr("خواندن %s ناموفق بود").format(title)
            statusError = true
        }
        loaded = true
    }

    LaunchedEffect(cmd) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (!loadedOk) {
            OutlinedButton(onClick = { scope.launch { load() } }) {
                Text(tr("تلاش دوباره"))
            }
        } else if (rules.isEmpty()) {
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
                    },
                    enabled = loadedOk && !busy
                )
                Text(
                    summary(rule) +
                        when (rule.optString("ippro").trim().uppercase()) {
                            "IPV6" -> " • IPv6"
                            "IPV4V6" -> " • IPv4/IPv6"
                            else -> ""
                        } +
                        (ruleActionLabel(rule)?.let { " • " + tr(it) }
                            ?: ""),
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp
                )
                TextButton(
                    onClick = { editingIndex = index },
                    enabled = loadedOk && !busy
                ) { Text(tr("ویرایش")) }
                TextButton(
                    onClick = { rules.removeAt(index) },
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
                enabled = loadedOk && !busy && rules.size < 32 &&
                    (defaultFilterCmd == null || newRuleEnableLink != null)
            ) { Text(tr("افزودن قانون")) }
            Button(
                onClick = {
                    val normalized = rules.map { normalizedRule(it, fields) }
                    val error = validate?.let { check ->
                        normalized.firstNotNullOfOrNull { check(it) }
                    }
                    val duplicate = normalized.map { rule ->
                        genericRuleDuplicateKey(rule, fields, duplicateFields)
                    }.distinct().size != normalized.size
                    val listError = listValidate?.invoke(normalized)
                    when {
                        error != null -> {
                            status = tr(error)
                            statusError = true
                        }
                        listError != null -> {
                            status = tr(listError)
                            statusError = true
                        }
                        normalized.size > 32 -> {
                            status = tr("تعداد قانون‌ها از سقف ۳۲ بیشتر است")
                            statusError = true
                        }
                        duplicate -> {
                            status = tr("قانون تکراری در فهرست هست")
                            statusError = true
                        }
                        else -> {
                            rules.clear()
                            rules.addAll(normalized)
                            confirmSave = true
                        }
                    }
                },
                enabled = !busy && loadedOk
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
                validate = validate,
                onDismiss = { editingIndex = null },
                onSave = { edited ->
                    rules[index] = edited
                    editingIndex = null
                }
            )
        }
    }

    if (addingNew) {
        // Draft only joins the list on confirm; cancel leaves no empty rule.
        val draft = JSONObject(newRuleExtra.toString())
        fields.forEach { draft.put(it.key, it.defaultValue) }
        draft.put("enableRule", true)
        newRuleEnableLink?.let { draft.put("enableLink", it) }
        GenericRuleEditDialog(
            title = title,
            fields = fields,
            rule = draft,
            validate = validate,
            onDismiss = { addingNew = false },
            onSave = { edited ->
                rules.add(edited)
                addingNew = false
            }
        )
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
                    rules.forEach { datas.put(normalizedRule(it, fields)) }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            cmd, title,
                            JSONObject().put("success", true).put("datas", datas)
                        )
                    }
                    // cmd 20 only after a successful save.
                    val apply = if (save.ok) {
                        withContext(Dispatchers.IO) {
                            client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                        }
                    } else {
                        null
                    }
                    val ok = save.ok && apply?.ok == true
                    if (ok) {
                        // busy held through the reload; the success
                        // status is set after it, unless the reload
                        // itself reported a warning/error to keep.
                        load()
                        if (loadedOk && status == null) {
                            status = tr("قانون‌ها اعمال شد.")
                            statusError = false
                        }
                    } else {
                        status = if (!save.ok) {
                            save.error ?: tr("اعمال ناموفق بود")
                        } else {
                            apply?.error ?: tr("اعمال فیلتر ناموفق بود")
                        }
                        statusError = true
                    }
                    busy = false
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
    validate: ((JSONObject) -> String?)? = null,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit
) {
    val values = remember {
        mutableStateListOf<String>().apply {
            fields.forEach { add(rule.optString(it.key, it.defaultValue)) }
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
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
                error?.let {
                    Text(tr(it), color = Color(0xFFFCA5A5), fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val edited = JSONObject(rule.toString())
                fields.forEachIndexed { index, field ->
                    edited.put(
                        field.key,
                        normalizeRuleValue(field.key, values[index])
                    )
                }
                val problem = validate?.invoke(edited)
                if (problem != null) {
                    error = problem
                } else {
                    onSave(edited)
                }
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
            RuleField("protocol", tr("پروتکل: TCP یا UDP یا All یا ICMP"), "TCP"),
            RuleField("remark", tr("توضیح"))
        ),
        summary = { rule ->
            "${rule.optString("protocol")} ${rule.optString("ip")} " +
                "→ ${rule.optString("destIp")} ${rule.optString("remark")}"
        },
        note = tr("قانون فعال یعنی ترافیک منطبق مسدود می‌شود؛ مراقب باش IP خودت را نبندی."),
        newRuleExtra = JSONObject().put("ippro", "IPV4"),
        defaultFilterCmd = 28,
        validate = { rule ->
            // Existing IPv6 rules (created in the panel) stay valid
            // and untouched; only their own address form is checked.
            val v6 = isIpv6Rule(rule)
            when {
                v6 && !isValidIpv6OrRange(rule.optString("ip")) ->
                    "IP مبدأ یا بازه آن معتبر نیست"
                !v6 && !Validators.isValidIpv4OrRange(rule.optString("ip")) ->
                    "IP مبدأ یا بازه آن معتبر نیست"
                rule.optString("destIp").isNotEmpty() && v6 &&
                    !isValidIpv6OrRange(rule.optString("destIp")) ->
                    "IP مقصد معتبر نیست"
                rule.optString("destIp").isNotEmpty() && !v6 &&
                    !Validators.isValidIpv4OrRange(rule.optString("destIp")) ->
                    "IP مقصد معتبر نیست"
                !Validators.isValidOptionalPort(rule.optString("srcPort")) ||
                    !Validators.isValidOptionalPort(rule.optString("destPort")) ->
                    "پورت باید بین ۱ تا ۶۵۵۳۵ باشد"
                normalizeRuleValue("protocol", rule.optString("protocol")) !in
                    listOf("TCP", "UDP", "All", "ICMP") ->
                    "پروتکل باید TCP یا UDP یا All یا ICMP باشد"
                else -> null
            }
        }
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
        newRuleExtra = JSONObject().put("ippro", "IPV4"),
        defaultFilterCmd = 29,
        validate = { rule ->
            if (Validators.isValidDomain(rule.optString("url"))) null
            else "دامنه معتبر نیست، مثل example.com"
        }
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
        newRuleExtra = JSONObject().put("ippro", "IPV4"),
        defaultFilterCmd = 28,
        duplicateFields = listOf("mac"),
        validate = { rule ->
            if (Validators.isValidMac(rule.optString("mac")) &&
                !isBadMacAddress(rule.optString("mac"))
            ) null
            else "مک‌آدرس معتبر نیست"
        }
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
        note = tr("در این بازه‌ی زمانی اینترنت آن دستگاه قطع می‌شود."),
        validate = { rule ->
            val start = normalizeRuleValue(
                "startTime", rule.optString("startTime")
            )
            val end = normalizeRuleValue("endTime", rule.optString("endTime"))
            when {
                !Validators.isValidMac(rule.optString("mac")) ||
                    isBadMacAddress(rule.optString("mac")) ->
                    "مک‌آدرس معتبر نیست"
                !Validators.isValidTimeOfDay(start) ||
                    !Validators.isValidTimeOfDay(end) ->
                    "ساعت باید به شکل 22:00 باشد"
                start == end ->
                    "ساعت شروع و پایان محدودیت نباید یکی باشد"
                !Validators.isValidScheduleDays(
                    normalizeRuleValue(
                        "scheduleDays", rule.optString("scheduleDays")
                    )
                ) ->
                    "روزها باید عددهای ۰ تا ۶ با کاما باشند"
                else -> null
            }
        }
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
        // Panel parentUrl.js always creates these with enableLink=false.
        newRuleExtra = JSONObject()
            .put("enableLink", false).put("ippro", "IPV4V6"),
        listValidate = { rules ->
            if (parentalUrlCapExceeded(rules)) {
                "برای هر مک‌آدرس حداکثر ۱۰ قانون سایت ممنوع می‌شود ثبت کرد"
            } else {
                null
            }
        },
        validate = { rule ->
            when {
                !Validators.isValidMac(rule.optString("mac")) ||
                    isBadMacAddress(rule.optString("mac")) ->
                    "مک‌آدرس معتبر نیست"
                !Validators.isValidDomain(rule.optString("url")) ->
                    "دامنه معتبر نیست، مثل example.com"
                else -> null
            }
        }
    )
    GenericRulesCard(
        client = client, cmd = 382, title = tr("محدودیت سرعت دستگاه"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه")),
            RuleField(
                "maxSpeed",
                tr("حداکثر سرعت (کیلوبایت بر ثانیه، ۱ تا ۱۰۰۰۰)"),
                "1024"
            )
        ),
        summary = { rule ->
            rule.optString("ip") + tr(" • حداکثر ") +
                rule.optString("maxSpeed") + " kB/s"
        },
        newRuleExtra = JSONObject().put("ippro", "IPV4"),
        validate = { rule ->
            when {
                isIpv6Rule(rule) && !isValidIpv6(rule.optString("ip")) ->
                    "IP دستگاه معتبر نیست"
                !isIpv6Rule(rule) &&
                    !Validators.isValidIpv4(rule.optString("ip")) ->
                    "IP دستگاه معتبر نیست"
                !Validators.isPositiveInt(
                    normalizeRuleValue("maxSpeed", rule.optString("maxSpeed")),
                    10000
                ) ->
                    "حداکثر سرعت باید عددی بین ۱ تا ۱۰۰۰۰ باشد."
                else -> null
            }
        }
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
    var pendingTarget by remember { mutableStateOf<Boolean?>(null) }
    var loadGeneration by remember { mutableStateOf(0) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val myGeneration = ++loadGeneration
        val result = withContext(Dispatchers.IO) {
            client.getCmd(391, tr("کنترل والدین"))
        }
        if (myGeneration != loadGeneration) return false // stale, drop it
        val json = result.json
        if (result.ok && json != null &&
            json.optString("enable") in listOf("0", "1")
        ) {
            enabled = json.optString("enable") == "1"
            loaded = true
            status = null
            statusError = false
            return true
        } else if (keepFormOnFailure && loaded) {
            status = tr("ذخیره انجام شد ولی خواندن دوباره ناموفق بود؛ فرم با مقادیر فعلی نگه داشته شد.")
            statusError = true
            return false
        } else {
            loaded = false
            status = result.error ?: tr("خواندن کنترل والدین ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("کنترل والدین")) {
        StatusLine(status, statusError)
        if (!loaded) {
            if (status != null) {
                OutlinedButton(onClick = { scope.launch { load() } }) {
                    Text(tr("تلاش دوباره"))
                }
            } else {
                Text(tr("در حال خواندن از مودم…"), color = Muted)
            }
            return@SectionCard
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("کنترل والدین روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = enabled,
                // No optimistic update: confirm first, flip only on success.
                onCheckedChange = { target -> pendingTarget = target },
                enabled = !busy
            )
        }
        Text(
            tr("قانون‌های پایین فقط وقتی این گزینه روشن است اعمال می‌شوند."),
            color = Muted, fontSize = 13.sp
        )
    }

    pendingTarget?.let { target ->
        ConfirmDialog(
            title = if (target) tr("روشن‌کردن کنترل والدین؟")
            else tr("خاموش‌کردن کنترل والدین؟"),
            text = if (target) {
                tr("قانون‌های محدودیت زمانی، سایت و سرعت روی دستگاه‌ها اعمال می‌شود.")
            } else {
                tr("همه‌ی قانون‌های کنترل والدین موقتاً بی‌اثر می‌شوند.")
            },
            onDismiss = { pendingTarget = null },
            onConfirm = {
                pendingTarget = null
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            391, tr("کنترل والدین"),
                            JSONObject().put("enable", if (target) "1" else "0")
                        )
                    }
                    // busy held through the reload; success status is
                    // set after it so the reload cannot erase it.
                    if (result.ok) {
                        enabled = target
                        if (load(keepFormOnFailure = true)) {
                            status = if (target) tr("کنترل والدین روشن شد.")
                            else tr("کنترل والدین خاموش شد.")
                            statusError = false
                        }
                    } else {
                        status = result.error ?: tr("تغییر ناموفق بود")
                        statusError = true
                    }
                    busy = false
                }
            }
        )
    }
}

// ------------------------------------------------------------ VPN + system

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
    var loadFailed by remember { mutableStateOf(false) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(272, tr("VPN مودم"))
        }
        val json = result.json
        // Gate on every VPN field: no default mode/NAT/route is ever
        // written back over a partially-read configuration.
        val gateOk = result.ok && json != null &&
            json.optString("vpn_switch") in listOf("0", "1") &&
            json.optString("vpn_mode") in listOf("0", "1") &&
            json.has("vpn_url") && json.has("username") &&
            json.has("passwd") && json.has("vpn_mtu") &&
            json.optString("vpn_nat") in listOf("0", "1") &&
            json.optString("vpn_defualt") in listOf("0", "1")
            // vpn_status is informational only; some firmware omits it.
        if (gateOk && json != null) {
            vpnSwitch = json.optString("vpn_switch") == "1"
            vpnMode = json.optString("vpn_mode")
            vpnUrl = json.optString("vpn_url")
            username = json.optString("username")
            passwd = json.optString("passwd")
            mtu = json.optString("vpn_mtu")
            vpnNat = json.optString("vpn_nat") == "1"
            vpnDefault = json.optString("vpn_defualt") == "1"
            connected = if (json.has("vpn_status")) {
                json.optString("vpn_status") == "1"
            } else {
                null
            }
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
            status = result.error ?: tr("خواندن VPN ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("VPN روی مودم (L2TP/PPTP)")) {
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
            Switch(
                checked = vpnSwitch, onCheckedChange = { vpnSwitch = it },
                enabled = !busy
            )
        }
        if (vpnSwitch) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = vpnMode == "0",
                    onClick = { vpnMode = "0" },
                    enabled = !busy,
                    label = { Text("L2TP") }
                )
                FilterChip(
                    selected = vpnMode == "1",
                    onClick = { vpnMode = "1" },
                    enabled = !busy,
                    label = { Text("PPTP") }
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = vpnUrl, onValueChange = { vpnUrl = it.trim() },
                label = { Text(tr("آدرس سرور VPN")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = username, onValueChange = { username = it.trim() },
                label = { Text(tr("نام کاربری VPN")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            EyePasswordField(
                value = passwd, onValueChange = { passwd = it },
                label = tr("رمز VPN"), enabled = !busy
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = mtu,
                onValueChange = { mtu = it.filter { c -> c.isDigit() } },
                label = { Text("MTU") },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("NAT روی VPN"), modifier = Modifier.weight(1f))
                Switch(
                    checked = vpnNat, onCheckedChange = { vpnNat = it },
                    enabled = !busy
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("مسیر پیش‌فرض از VPN"), modifier = Modifier.weight(1f))
                Switch(
                    checked = vpnDefault,
                    onCheckedChange = { vpnDefault = it },
                    enabled = !busy
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                val error = when {
                    vpnSwitch && !Validators.isValidHost(vpnUrl.trim()) ->
                        tr("آدرس سرور VPN معتبر نیست")
                    vpnSwitch && username.isBlank() ->
                        tr("نام کاربری VPN نباید خالی باشد")
                    vpnSwitch && passwd.isEmpty() ->
                        tr("رمز VPN نباید خالی باشد")
                    vpnSwitch && mtu.isNotEmpty() &&
                        !Validators.isValidMtu(mtu, "IP") ->
                        tr("MTU باید بین ۵۷۶ تا ۱۵۰۰ باشد")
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
                            // Server address is a URL/host name: its
                            // digits are never normalized.
                            .put("vpn_url", vpnUrl.trim())
                            .put("username", username.trim())
                            .put("passwd", passwd)
                        // Empty MTU is omitted, never sent as "".
                        val normalizedMtu =
                            Validators.normalizeDigits(mtu).trim()
                        if (normalizedMtu.isNotEmpty()) {
                            extra.put("vpn_mtu", normalizedMtu)
                        }
                    } else {
                        extra.put("vpn_switch", "0")
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(272, tr("VPN مودم"), extra)
                    }
                    // busy held through the reload delay.
                    if (result.ok) {
                        delay(2000)
                        if (load(keepFormOnFailure = true)) {
                            status = tr("VPN اعمال شد.")
                            statusError = false
                        }
                    } else {
                        status = result.error ?: tr("اعمال ناموفق بود")
                        statusError = true
                    }
                    busy = false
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
    val context = LocalContext.current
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
        EyePasswordField(
            value = oldPass, onValueChange = { oldPass = it },
            label = tr("رمز فعلی"), enabled = !busy
        )
        Spacer(Modifier.height(8.dp))
        EyePasswordField(
            value = newPass, onValueChange = { newPass = it },
            label = tr("رمز جدید"), enabled = !busy
        )
        Spacer(Modifier.height(8.dp))
        EyePasswordField(
            value = newPass2, onValueChange = { newPass2 = it },
            label = tr("تکرار رمز جدید"), enabled = !busy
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
                    !Validators.isValidPanelPassword(newPass) -> {
                        status = tr("رمز جدید باید ۸ تا ۶۳ نویسه و شامل حرف، عدد و نویسه خاص باشد و فاصله نداشته باشد")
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
                    if ((result.ok &&
                            result.json?.optString("message") == "success") ||
                        result.uncertain
                    ) {
                        // Saved password may now be stale (uncertain =
                        // request sent, answer lost); never auto-fill it.
                        SecureStore(context).clearPassword()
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
    var confirmShare by remember { mutableStateOf(false) }

    SectionCard(tr("پشتیبان‌گیری از تنظیمات مودم")) {
        StatusLine(status, statusError)
        Button(
            onClick = { confirmShare = true },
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

    if (confirmShare) {
        ConfirmDialog(
            title = tr("گرفتن و اشتراک فایل تنظیمات؟"),
            text = tr("فایل تنظیمات ممکن است رمزهای وای‌فای و VPN را داشته باشد. فقط در جای امن ذخیره‌اش کن و برای کسی نفرست. ادامه می‌دهی؟"),
            confirmLabel = tr("بله، بگیر و اشتراک بگذار"),
            onDismiss = { confirmShare = false },
            onConfirm = {
                confirmShare = false
                busy = true
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) {
                        client.downloadConfig()
                    }
                    busy = false
                    // Null/empty means failure: never share a stale file.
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
            }
        )
    }
}

private fun saveAndShareConfig(context: Context, bytes: ByteArray): File? {
    return try {
        // Unique name + previous temp copies removed first: no stale
        // backup is ever re-shared. (cacheDir would need a cache-path
        // entry in res/xml/file_paths.xml, which only has external-files.)
        val dir = File(context.cacheDir, "backup")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val file = File(
            dir, "x28-config-backup-${System.currentTimeMillis()}.conf"
        )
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmStep by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }

    SectionCard(tr("بازگشت به تنظیمات کارخانه")) {
        StatusLine(status, statusError)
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
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(112, tr("ریست کارخانه‌ای"), JSONObject())
                    }
                    busy = false
                    if (result.ok || result.uncertain) {
                        // A reset kills the session, so a lost answer is
                        // expected; the saved password is stale either way.
                        SecureStore(context).clearPassword()
                        onLoggedOut()
                    } else {
                        status = result.error ?: tr("ریست کارخانه‌ای ناموفق بود")
                        statusError = true
                    }
                }
            }
        )
    }
}
