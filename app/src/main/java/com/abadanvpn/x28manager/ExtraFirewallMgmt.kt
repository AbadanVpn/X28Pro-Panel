package com.abadanvpn.x28manager

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableStateMapOf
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Extra Firewall + Management features (panel Section D). Firmware upload
// is intentionally NOT implemented here; see
// FirmwareNoteCard at the end of this file.

private suspend fun applyFilterExtra(client: ModemClient): Boolean =
    withContext(Dispatchers.IO) {
        fwSuccessOne(client.postCmd(20, tr("اعمال فیلتر"), JSONObject()))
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
    AppDropdown(label = label, value = value, options = options, onChange = onChange)
}

@Composable
private fun ExtraTextField(
    label: String,
    value: String,
    password: Boolean = false,
    onChange: (String) -> Unit
) {
    var showPassword by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(tr(label)) },
        singleLine = true,
        visualTransformation = if (password && !showPassword) PasswordVisualTransformation()
        else androidx.compose.ui.text.input.VisualTransformation.None,
        trailingIcon = if (password) {
            { PasswordEyeToggle(showPassword) { showPassword = !showPassword } }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth()
    )
}

/** Panel success `1==success`, judged strictly (see ModemClient). */
private fun fwSuccessOne(result: CmdResult): Boolean =
    ModemClient.successOneSuccess(result)

private fun fwSuccessTruthy(result: CmdResult): Boolean =
    ModemClient.successTruthySuccess(result)

/** Switch fields arrive as "1"/"0" or "true"/"false" depending on the
 * page; normalize to "1"/"0" on load so an unchanged save never turns
 * a switch that was on (as "true") off. */
private fun fwSwitchOnValue(value: String): Boolean =
    value.trim() == "1" || value.trim() == "true"

private fun JSONObject?.fwSwitchOn(key: String): Boolean =
    fwSwitchOnValue(this?.optString(key).orEmpty())

/** Key present with a non-null, non-empty value. */
private fun JSONObject?.fwHasValue(key: String): Boolean =
    this != null && has(key) && !isNull(key) &&
        optString(key).trim().let { it.isNotEmpty() && it != "null" }

/** Key present and non-null; an empty string still counts. */
private fun JSONObject?.fwHasField(key: String): Boolean =
    this != null && has(key) && !isNull(key)

/** Keep a saved/partial message visible when the follow-up reload fails. */
private fun fwReloadFailedMessage(previous: String?, error: String?): String =
    if (previous.isNullOrBlank()) {
        error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
    } else {
        tr("%s خواندن دوباره ناموفق بود؛ مقادیر نمایش‌داده‌شده ممکن است قدیمی باشند.")
            .format(previous)
    }

/**
 * Log size: modem stores bytes, panel shows KB (bytes/1000). Keep
 * the decimal (1500 -> "1.5") so an unchanged save never truncates
 * it to whole KB. Null when not a plain non-negative integer.
 */
internal fun logSizeKbText(bytes: String): String? {
    val value = Validators.normalizeDigits(bytes).trim()
        .toLongOrNull()?.takeIf { it >= 0 } ?: return null
    return java.math.BigDecimal(value)
        .divide(java.math.BigDecimal(1000))
        .stripTrailingZeros().toPlainString()
}

/**
 * KB text -> exact modem bytes, or null when invalid: decimal
 * allowed (1.5 -> 1500) within the panel's 1..2000 KB, and the
 * result must be whole bytes (at most 3 decimal places).
 */
internal fun logSizeBytesFromKb(text: String): Long? {
    val normalized = Validators.normalizeDigits(text).trim()
    if (!normalized.matches(Regex("^\\+?(\\d+(\\.\\d*)?|\\.\\d+)$"))) {
        return null
    }
    val kb = try {
        java.math.BigDecimal(normalized.removePrefix("+"))
    } catch (e: NumberFormatException) {
        return null
    }
    if (kb < java.math.BigDecimal.ONE ||
        kb > java.math.BigDecimal(2000)
    ) {
        return null
    }
    return try {
        kb.multiply(java.math.BigDecimal(1000)).longValueExact()
    } catch (e: ArithmeticException) {
        null
    }
}

/** Strict IPv6 literal: hex groups, at most one "::", optional IPv4 tail. */
private fun fwIsValidIpv6(raw: String): Boolean {
    val text = Validators.normalizeDigits(raw).trim()
    if (text.isEmpty() || text.any { it.isWhitespace() }) return false
    if (text.contains(":::")) return false
    val doubleColon = text.indexOf("::")
    if (doubleColon >= 0 && text.indexOf("::", doubleColon + 2) >= 0) {
        return false
    }
    if (doubleColon < 0 && (text.startsWith(":") || text.endsWith(":"))) {
        return false
    }
    fun groupCount(part: String): Int? {
        if (part.isEmpty()) return 0
        val groups = part.split(":")
        var count = 0
        groups.forEachIndexed { index, group ->
            when {
                group.contains(".") -> {
                    if (index != groups.lastIndex) return null
                    if (!Validators.isValidIpv4(group)) return null
                    count += 2
                }
                group.length in 1..4 &&
                    group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } ->
                    count += 1
                else -> return null
            }
        }
        return count
    }
    return if (doubleColon >= 0) {
        val left = groupCount(text.substring(0, doubleColon)) ?: return false
        val right = groupCount(text.substring(doubleColon + 2)) ?: return false
        // "::" must stand for at least one all-zero group.
        left + right < 8
    } else {
        groupCount(text) == 8
    }
}

private fun fwIsValidIpOrEmpty(raw: String): Boolean {
    val text = Validators.normalizeDigits(raw).trim()
    return text.isEmpty() || Validators.isValidIpv4(text) || fwIsValidIpv6(text)
}

@Composable
private fun FwFieldRow(
    field: FField,
    values: MutableMap<String, String>,
    enabled: Boolean = true
) {
    val value = values[field.key].orEmpty()
    var showPassword by remember(field.key) { mutableStateOf(false) }
    when (field.type) {
        FType.SWITCH -> {
            val on = (value == "1" || value == "true") != field.invert
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(tr(field.label), modifier = Modifier.weight(1f))
                Switch(
                    checked = on, enabled = enabled,
                    onCheckedChange = { checked ->
                        values[field.key] =
                            if (checked != field.invert) "1" else "0"
                    }
                )
            }
        }
        FType.CHOICE -> AppDropdown(
                label = field.label,
                value = value,
                options = field.options,
                enabled = enabled,
                onChange = { values[field.key] = it }
            )
        FType.READONLY -> KeyValueRow(field.label, value.ifEmpty { "-" })
        else -> OutlinedTextField(
            value = value,
            onValueChange = { values[field.key] = it },
            label = { Text(tr(field.label)) },
            singleLine = true,
            enabled = enabled,
            visualTransformation = if (field.type == FType.PASSWORD && !showPassword)
                PasswordVisualTransformation() else
                androidx.compose.ui.text.input.VisualTransformation.None,
            trailingIcon = if (field.type == FType.PASSWORD) {
                { PasswordEyeToggle(showPassword) { showPassword = !showPassword } }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Default payload: postExtra + fields; passwords untrimmed, numericKeys as numbers. */
private fun fwDefaultPayload(
    spec: FormSpec,
    values: Map<String, String>,
    numericKeys: Set<String>
): JSONObject {
    val payload = JSONObject()
    spec.postExtra?.let { extra ->
        val keys = extra.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            payload.put(k, extra.get(k))
        }
    }
    spec.fields.forEach { field ->
        if (field.type == FType.READONLY) return@forEach
        val omitKey = spec.omitWhenSwitchOff
        if (omitKey != null && values[omitKey] !in listOf("1", "true") &&
            field.key != omitKey
        ) return@forEach
        val raw = values[field.key].orEmpty()
        when {
            field.key in numericKeys -> {
                val trimmed = Validators.normalizeDigits(raw).trim()
                val asLong = trimmed.toLongOrNull()
                val asDouble = trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }
                when {
                    trimmed.isEmpty() -> Unit // omit blank numeric
                    asLong != null -> payload.put(field.key, asLong)
                    asDouble != null -> payload.put(field.key, asDouble)
                    else -> payload.put(field.key, trimmed)
                }
            }
            field.type == FType.PASSWORD -> payload.put(field.key, raw)
            field.type == FType.NUMBER ->
                payload.put(field.key, Validators.normalizeDigits(raw).trim())
            else -> payload.put(field.key, raw.trim())
        }
    }
    return payload
}

/**
 * Local form card: save disabled until a successful load, strict success
 * check, validator, conditional payload via [buildPayload], numeric fields,
 * reload delay (Wi-Fi 6s, Mesh-disable 60s) and optional pre-save gate
 * (cmd 417 / VPN-conflict checks). Passwords are never trimmed.
 */
@Composable
private fun FwFormCard(
    client: ModemClient,
    spec: FormSpec,
    numericKeys: Set<String> = emptySet(),
    validator: ((Map<String, String>) -> String?)? = null,
    successCheck: (CmdResult) -> Boolean = { fwSuccessOne(it) },
    reloadDelayMs: Long = 0,
    reloadDelayFor: ((Map<String, String>) -> Long)? = null,
    confirmText: String? = null,
    preSave: (suspend (Map<String, String>) -> String?)? = null,
    buildPayload: ((Map<String, String>, JSONObject?) -> JSONObject)? = null,
    /** Extra key-field requirement; empty/partial payloads disable saving. */
    loadedCheck: ((JSONObject?) -> Boolean)? = null,
    confirmTextFor: ((Map<String, String>) -> String?)? = null,
    /**
     * Dangerous form (FOTA): a sent-but-unanswered save locks the
     * form and polls a reload to learn the real state, instead of
     * inviting an immediate blind retry.
     */
    lockOnUncertain: Boolean = false
) {
    val scope = rememberCoroutineScope()
    val formKey = listOf(
        spec.cmd, spec.loadCmd, spec.getExtra?.toString(), spec.fields.map { it.key }
    )
    val values = remember(formKey) { mutableStateMapOf<String, String>() }
    var loadedJson by remember(formKey) { mutableStateOf<JSONObject?>(null) }
    var loaded by remember(formKey) { mutableStateOf(false) }
    var loadedOk by remember(formKey) { mutableStateOf(false) }
    var status by remember(formKey) { mutableStateOf<String?>(null) }
    var statusError by remember(formKey) { mutableStateOf(false) }
    var busy by remember(formKey) { mutableStateOf(false) }
    var confirm by remember(formKey) { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false): Boolean {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(spec.loadCmd ?: spec.cmd, spec.title, spec.getExtra)
            }
            loadedJson = result.json
            // Scalar + known-switch checks run alongside a custom
            // loadedCheck too: it only names key fields, so without
            // these an object/array value (or an unknown switch
            // value read as off) would enable saving it back.
            loadedOk = result.ok && result.json != null &&
                !ModemClient.hasErrorIndicators(result.json) &&
                formScalarFieldsOk(spec, result.json) &&
                formSwitchFieldsOk(spec, result.json) &&
                (loadedCheck?.invoke(result.json)
                    ?: formPayloadOk(spec, result.json))
            if (loadedOk) {
                spec.fields.forEach { field ->
                    var v = result.json?.optString(field.key).orEmpty()
                    if (v == "null") v = ""
                    if (v.isEmpty()) v = field.defaultValue
                    if (field.type == FType.SWITCH) {
                        v = if (fwSwitchOnValue(v)) "1" else "0"
                    }
                    values[field.key] = v
                }
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                // Typed unsupported (empty body) is a neutral notice.
                statusError = !result.unsupported
            }
            loaded = true
            return loadedOk
        } finally {
            busy = false
        }
    }

    LaunchedEffect(formKey) { load() }

    SectionCard(spec.title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        spec.fields.forEach {
            FwFieldRow(it, values, enabled = loadedOk && !busy)
        }
        if (spec.note != null) {
            Text(tr(spec.note), color = Muted, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    // Validate first; only ask for confirmation when valid.
                    val problem = validator?.invoke(values.toMap())
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk
            ) {
                Text(tr("ذخیره"))
            }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی %s؟").format(tr(spec.title)),
            text = (confirmTextFor?.invoke(values.toMap()) ?: confirmText
                ?: tr("این تنظیمات روی مودم اعمال می‌شود.")) +
                if (spec.disconnectRisk) " " + tr("هشدار: ذخیره‌ی این بخش ممکن است اینترنت یا وای‌فای را قطع و وصل کند. ادامه می‌دهی؟") else "",
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val snapshot = values.toMap()
                val problem = validator?.invoke(snapshot)
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val gateError = preSave?.invoke(snapshot)
                    if (gateError != null) {
                        busy = false
                        status = gateError
                        statusError = true
                        return@launch
                    }
                    val payload = buildPayload?.invoke(snapshot, loadedJson)
                        ?: fwDefaultPayload(spec, snapshot, numericKeys)
                    val omitKey = spec.omitWhenSwitchOff
                    val turningOff = omitKey != null &&
                        snapshot[omitKey] !in setOf("1", "true")
                    if (!turningOff) {
                        preservedUnknownFields(spec, loadedJson)
                            .forEach { (k, v) ->
                                if (!payload.has(k)) payload.put(k, v)
                            }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(spec.cmd, spec.title, payload)
                    }
                    val ok = successCheck(result)
                    val wait = reloadDelayFor?.invoke(snapshot) ?: reloadDelayMs
                    if (ok && wait > 0) delay(wait)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    when {
                        ok -> load(keepStatus = true)
                        lockOnUncertain && result.uncertain -> {
                            // Sent but unanswered: the save may have
                            // applied. Lock saving and poll a reload
                            // to learn the real state; never invite
                            // an immediate blind retry. If the poll
                            // cannot read the modem either, the form
                            // stays locked (loadedOk=false) with the
                            // reload button as the only way back.
                            loadedOk = false
                            status = tr("درخواست ذخیره فرستاده شد ولی پاسخ مودم نرسید؛ ممکن است اعمال شده باشد. ذخیره قفل شد و وضعیت واقعی از مودم خوانده می‌شود؛ دوباره ذخیره نکن.")
                            statusError = true
                            var polled = false
                            for (attempt in 1..3) {
                                delay(2000)
                                if (load(keepStatus = true)) {
                                    polled = true
                                    break
                                }
                            }
                            if (polled) {
                                status = tr("پاسخ ذخیره نرسیده بود، ولی وضعیت فعلی از مودم خوانده شد؛ مقادیر نمایش‌داده‌شده وضعیت واقعی مودم است. قبل از ذخیره‌ی دوباره آن‌ها را بررسی کن.")
                                statusError = true
                            } else {
                                loadedOk = false
                                status = tr("درخواست ذخیره فرستاده شد ولی پاسخ مودم نرسید و خواندن وضعیت هم ناموفق بود؛ ذخیره قفل است. دوباره ذخیره نکن؛ اول «خواندن دوباره» را بزن تا وضعیت واقعی مشخص شود.")
                                statusError = true
                            }
                            busy = false
                        }
                        else -> busy = false
                    }
                }
            }
        )
    }
}

/** Range validator helper: returns a Persian error or null. */
private fun fwRangeError(
    values: Map<String, String>,
    key: String,
    label: String,
    range: IntRange,
    required: Boolean = true
): String? {
    val raw = Validators.normalizeDigits(values[key].orEmpty()).trim()
    if (raw.isEmpty()) return if (required) tr("%s لازم است.").format(tr(label)) else null
    val n = Validators.parseUnsignedInt(raw)
    return if (n == null || n !in range)
        tr("%s باید عددی بین %s تا %s باشد.").format(tr(label), range.first, range.last)
    else null
}

/**
 * Rule-list card: whole `datas` list posted with success:true.
 * Add opens a draft dialog — cancelling adds nothing. Save is disabled
 * until a successful load; a failed save never runs applyFilter.
 * [checkboxKey] is "enableRule" normally, "valid" for static routes.
 */
@Composable
private fun FwRulesCard(
    client: ModemClient,
    cmd: Int,
    title: String,
    fields: List<RuleField>,
    summary: (JSONObject) -> String,
    note: String? = null,
    newRuleExtra: JSONObject = JSONObject(),
    checkboxKey: String = "enableRule",
    applyAfter: Boolean = true,
    validateRule: ((JSONObject) -> String?)? = null,
    transformRule: ((JSONObject) -> JSONObject)? = null,
    /** Identity of a rule for the panel's duplicate check. */
    duplicateKey: ((JSONObject) -> String)? = null
) {
    val scope = rememberCoroutineScope()
    val rules = remember(cmd, checkboxKey) { mutableStateListOf<JSONObject>() }
    var loaded by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var loadedOk by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var status by remember(cmd, checkboxKey) { mutableStateOf<String?>(null) }
    var statusError by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var busy by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var confirmSave by remember(cmd, checkboxKey) { mutableStateOf(false) }
    var editingIndex by remember(cmd, checkboxKey) { mutableStateOf<Int?>(null) }
    var adding by remember(cmd, checkboxKey) { mutableStateOf(false) }
    val deletedSummaries = remember(cmd, checkboxKey) { mutableStateListOf<String>() }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(cmd, title, JSONObject().put("getfun", true))
            }
            // Missing/null datas = empty list (panel behaviour);
            // malformed datas (non-array/non-object entry) blocks saving.
            val datas = ModemClient.datasList(result.json)
            loadedOk = result.ok && result.json != null &&
                !ModemClient.hasErrorIndicators(result.json) &&
                rulesCheckboxOk(datas, checkboxKey)
            if (loadedOk && datas != null) {
                rules.clear()
                for (i in 0 until datas.length()) {
                    datas.optJSONObject(i)?.let { rules.add(it) }
                }
                deletedSummaries.clear()
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
        }
    }

    fun duplicateProblem(candidate: JSONObject, excludeIndex: Int?): String? {
        val keyOf = duplicateKey ?: return null
        val candidateKey = keyOf(candidate)
        val duplicate = rules.withIndex().any { (index, rule) ->
            index != excludeIndex && keyOf(rule) == candidateKey
        }
        return if (duplicate) {
            tr("قانون تکراری است؛ همین قانون قبلاً در لیست هست.")
        } else {
            null
        }
    }

    LaunchedEffect(cmd, checkboxKey) { load() }

    SectionCard(title) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (rules.isEmpty()) Text(tr("قانونی ثبت نشده است."), color = Muted)
        rules.forEachIndexed { index, rule ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Checkbox(
                    checked = checkboxValueOrDefault(rule.opt(checkboxKey)),
                    onCheckedChange = { checked ->
                        rules[index] = JSONObject(rule.toString())
                            .put(checkboxKey, checked)
                    },
                    enabled = loadedOk && !busy
                )
                Text(summary(rule), modifier = Modifier.weight(1f), fontSize = 14.sp)
                TextButton(
                    onClick = { editingIndex = index },
                    enabled = loadedOk && !busy
                ) { Text(tr("ویرایش")) }
                TextButton(
                    onClick = {
                        deletedSummaries.add(summary(rule))
                        rules.removeAt(index)
                    },
                    enabled = loadedOk && !busy
                ) { Text(tr("حذف"), color = Color(0xFFFCA5A5)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (rules.size >= 32) {
                        status = tr("حداکثر ۳۲ قانون می‌توان ثبت کرد؛ اول یک قانون را حذف کن.")
                        statusError = true
                    } else {
                        adding = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("افزودن قانون")) }
            Button(
                onClick = {
                    // Every loaded rule is validated before saving,
                    // not only the one last edited in the dialog.
                    val problem = rules.firstNotNullOfOrNull { rule ->
                        validateRule?.invoke(rule)
                    } ?: rules.withIndex().firstNotNullOfOrNull {
                        (index, rule) -> duplicateProblem(rule, index)
                    }
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirmSave = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("اعمال قانون‌ها")) }
            OutlinedButton(
                onClick = { scope.launch { load() } },
                enabled = !busy
            ) { Text(tr("خواندن دوباره")) }
        }
        if (note != null) Text(tr(note), color = Muted, fontSize = 13.sp)
    }

    val draft: JSONObject? = remember(adding, editingIndex) {
        when {
            adding -> JSONObject(newRuleExtra.toString()).apply {
                fields.forEach { put(it.key, it.defaultValue) }
                put(checkboxKey, true)
            }
            editingIndex != null && editingIndex!! in rules.indices ->
                rules[editingIndex!!]
            else -> null
        }
    }
    if (draft != null) {
        FwRuleEditDialog(
            title = title,
            fields = fields,
            rule = draft,
            validateRule = { edited ->
                validateRule?.invoke(edited)
                    ?: if (adding && rules.size >= 32) {
                        tr("حداکثر ۳۲ قانون می‌توان ثبت کرد؛ اول یک قانون را حذف کن.")
                    } else {
                        duplicateProblem(
                            edited,
                            if (adding) null else editingIndex
                        )
                    }
            },
            onDismiss = {
                // Cancel discards the draft; no empty rule is left behind.
                adding = false
                editingIndex = null
            },
            onSave = { edited ->
                if (adding) rules.add(edited)
                else editingIndex?.let { rules[it] = edited }
                adding = false
                editingIndex = null
            }
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال قانون‌های %s؟").format(tr(title)),
            text = if (deletedSummaries.isEmpty()) {
                tr("قانون‌ها روی مودم ذخیره و فیلتر دوباره اعمال می‌شود.")
            } else {
                tr("قانون‌ها روی مودم ذخیره و فیلتر دوباره اعمال می‌شود. این قانون‌ها حذف می‌شوند: %s")
                    .format(deletedSummaries.joinToString("; "))
            },
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                val problem = rules.firstNotNullOfOrNull { rule ->
                    validateRule?.invoke(rule)
                } ?: rules.withIndex().firstNotNullOfOrNull {
                    (index, rule) -> duplicateProblem(rule, index)
                }
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val datas = JSONArray()
                    rules.forEach { rule ->
                        val copy = JSONObject(rule.toString())
                        datas.put(transformRule?.invoke(copy) ?: copy)
                    }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            cmd, title,
                            JSONObject().put("success", true).put("datas", datas)
                        )
                    }
                    val saved = fwSuccessOne(save)
                    var ok = saved
                    var error = save.error
                    if (ok && applyAfter) {
                        val apply = withContext(Dispatchers.IO) {
                            client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                        }
                        ok = fwSuccessOne(apply)
                        if (!ok) error = apply.error
                    }
                    status = when {
                        ok -> tr("قانون‌ها اعمال شد.")
                        saved -> tr("قانون‌ها ذخیره شد ولی اعمال فیلتر ناموفق بود؛ ممکن است هنوز فعال نشده باشند.")
                        else -> error ?: tr("اعمال ناموفق بود")
                    }
                    statusError = !ok
                    if (saved) load(keepStatus = true) else busy = false
                }
            }
        )
    }
}

@Composable
private fun FwRuleEditDialog(
    title: String,
    fields: List<RuleField>,
    rule: JSONObject,
    validateRule: ((JSONObject) -> String?)?,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit
) {
    val values = remember(rule) {
        mutableStateListOf<String>().apply {
            fields.forEach { add(rule.optString(it.key, it.defaultValue)) }
        }
    }
    var error by remember(rule) { mutableStateOf<String?>(null) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusLine(error, true)
                fields.forEachIndexed { index, field ->
                    if (field.options.isNotEmpty()) {
                        AppDropdown(
                            label = field.label,
                            value = values[index],
                            options = field.options,
                            onChange = { values[index] = it }
                        )
                    } else {
                        OutlinedTextField(
                            value = values[index],
                            onValueChange = { values[index] = it },
                            label = { Text(tr(field.label)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val edited = JSONObject(rule.toString())
                fields.forEachIndexed { index, field ->
                    val raw = values[index].trim()
                    edited.put(
                        field.key,
                        if (field.key == "remark") raw
                        else Validators.normalizeDigits(raw)
                    )
                }
                val problem = validateRule?.invoke(edited)
                if (problem != null) error = problem else onSave(edited)
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
        }
    )
}


private fun fwNormalizeMac(raw: String): String? {
    // Strict panel format (pairs with :/- or 12 plain hex digits)
    // and a unicast device address: arbitrary groupings/spaces and
    // multicast/broadcast/zero MACs are rejected, not normalized.
    val text = Validators.normalizeDigits(raw).trim()
    return if (Validators.isValidUnicastMac(text)) {
        Validators.normalizeMac(text)
    } else {
        null
    }
}

private fun fwIpError(rule: JSONObject, key: String = "ip"): String? {
    val ip = Validators.normalizeDigits(rule.optString(key)).trim()
    val ippro = rule.optString("ippro").trim().uppercase()
    return when {
        ip.isBlank() -> tr("IP لازم است.")
        ippro !in listOf("IPV4", "IPV6") -> tr("نوع IP باید IPV4 یا IPV6 باشد.")
        ippro == "IPV4" && !Validators.isValidIpv4(ip) ->
            tr("IP درست نیست؛ مثل 192.168.70.50 وارد کن.")
        ippro == "IPV6" && !fwIsValidIpv6(ip) ->
            tr("IPv6 درست نیست.")
        else -> null
    }
}

/** Normalized identity part for duplicate checks. */
private fun fwDupPart(rule: JSONObject, key: String): String =
    Validators.normalizeDigits(rule.optString(key)).trim().lowercase()

// ------------------------------------------------------------ Firewall

@Composable
internal fun IpMacBindingCard(client: ModemClient) {
    FwRulesCard(
        client = client, cmd = 24, title = tr("اتصال IP به مک‌آدرس"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه، مثل 192.168.70.50")),
            RuleField("mac", tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")),
            RuleField("remark", tr("توضیح")),
            RuleField(
                "ippro", tr("نوع IP"), "IPV4",
                options = listOf("IPV4" to "IPv4", "IPV6" to "IPv6")
            )
        ),
        summary = { rule ->
            "${rule.optString("ip")} • ${rule.optString("mac")} ${rule.optString("remark")}"
        },
        note = tr("همین لیست برای رزرو IP ثابت هم استفاده می‌شود؛ قانون‌های رزرو را اینجا حذف نکن. حداکثر حدود ۳۲ قانون."),
        validateRule = { rule ->
            fwIpError(rule) ?: if (fwNormalizeMac(rule.optString("mac")) == null)
                tr("مک‌آدرس درست نیست؛ مثل AA:BB:CC:DD:EE:FF وارد کن.") else null
        },
        transformRule = { rule ->
            fwNormalizeMac(rule.optString("mac"))?.let { rule.put("mac", it) }
            rule.put("ippro", rule.optString("ippro").trim().uppercase())
            rule
        },
        duplicateKey = { rule ->
            listOf(
                fwDupPart(rule, "ip"),
                fwDupPart(rule, "ippro"),
                fwNormalizeMac(rule.optString("mac"))?.lowercase()
                    ?: fwDupPart(rule, "mac")
            ).joinToString("|")
        }
    )
}

@Composable
internal fun DdosCard(client: ModemClient) {
    FwFormCard(
        client,
        FormSpec(
            title = tr("محافظت DDOS"),
            cmd = 275,
            fields = listOf(
                FField("ddosSwich", tr("محافظت DDOS روشن باشد"), FType.SWITCH),
                FField("ackFloodSwich", tr("محافظت ACK Flood"), FType.SWITCH)
            ),
            note = tr("جلوی حمله‌های سیل‌آسا (flood) به مودم را می‌گیرد.")
        ),
        loadedCheck = { it.fwHasValue("ddosSwich") }
    )
}

@Composable
internal fun SpeedLimitCard(client: ModemClient) {
    FwRulesCard(
        client = client, cmd = 25, title = tr("محدودیت سرعت بر اساس IP"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه، مثل 192.168.70.50")),
            RuleField("maxSpeed", tr("حداکثر سرعت (کیلوبایت بر ثانیه، ۱ تا ۱۰۰۰۰)"), "1024"),
            RuleField("remark", tr("توضیح")),
            RuleField(
                "ippro", tr("نوع IP"), "IPV4",
                options = listOf("IPV4" to "IPv4", "IPV6" to "IPv6")
            )
        ),
        summary = { rule ->
            tr("%s • حداکثر %s kB/s %s").format(
                rule.optString("ip"),
                rule.optString("maxSpeed"),
                rule.optString("remark")
            )
        },
        note = tr("سرعت اینترنت آن IP محدود می‌شود؛ واحد این بخش کیلوبایت بر ثانیه است. حداکثر ۳۲ قانون."),
        validateRule = { rule ->
            val speed = Validators.normalizeDigits(rule.optString("maxSpeed"))
                .trim().toIntOrNull()
            fwIpError(rule) ?: if (speed == null || speed !in 1..10000)
                tr("حداکثر سرعت باید عددی بین ۱ تا ۱۰۰۰۰ باشد.") else null
        },
        transformRule = { rule ->
            // Panel also carries numeric `speed` alongside maxSpeed.
            Validators.normalizeDigits(rule.optString("maxSpeed"))
                .trim().toIntOrNull()?.let {
                    rule.put("speed", it)
                }
            rule.put("ippro", rule.optString("ippro").trim().uppercase())
            rule
        },
        duplicateKey = { rule ->
            listOf(fwDupPart(rule, "ippro"), fwDupPart(rule, "ip"))
                .joinToString("|")
        }
    )
}

@Composable
internal fun GameAccelCard(client: ModemClient) {
    FwRulesCard(
        client = client, cmd = 506, title = tr("شتاب‌دهنده‌ی ترافیک بازی"),
        fields = listOf(
            RuleField("destIp", tr("IP سرور بازی (مقصد)")),
            RuleField("remark", tr("توضیح، مثل اسم بازی")),
            RuleField(
                "ippro", tr("نوع IP"), "IPV4",
                options = listOf("IPV4" to "IPv4", "IPV6" to "IPv6")
            )
        ),
        summary = { rule ->
            "${rule.optString("destIp")} ${rule.optString("remark")}"
        },
        note = tr("ترافیک به IP سرور بازی در اولویت قرار می‌گیرد تا پینگ و لگ کمتر شود. حداکثر ۳۲ قانون."),
        validateRule = { rule -> fwIpError(rule, "destIp") },
        transformRule = { rule ->
            rule.put("ippro", rule.optString("ippro").trim().uppercase())
            rule
        },
        duplicateKey = { rule ->
            listOf(fwDupPart(rule, "ippro"), fwDupPart(rule, "destIp"))
                .joinToString("|")
        }
    )
}

@Composable
internal fun RemoteWebCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember("remoteWeb") { mutableStateOf(false) }
    var loadedOk by remember("remoteWeb") { mutableStateOf(false) }
    var httpType by remember("remoteWeb") { mutableStateOf("") }
    var port by remember("remoteWeb") { mutableStateOf("") }
    var status by remember("remoteWeb") { mutableStateOf<String?>(null) }
    var statusError by remember("remoteWeb") { mutableStateOf(false) }
    var busy by remember("remoteWeb") { mutableStateOf(false) }
    var confirm by remember("remoteWeb") { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(334, tr("دسترسی از راه دور به پنل"))
            }
            val json = result.json
            val type = json?.optString("http_type").orEmpty()
            // http_type plus the matching port field are both required.
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                json.fwHasValue("http_type") &&
                json.fwHasValue(
                    if (type == "2") "remoteHttpsPort" else "remotePort"
                )
            if (loadedOk && json != null) {
                httpType = type
                port = if (httpType == "2") {
                    json.optString("remoteHttpsPort")
                } else {
                    json.optString("remotePort")
                }
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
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
            when (httpType) { "2" -> "HTTPS"; "1", "0", "" -> "HTTP"; else -> tr("HTTP (نوع %s پنل)").format(httpType) }
        )
        ExtraTextField(
            if (httpType == "2") tr("پورت HTTPS از راه دور (۱ تا ۶۵۵۳۵)")
            else tr("پورت HTTP از راه دور (۱ تا ۶۵۵۳۵)"),
            port, onChange = { port = it }
        )
        Text(
            tr("این پورت برای باز کردن پنل مودم از بیرون خانه است؛ فقط وقتی لازم داری عوضش کن. با CGNAT اپراتور، از اینترنت به این پورت نمی‌رسی و باز کردنش هم خطر امنیتی دارد."),
            color = Muted, fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val portNum = Validators.parseUnsignedInt(port)
                    if (portNum == null || portNum !in 1..65535) {
                        status = tr("پورت باید عددی بین ۱ تا ۶۵۵۳۵ باشد.")
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی پورت دسترسی از راه دور؟"),
            text = tr("هشدار امنیتی: این پورت پنل مودم را از بیرون خانه باز می‌کند. مطمئنی؟"),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val portNum = Validators.parseUnsignedInt(port)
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
                    val saveOk = fwSuccessOne(save)
                    val applied = if (saveOk) applyFilterExtra(client) else false
                    val ok = saveOk && applied
                    status = when {
                        ok -> tr("ذخیره شد.")
                        saveOk -> tr("ذخیره شد ولی اعمال فیلتر ناموفق بود؛ تنظیم روی مودم ثبت شده ولی ممکن است هنوز فعال نشده باشد.")
                        else -> save.error ?: tr("ذخیره ناموفق بود")
                    }
                    statusError = !ok
                    if (saveOk) load(keepStatus = true) else busy = false
                }
            }
        )
    }
}

/**
 * Access control (cmd 345) load gate vs omitted fields: capture
 * 2026-12-28 sends all 4 switches + 20 IP fields (blank while
 * off), but omitted IP fields / switches are a normal off/
 * empty state, not a failed read. Present values must be
 * scalar and switches known; at least one switch must be
 * present so an empty/error-shaped reply never enables saving.
 */
internal fun accessControlLoadOk(json: JSONObject?): Boolean {
    if (json == null || ModemClient.hasErrorIndicators(json)) {
        return false
    }
    val switchKeys = listOf(
        "enable_web_login_from_lan_sw", "enable_icmp_from_lan_sw",
        "enable_web_login_from_wan_sw", "enable_icmp_from_wan_sw"
    )
    val ipPrefixes = listOf(
        "lan_ip_for_web_login_", "lan_ip_for_icmp_",
        "wan_ip_for_web_login_", "wan_ip_for_icmp_"
    )
    if (switchKeys.none { ModemClient.present(json, it) }) return false
    val switchesOk = switchKeys.all { key ->
        !ModemClient.present(json, key) ||
            isKnownSwitchValue(json.opt(key)) ||
            (json.opt(key) as? String)?.isBlank() == true
    }
    val ipsOk = ipPrefixes.all { prefix ->
        (0..4).all { i ->
            val key = prefix + i
            !ModemClient.present(json, key) ||
                isScalarFieldValue(json.opt(key))
        }
    }
    return switchesOk && ipsOk
}

/**
 * Access-control payload preserving omissions: a field the
 * modem did not send is only posted when the user actually
 * turned its switch on / filled its IP, never as an invented
 * blank/"0" over a stored value.
 */
internal fun accessControlPayload(
    loaded: JSONObject?,
    switchKeys: List<String>,
    switches: List<Boolean>,
    ipPrefixes: List<String>,
    ips: List<List<String>>
): JSONObject {
    val payload = JSONObject()
    switchKeys.forEachIndexed { index, key ->
        val present = loaded != null && ModemClient.present(loaded, key)
        if (present || switches[index]) {
            payload.put(key, if (switches[index]) "1" else "0")
        }
    }
    ipPrefixes.forEachIndexed { index, prefix ->
        ips[index].forEachIndexed { i, ip ->
            val key = prefix + i
            val present = loaded != null &&
                ModemClient.present(loaded, key)
            if (present || ip.isNotBlank()) payload.put(key, ip)
        }
    }
    return payload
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
    var loadedOk by remember("accessControl") { mutableStateOf(false) }
    val switches = remember("accessControl") { mutableStateListOf(false, false, false, false) }
    val allIps = remember("accessControl") { mutableStateListOf(*Array(20) { "" }) }
    var preserved by remember("accessControl") { mutableStateOf(JSONObject()) }
    var status by remember("accessControl") { mutableStateOf<String?>(null) }
    var statusError by remember("accessControl") { mutableStateOf(false) }
    var busy by remember("accessControl") { mutableStateOf(false) }
    var confirm by remember("accessControl") { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(345, tr("کنترل دسترسی"))
            }
            val json = result.json
            loadedOk = result.ok && accessControlLoadOk(json)
            if (loadedOk && json != null) {
                preserved = JSONObject(json.toString())
                switchKeys.forEachIndexed { index, key ->
                    switches[index] = json.fwSwitchOn(key)
                }
                ipPrefixes.forEachIndexed { index, prefix ->
                    (0..4).forEach { i -> allIps[index * 5 + i] = json.optString(prefix + i) }
                }
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
        }
    }

    fun rowIps(index: Int): List<String> =
        (0..4).map { Validators.normalizeDigits(allIps[index * 5 + it]).trim() }

    fun validate(): String? {
        for (index in ipPrefixes.indices) {
            val ips = rowIps(index).filter { it.isNotEmpty() }
            if (ips.any { !fwIsValidIpOrEmpty(it) } ||
                ips.map { it.lowercase() }.distinct().size != ips.size
            ) {
                return tr("IPهای ردیف %s درست نیستند یا تکراری‌اند؛ هر IP باید خالی یا یک IPv4 یا IPv6 معتبر باشد و در یک ردیف تکرار نشود.")
                    .format(index + 1)
            }
        }
        return null
    }

    LaunchedEffect("accessControl") { load() }

    SectionCard(tr("کنترل دسترسی")) {
        StatusLine(status, statusError)
        if (!loaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        rowLabels.forEachIndexed { index, label ->
            ExtraSwitchRow(label, switches[index]) { switches[index] = it }
            (0..4).forEach { i ->
                ExtraTextField(
                    tr("IP %s این ردیف (اختیاری)").format(i + 1),
                    allIps[index * 5 + i]
                ) { allIps[index * 5 + i] = it }
            }
        }
        Text(
            tr("هشدار: اگر ردیف اول را بدون IP روشن کنی، ورود همه‌ی دستگاه‌های خانه به پنل بسته می‌شود."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val problem = validate()
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        val forbidAll = switches[0] && rowIps(0).all { it.isBlank() }
        ConfirmDialog(
            title = tr("ذخیره‌ی کنترل دسترسی؟"),
            text = if (forbidAll)
                tr("ردیف اول بدون IP روشن است؛ ورود همه‌ی دستگاه‌های خانه به پنل بسته می‌شود. مطمئنی؟")
            else tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val problem = validate()
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val payload = accessControlPayload(
                        preserved, switchKeys, switches.toList(),
                        ipPrefixes,
                        ipPrefixes.indices.map { rowIps(it) }
                    )
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(345, tr("کنترل دسترسی"), payload)
                    }
                    val saveOk = fwSuccessOne(save)
                    val applied = if (saveOk) applyFilterExtra(client) else false
                    val ok = saveOk && applied
                    status = when {
                        ok -> tr("ذخیره شد.")
                        saveOk -> tr("ذخیره شد ولی اعمال فیلتر ناموفق بود؛ تنظیم روی مودم ثبت شده ولی ممکن است هنوز فعال نشده باشد.")
                        else -> save.error ?: tr("ذخیره ناموفق بود")
                    }
                    statusError = !ok
                    if (saveOk) load(keepStatus = true) else busy = false
                }
            }
        )
    }
}

@Composable
internal fun AclCard(client: ModemClient) {
    FwRulesCard(
        client = client, cmd = 31, title = tr("فیلتر ACL"),
        fields = listOf(
            RuleField(
                "protocol", tr("پروتکل"), "ALL",
                options = listOf(
                    "ALL" to "ALL", "TCP" to "TCP", "UDP" to "UDP"
                )
            ),
            RuleField("srcIp", tr("IP مبدأ")),
            RuleField("destIp", tr("IP مقصد")),
            RuleField("remark", tr("توضیح")),
            RuleField(
                "ippro", tr("نوع IP"), "IPV4",
                options = listOf("IPV4" to "IPv4", "IPV6" to "IPv6")
            ),
            RuleField(
                "enableLink", tr("عمل قانون"), "true",
                options = listOf("true" to "قبول", "false" to "رد")
            )
        ),
        summary = { rule ->
            "${rule.optString("protocol")} ${rule.optString("srcIp")} " +
                "→ ${rule.optString("destIp")} ${rule.optString("remark")}"
        },
        note = tr("عمل هر قانون قبول یا رد است. حداکثر ۳۲ قانون."),
        newRuleExtra = JSONObject().put("enableLink", true),
        validateRule = { rule ->
            when {
                rule.optString("protocol").trim().uppercase() !in
                    listOf("ALL", "TCP", "UDP") ->
                    tr("پروتکل باید ALL یا TCP یا UDP باشد.")
                rule.optString("srcIp").isBlank() ||
                    rule.optString("destIp").isBlank() ->
                    tr("IP مبدأ و مقصد لازم است.")
                rule.optString("ippro").trim().uppercase() !in
                    listOf("IPV4", "IPV6") ->
                    tr("نوع IP باید IPV4 یا IPV6 باشد.")
                else -> fwIpError(rule, "srcIp") ?: fwIpError(rule, "destIp")
            }
        },
        transformRule = { rule ->
            rule.put(
                "protocol",
                rule.optString("protocol").trim().uppercase()
            )
            rule.put("ippro", rule.optString("ippro").trim().uppercase())
            rule.put(
                "enableLink",
                checkboxValueOrDefault(rule.opt("enableLink"))
            )
            rule
        },
        duplicateKey = { rule ->
            listOf(
                fwDupPart(rule, "protocol"),
                fwDupPart(rule, "ippro"),
                fwDupPart(rule, "srcIp"),
                fwDupPart(rule, "destIp")
            ).joinToString("|")
        }
    )
}

@Composable
internal fun StaticArpCard(client: ModemClient) {
    FwRulesCard(
        client = client, cmd = 83, title = tr("اتصال ثابت ARP"),
        fields = listOf(
            RuleField("ip", tr("IP دستگاه، مثل 192.168.70.50")),
            RuleField("mac", tr("مک‌آدرس، مثل AA:BB:CC:DD:EE:FF")),
            RuleField("remark", tr("توضیح")),
            RuleField(
                "ippro", tr("نوع IP"), "IPV4",
                options = listOf("IPV4" to "IPv4", "IPV6" to "IPv6")
            )
        ),
        summary = { rule ->
            "${rule.optString("ip")} • ${rule.optString("mac")} ${rule.optString("remark")}"
        },
        note = tr("IP را به‌صورت ثابت به مک‌آدرس گره می‌زند تا دستگاه دیگری آن IP را نگیرد. حداکثر ۳۲ قانون."),
        validateRule = { rule ->
            fwIpError(rule) ?: if (fwNormalizeMac(rule.optString("mac")) == null)
                tr("مک‌آدرس درست نیست؛ مثل AA:BB:CC:DD:EE:FF وارد کن.") else null
        },
        transformRule = { rule ->
            fwNormalizeMac(rule.optString("mac"))?.let { rule.put("mac", it) }
            rule.put("ippro", rule.optString("ippro").trim().uppercase())
            rule
        },
        duplicateKey = { rule ->
            listOf(
                fwDupPart(rule, "ippro"),
                fwNormalizeMac(rule.optString("mac"))?.lowercase()
                    ?: fwDupPart(rule, "mac"),
                fwDupPart(rule, "ip")
            ).joinToString("|")
        }
    )
}

@Composable
internal fun DefaultFilterCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember("defaultFilter") { mutableStateOf(false) }
    var loadedOk by remember("defaultFilter") { mutableStateOf(false) }
    var acceptAll by remember("defaultFilter") { mutableStateOf(true) }
    var loadedAcceptAll by remember("defaultFilter") { mutableStateOf<Boolean?>(null) }
    var status by remember("defaultFilter") { mutableStateOf<String?>(null) }
    var statusError by remember("defaultFilter") { mutableStateOf(false) }
    var busy by remember("defaultFilter") { mutableStateOf(false) }
    var confirm by remember("defaultFilter") { mutableStateOf(false) }
    // Set when the save chain stopped halfway; the same selection must
    // stay retryable even though cmd 28 may already report the new value.
    var partialFailure by remember("defaultFilter") { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(28, tr("رفتار پیش‌فرض فیلترها"))
            }
            val json = result.json
            val datas = json?.optJSONArray("datas")
            val first = datas?.optJSONObject(0)
            // No datas at all (missing/null/empty) is a legitimate
            // panel state: its client value defaults to "1"
            // (acceptAll), so saving stays enabled with that default.
            // A present-but-malformed datas, or an entry without a
            // real acceptAll value, still blocks saving.
            val datasMissingOrEmpty = json != null &&
                (!json.has("datas") || json.isNull("datas") ||
                    (datas != null && datas.length() == 0))
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                (datasMissingOrEmpty ||
                    (first != null && first.has("acceptAll") &&
                        !first.isNull("acceptAll") &&
                        parseAcceptAll(first.opt("acceptAll")) != null))
            if (loadedOk) {
                acceptAll = if (datasMissingOrEmpty) {
                    true // panel default "1"
                } else {
                    parseAcceptAll(first?.opt("acceptAll")) ?: true
                }
                loadedAcceptAll = acceptAll
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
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
            tr("این انتخاب برای فیلتر IP/مک، فیلتر سایت و فیلتر مک با هم ذخیره می‌شود. مثل پنل وب، جهت قبول/رد قانون‌های موجود هم با این انتخاب هماهنگ می‌شود."),
            color = Muted, fontSize = 13.sp
        )
        Text(
            tr("هشدار: جهت قبول/رد این گزینه روی این فریمور تأیید نشده است؛ برچسب‌های پنل وب وارونه به نظر می‌رسند و ممکن است نتیجه برعکس چیزی باشد که اینجا نشان داده می‌شود. بعد از ذخیره حتماً روی یک دستگاه تست کن."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (loadedAcceptAll == acceptAll && !partialFailure) {
                        status = tr("تغییری نکرده است؛ چیزی ذخیره نشد.")
                        statusError = false
                    } else {
                        confirm = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("ذخیره")) }
            OutlinedButton(onClick = { scope.launch { load() } }, enabled = !busy) {
                Text(tr("خواندن دوباره"))
            }
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("ذخیره‌ی رفتار پیش‌فرض فیلترها؟"),
            text = tr(
                "%s هشدار: جهت قبول/رد روی این فریمور تأیید نشده است و ممکن است برعکس چیزی باشد که نشان داده می‌شود؛ بعد از ذخیره حتماً روی یک دستگاه تست کن."
            ).format(
                if (acceptAll) tr("ترافیک بدون قانون قبول می‌شود.")
                else tr("ترافیک بدون قانون رد می‌شود؛ ممکن است اینترنت دستگاه‌ها قطع شود.")
            ),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                if (loadedAcceptAll == acceptAll && !partialFailure) {
                    status = tr("تغییری نکرده است؛ چیزی ذخیره نشد.")
                    statusError = false
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    // Read every existing rule list first; if any read fails,
                    // abort before changing anything on the modem.
                    val ruleCmds = listOf(23, 32, 21, 26)
                    val ruleLists = mutableMapOf<Int, JSONArray>()
                    var ok = true
                    var error: String? = null
                    var errorUnsupported = false
                    for (cmd in ruleCmds) {
                        val result = withContext(Dispatchers.IO) {
                            client.getCmd(
                                cmd, tr("رفتار پیش‌فرض فیلترها"),
                                JSONObject().put("getfun", true)
                            )
                        }
                        // Malformed datas (non-array / non-object entry)
                        // or any error indicator blocks the whole chain
                        // before anything is written: treating it as an
                        // empty list would wipe that rule list on save.
                        val datas = ModemClient.datasList(result.json)
                        if (!result.ok || result.json == null ||
                            ModemClient.hasErrorIndicators(result.json) ||
                            datas == null
                        ) {
                            ok = false
                            error = result.error ?: tr(
                                "فهرست قانون‌ها مورد نامعتبر دارد؛ ذخیره غیرفعال است"
                            )
                            errorUnsupported = result.unsupported
                            break
                        }
                        // Copy: enableLink is edited before posting, and
                        // the loaded answer must not be mutated in place.
                        ruleLists[cmd] = JSONArray(datas.toString())
                    }
                    // 28/29 take boolean acceptAll; the MAC path (30) takes
                    // the strings "true"/"false", exactly like the panel.
                    fun datasBool(): JSONArray = JSONArray()
                        .put(
                            JSONObject().put("enableRule", true)
                                .put("acceptAll", acceptAll).put("ippro", "IPV4")
                        )
                        .put(
                            JSONObject().put("enableRule", true)
                                .put("acceptAll", acceptAll).put("ippro", "IPV6")
                        )
                    fun datasString(): JSONArray = JSONArray()
                        .put(
                            JSONObject().put("enableRule", true)
                                .put("acceptAll", acceptAll.toString())
                                .put("ippro", "IPV4")
                        )
                        .put(
                            JSONObject().put("enableRule", true)
                                .put("acceptAll", acceptAll.toString())
                                .put("ippro", "IPV6")
                        )
                    var appliedSteps = 0
                    suspend fun postDefault(cmd: Int, datas: JSONArray) {
                        if (!ok) return
                        val save = withContext(Dispatchers.IO) {
                            client.postCmd(
                                cmd, tr("رفتار پیش‌فرض فیلترها"),
                                JSONObject().put("success", true)
                                    .put("datas", datas)
                            )
                        }
                        // cmd 30's panel page does not check a success field.
                        val stepOk = if (cmd == 30) {
                            save.ok && save.json != null &&
                                !ModemClient.hasErrorIndicators(save.json)
                        } else fwSuccessOne(save)
                        if (stepOk) {
                            appliedSteps++
                        } else {
                            ok = false
                            error = save.error
                        }
                    }
                    if (ok) {
                        postDefault(28, datasBool())
                        postDefault(30, datasString())
                        postDefault(29, datasBool())
                    }
                    // Invert enableLink on existing rules like the panel:
                    // acceptAll=true -> enableLink=false, and vice versa.
                    if (ok) {
                        for (cmd in ruleCmds) {
                            val datas = ruleLists[cmd] ?: JSONArray()
                            if (datas.length() == 0) continue
                            for (i in 0 until datas.length()) {
                                datas.optJSONObject(i)
                                    ?.put("enableLink", !acceptAll)
                            }
                            val save = withContext(Dispatchers.IO) {
                                client.postCmd(
                                    cmd, tr("رفتار پیش‌فرض فیلترها"),
                                    JSONObject().put("success", true)
                                        .put("datas", datas)
                                )
                            }
                            if (fwSuccessOne(save)) {
                                appliedSteps++
                            } else {
                                ok = false
                                error = save.error
                                break
                            }
                        }
                    }
                    if (ok) {
                        ok = applyFilterExtra(client)
                        if (!ok) appliedSteps++
                    }
                    if (ok) {
                        partialFailure = false
                        status = tr("ذخیره شد.")
                    } else if (appliedSteps > 0) {
                        partialFailure = true
                        status = tr("بخشی از زنجیره‌ی ذخیره انجام شد و بقیه ناموفق بود؛ همان انتخاب را دوباره ذخیره کن تا کامل شود.")
                    } else {
                        status = error ?: tr("ذخیره ناموفق بود")
                    }
                    statusError = !ok &&
                        !(errorUnsupported && appliedSteps == 0)
                    if (ok || appliedSteps > 0) {
                        load(keepStatus = true)
                    } else {
                        busy = false
                    }
                }
            }
        )
    }
}


// ------------------------------------------------------------ Management

@Composable
internal fun UsernameCard(
    client: ModemClient,
    onLoggedOut: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var oldUsername by remember("username") { mutableStateOf("") }
    var newUsername by remember("username") { mutableStateOf("") }
    var confirmName by remember("username") { mutableStateOf("") }
    var targetAccount by remember("username") { mutableStateOf("3") }
    var status by remember("username") { mutableStateOf<String?>(null) }
    var statusError by remember("username") { mutableStateOf(false) }
    var busy by remember("username") { mutableStateOf(false) }
    var confirm by remember("username") { mutableStateOf(false) }

    fun validate(): String? {
        val name = newUsername.trim()
        return when {
            client.level !in setOf("1", "2", "3") ->
                tr("سطح دسترسی نامشخص است؛ تغییر نام کاربری غیرفعال است.")
            name.length !in 2..20 ->
                tr("نام کاربری باید ۲ تا ۲۰ حرف باشد.")
            // Panel CheckUtil.checkCN-like rule: no spaces or specials.
            name.any { !(it.isLetterOrDigit() || it == '_' || it == '-' || it == '.') } ->
                tr("نام کاربری نباید فاصله یا نویسه‌ی خاص داشته باشد؛ فقط حرف، عدد، خط تیره، زیرخط و نقطه مجاز است.")
            name != confirmName.trim() ->
                tr("تکرار نام کاربری با نام جدید یکی نیست.")
            client.level == "3" && oldUsername.isBlank() ->
                tr("نام کاربری فعلی را وارد کن.")
            else -> null
        }
    }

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
        if (client.level !in setOf("1", "2", "3")) {
            Text(
                tr("سطح دسترسی نامشخص است؛ تغییر نام کاربری غیرفعال است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        Button(
            onClick = {
                val problem = validate()
                if (problem != null) {
                    status = problem
                    statusError = true
                } else {
                    confirm = true
                }
            },
            enabled = !busy && client.level in setOf("1", "2", "3")
        ) {
            Text(tr("تغییر نام کاربری"))
        }
    }

    if (confirm) {
        val targetLabel = when {
            client.level == "3" -> tr("حساب خودت")
            client.level == "1" && targetAccount == "2" -> tr("مدیر (admin)")
            else -> tr("کاربر عادی")
        }
        ConfirmDialog(
            title = tr("تغییر نام کاربری پنل؟"),
            text = tr("نام کاربری «%s» برای حساب %s ثبت می‌شود؛ برای ورود بعدی باید با همین نام وارد شوی. مطمئنی؟")
                .format(newUsername.trim(), targetLabel),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                val name = newUsername.trim()
                val problem = validate()
                when {
                    problem != null -> {
                        status = problem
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
                            val message = result.json?.optString("message").orEmpty()
                            val ok = result.ok && message == "success"
                            if (result.uncertain) {
                                // Request sent, answer lost: the rename
                                // may already be applied, like the
                                // password-change case. Update the
                                // login prefill (own account only) and
                                // log out so the next login uses the
                                // possibly-new username, never a stale
                                // prefill with no explanation.
                                if (client.level == "3") {
                                    val ctx = context
                                    val chosen = name
                                    kotlinx.coroutines.withContext(
                                        kotlinx.coroutines.Dispatchers.IO
                                    ) { SecureStore(ctx).username = chosen }
                                }
                                busy = false
                                onLoggedOut(
                                    if (client.level == "3") {
                                        tr("پاسخ مودم نرسید؛ ممکن است نام کاربری عوض شده باشد. با نام کاربری جدید وارد شو.")
                                    } else {
                                        tr("پاسخ مودم نرسید؛ ممکن است نام کاربری حساب انتخاب‌شده عوض شده باشد. دوباره وارد شو و بررسی کن.")
                                    }
                                )
                                return@launch
                            }
                            busy = false
                            status = when {
                                ok -> tr("نام کاربری عوض شد؛ دفعه‌ی بعد با نام جدید وارد شو.")
                                message == "-1" -> tr("این نام کاربری قبلاً استفاده شده است.")
                                message == "passwd username" ->
                                    tr("نام کاربری فعلی درست نیست.")
                                else -> result.error ?: tr("تغییر نام کاربری ناموفق بود")
                            }
                            statusError = !ok
                            if (ok && client.level == "3") {
                                // Own account renamed: keep login prefill in
                                // sync (trimmed). Renaming another account
                                // (level 1/2) must not change the prefill.
                                val ctx = context
                                val chosen = name
                                kotlinx.coroutines.withContext(
                                    kotlinx.coroutines.Dispatchers.IO
                                ) { SecureStore(ctx).username = chosen }
                                oldUsername = ""
                                newUsername = ""
                                confirmName = ""
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
internal fun SystemSwitchesCard(client: ModemClient) {
    FwFormCard(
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
        ),
        loadedCheck = { json ->
            json.fwHasValue("modemLogSwitch") && json.fwHasField("outputMode")
        },
        buildPayload = { values, _ ->
            val payload = JSONObject().put(
                "modemLogSwitch",
                if (values["modemLogSwitch"] == "1") "1" else "0"
            )
            if (values["modemLogSwitch"] == "1") {
                payload.put(
                    "outputMode",
                    values["outputMode"].orEmpty().ifEmpty { "0" }
                )
            }
            payload
        }
    )
    FwFormCard(
        client,
        FormSpec(
            title = tr("دسترسی ADB"),
            cmd = 237,
            fields = listOf(FField("adbSwitch", tr("ADB روشن باشد"), FType.SWITCH)),
            note = tr("خطرناک: ADB دسترسی عمیق به سیستم مودم می‌دهد؛ فقط برای عیب‌یابی روشنش کن و بعد خاموشش کن.")
        ),
        loadedCheck = { it.fwHasValue("adbSwitch") },
        confirmTextFor = { values ->
            if (values["adbSwitch"] == "1") {
                tr("هشدار: ADB روشن می‌شود و دسترسی عمیق به سیستم مودم می‌دهد؛ هر دستگاهی در شبکه ممکن است به آن برسد. فقط برای عیب‌یابی روشنش کن و بعد خاموشش کن. مطمئنی؟")
            } else {
                tr("ADB خاموش می‌شود.")
            }
        }
    )
    FwFormCard(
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
        ),
        loadedCheck = { it.fwHasValue("sysUnormalRebootSwitch") }
    )
    FwFormCard(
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
        ),
        loadedCheck = { json ->
            json.fwHasValue("lights_out_sw") &&
                json.fwHasValue("lights_out_start_hour") &&
                json.fwHasValue("lights_out_start_min") &&
                json.fwHasValue("lights_out_end_hour") &&
                json.fwHasValue("lights_out_end_min")
        },
        validator = { values ->
            // Turning the schedule off is never blocked by times.
            if (values["lights_out_sw"] != "1") null
            else fwRangeError(values, "lights_out_start_hour", "ساعت شروع", 0..23)
                ?: fwRangeError(values, "lights_out_start_min", "دقیقه‌ی شروع", 0..59)
                ?: fwRangeError(values, "lights_out_end_hour", "ساعت پایان", 0..23)
                ?: fwRangeError(values, "lights_out_end_min", "دقیقه‌ی پایان", 0..59)
        },
        buildPayload = { values, loaded ->
            // Panel always sends all fields; turning off preserves
            // the loaded times instead of half-edited ones.
            val on = values["lights_out_sw"] == "1"
            val payload = JSONObject().put(
                "lights_out_sw", if (on) "1" else "0"
            )
            listOf(
                "lights_out_start_hour", "lights_out_start_min",
                "lights_out_end_hour", "lights_out_end_min"
            ).forEach { key ->
                payload.put(
                    key,
                    if (on) {
                        Validators.normalizeDigits(values[key].orEmpty()).trim()
                    } else {
                        loaded?.optString(key).orEmpty()
                    }
                )
            }
            payload
        }
    )
    FwFormCard(
        client,
        FormSpec(
            title = tr("دسترسی SSH"),
            cmd = 409,
            fields = listOf(FField("ssh", tr("SSH روشن باشد"), FType.SWITCH)),
            note = tr("خطرناک: SSH درِ ورود به خط فرمان مودم است؛ روشن ماندنش خطر امنیتی دارد.")
        ),
        loadedCheck = { it.fwHasValue("ssh") },
        confirmTextFor = { values ->
            if (values["ssh"] == "1") {
                tr("هشدار: SSH روشن می‌شود و درِ ورود به خط فرمان مودم باز می‌شود؛ روشن ماندنش خطر امنیتی دارد. مطمئنی؟")
            } else {
                tr("SSH خاموش می‌شود.")
            }
        }
    )
    FwFormCard(
        client,
        FormSpec(
            title = tr("دسترسی Telnet"),
            cmd = 234,
            fields = listOf(FField("telnet_orca", tr("Telnet روشن باشد"), FType.SWITCH)),
            note = tr("خطرناک و ناامن: Telnet رمز را بدون رمزنگاری می‌فرستد؛ خاموش بماند بهتر است.")
        ),
        loadedCheck = { it.fwHasValue("telnet_orca") },
        confirmTextFor = { values ->
            if (values["telnet_orca"] == "1") {
                tr("هشدار جدی: Telnet روشن می‌شود و رمز را بدون رمزنگاری می‌فرستد؛ هر کسی در مسیر شبکه می‌تواند آن را ببیند. مطمئنی؟")
            } else {
                tr("Telnet خاموش می‌شود.")
            }
        }
    )
    FwFormCard(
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
        ),
        loadedCheck = { json ->
            json.fwHasValue("backup_time") && json.fwHasValue("comm_level")
        },
        numericKeys = setOf("backup_time"),
        validator = { values ->
            fwRangeError(values, "backup_time", "فاصله‌ی پشتیبان‌گیری", 1..10080)
        },
        successCheck = {
            ModemClient.strictSuccessBase(it) &&
                it.json?.optString("sendInfo") == "0"
        }
    )
    FwFormCard(
        client,
        FormSpec(
            title = tr("لاگ TR-069"),
            cmd = 268,
            fields = listOf(FField("switch", tr("لاگ TR-069 روشن باشد"), FType.SWITCH))
        ),
        loadedCheck = { it.fwHasValue("switch") }
    )
}

@Composable
internal fun DstCard(client: ModemClient) {
    FwFormCard(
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
        ),
        loadedCheck = { json ->
            json.fwHasValue("dst_switch") &&
                (!json.fwSwitchOn("dst_switch") ||
                    listOf(
                        "dst_start_mon", "dst_start_day", "dst_start_hour",
                        "dst_end_mon", "dst_end_day", "dst_end_hour"
                    ).all { json.fwHasValue(it) })
        },
        validator = { values ->
            fun num(key: String): Int? =
                Validators.normalizeDigits(values[key].orEmpty()).trim()
                    .toIntOrNull()
            fun validMonthDay(monthKey: String, dayKey: String): Boolean {
                val month = num(monthKey) ?: return false
                val day = num(dayKey) ?: return false
                val monthLengths = listOf(
                    31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31
                )
                return month in 1..12 && day in 1..monthLengths[month - 1]
            }
            if (values["dst_switch"] != "1") null
            else fwRangeError(values, "dst_start_mon", "ماه شروع", 1..12)
                ?: fwRangeError(values, "dst_start_day", "روز شروع", 1..31)
                ?: fwRangeError(values, "dst_start_hour", "ساعت شروع", 1..24)
                ?: fwRangeError(values, "dst_end_mon", "ماه پایان", 1..12)
                ?: fwRangeError(values, "dst_end_day", "روز پایان", 1..31)
                ?: fwRangeError(values, "dst_end_hour", "ساعت پایان", 1..24)
                ?: if (!validMonthDay("dst_start_mon", "dst_start_day") ||
                    !validMonthDay("dst_end_mon", "dst_end_day")
                ) {
                    tr("روز انتخاب‌شده در آن ماه وجود ندارد؛ مثلاً ۳۱ فوریه معتبر نیست.")
                } else {
                    null
                }
        },
        successCheck = { fwSuccessTruthy(it) },
        buildPayload = { values, _ ->
            val payload = JSONObject().put(
                "dst_switch",
                if (values["dst_switch"] == "1") "1" else "0"
            )
            if (values["dst_switch"] == "1") {
                // Panel sends DST fields as numbers. The validator has
                // already rejected anything unparsable, so nothing is
                // silently dropped here.
                listOf(
                    "dst_start_mon", "dst_start_day", "dst_start_hour",
                    "dst_end_mon", "dst_end_day", "dst_end_hour"
                ).forEach { key ->
                    val parsed = Validators.normalizeDigits(
                        values[key].orEmpty()
                    ).trim().toIntOrNull()
                    if (parsed != null) payload.put(key, parsed)
                }
            }
            payload
        }
    )
}

/**
 * Panel timezone options (timeSetting.js timezoneHtml, main theme):
 * GMT -12..+12 in half hours, sent as the inverted POSIX-style
 * value (Tehran GMT +3.5 -> "UTC-3:30", GMT -8 -> "UTC8").
 */
private val timezoneOptions: List<Pair<String, String>> =
    (-24..24).map { half ->
        val sign = if (half < 0) "-" else "+"
        val absHalf = kotlin.math.abs(half)
        val hour = absHalf / 2
        val halfHour = absHalf % 2 == 1
        val label = "(GMT$sign${hour.toString().padStart(2, '0')}:${if (halfHour) "30" else "00"})" + if (half == 7) " Tehran" else ""
        val valueSign = if (half > 0) "-" else ""
        val value = "UTC$valueSign$hour" + if (halfHour) ":30" else ""
        value to label
    }

/**
 * Panel `datetime` value (MMDDHHMMSSYYYY): the manual time when
 * entered (strictly validated), otherwise the phone's current
 * time — the panel always sends datetime, so it is never omitted.
 * Null only for an invalid manual entry.
 */
internal fun modemDatetimeValue(manual: String, nowText: String): String? {
    val manualText = Validators.normalizeDigits(manual).trim()
    val source = manualText.ifEmpty { nowText.trim() }
    if (!Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$")
            .matches(source)
    ) return null
    val year = source.substring(0, 4).toIntOrNull() ?: return null
    if (year !in 2000..2099) return null
    val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    format.isLenient = false
    val position = java.text.ParsePosition(0)
    val parsed = format.parse(source, position)
    if (parsed == null || position.index != source.length) return null
    val digits = source.replace("-", "").replace(":", "").replace(" ", "")
    return digits.substring(4) + digits.substring(0, 4)
}

@Composable
internal fun TimeCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember("timeSetting") { mutableStateOf(false) }
    var loadedOk by remember("timeSetting") { mutableStateOf(false) }
    var sysTime by remember("timeSetting") { mutableStateOf("") }
    var ntpOn by remember("timeSetting") { mutableStateOf(true) }
    val servers = remember("timeSetting") { mutableStateListOf("", "", "", "") }
    val loadedServers = remember("timeSetting") {
        mutableStateListOf("", "", "", "")
    }
    var timezone by remember("timeSetting") { mutableStateOf("UTC-3:30") }
    var manualDateTime by remember("timeSetting") { mutableStateOf("") }
    var status by remember("timeSetting") { mutableStateOf<String?>(null) }
    var statusError by remember("timeSetting") { mutableStateOf(false) }
    var busy by remember("timeSetting") { mutableStateOf(false) }
    var confirmSave by remember("timeSetting") { mutableStateOf(false) }
    var confirmSync by remember("timeSetting") { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(11, tr("تنظیم ساعت مودم"))
            }
            val json = result.json
            // NTP switch, all four server fields and timezone must be
            // present (servers/timezone may legitimately be empty).
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                isKnownSwitchValue(json.opt("ntpSwitch")) &&
                json.fwHasField("timeServer") &&
                json.fwHasField("timeServer2") &&
                json.fwHasField("timeServer3") &&
                json.fwHasField("timeServer4") &&
                json.fwHasField("timezone") &&
                listOf(
                    "systime", "timeServer", "timeServer2", "timeServer3",
                    "timeServer4", "timezone"
                ).all { key ->
                    !ModemClient.present(json, key) ||
                        isScalarFieldValue(json.opt(key))
                }
            if (loadedOk && json != null) {
                sysTime = json.optString("systime")
                ntpOn = knownSwitchOn(json.opt("ntpSwitch")) == true
                servers[0] = json.optString("timeServer")
                servers[1] = json.optString("timeServer2")
                servers[2] = json.optString("timeServer3")
                servers[3] = json.optString("timeServer4")
                for (i in 0..3) loadedServers[i] = servers[i]
                val tz = json.optString("timezone")
                // Panel treats an empty timezone as UTC-8.
                timezone = tz.ifEmpty { "UTC-8" }
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
        }
    }

    // NTP server value as sent: hostnames keep their digits exactly
    // as typed; only an IP-like value (digits/dots only, or an IPv6
    // literal with ':') gets Persian/Arabic digits normalized.
    fun ntpServerValue(raw: String): String {
        val text = raw.trim()
        val normalized = Validators.normalizeDigits(text)
        val ipLike = normalized.isNotEmpty() &&
            (normalized.all { it.isDigit() || it == '.' } ||
                text.contains(':'))
        return if (ipLike) normalized else text
    }

    fun validateSave(): String? {
        val nowText = SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", Locale.US
        ).format(Date())
        if (modemDatetimeValue(manualDateTime, nowText) == null) {
            return tr("قالب ساعت دستی درست نیست؛ مثل 2026-12-20 01:30:00 وارد کن.")
        }
        if (ntpOn) {
            val filled = servers.map { ntpServerValue(it) }
                .filter { it.isNotEmpty() }
            if (filled.isEmpty()) {
                return tr("برای تنظیم خودکار ساعت دست‌کم یک سرور زمان لازم است.")
            }
            if (filled.any {
                    !Validators.isValidHost(it) && !fwIsValidIpv6(it)
                }
            ) {
                return tr("نشانی سرور زمان درست نیست؛ نام میزبان یا IP معتبر وارد کن.")
            }
        }
        val tz = Validators.normalizeDigits(timezone).trim().uppercase()
        val tzMatch = Regex("^UTC([+-]?\\d{1,2})(?::([0-5]\\d))?$")
            .matchEntire(tz)
        val tzOk = tz == "UTC" || (tzMatch != null && run {
            val hour = tzMatch.groupValues[1].toIntOrNull() ?: 99
            val minute = tzMatch.groupValues[2].toIntOrNull() ?: 0
            kotlin.math.abs(hour) <= 12 &&
                (kotlin.math.abs(hour) < 12 || minute == 0) &&
                minute in listOf(0, 30)
        })
        if (!tzOk) {
            return tr("منطقه‌ی زمانی درست نیست؛ مثل UTC-3:30 برای تهران وارد کن.")
        }
        return null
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
        AppDropdown(
            label = "منطقه‌ی زمانی (تهران: GMT +3.5)",
            value = timezone,
            options = timezoneOptions,
            enabled = !busy,
            onChange = { timezone = it }
        )
        ExtraTextField(
            tr("ساعت دستی، مثل 2026-12-20 01:30:00 (اختیاری)"),
            manualDateTime
        ) { manualDateTime = it }
        Text(
            tr("اگر ساعت دستی خالی باشد، ساعت فعلی گوشی مثل پنل وب همراه ذخیره فرستاده می‌شود."),
            color = Muted, fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val problem = validateSave()
                    if (problem != null) {
                        status = problem
                        statusError = true
                    } else {
                        confirmSave = true
                    }
                },
                enabled = !busy && loadedOk
            ) { Text(tr("ذخیره")) }
            // Syncing to the phone clock does not depend on the NTP form
            // having loaded, so it is not gated by loadedOk.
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
                val problem = validateSave()
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    // datetime is always sent (panel behaviour):
                    // manual entry, else phone time at save moment.
                    val nowText = SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", Locale.US
                    ).format(Date())
                    val transformed =
                        modemDatetimeValue(manualDateTime, nowText)
                    if (transformed == null) {
                        busy = false
                        status = tr("قالب ساعت دستی درست نیست؛ مثل 2026-12-20 01:30:00 وارد کن.")
                        statusError = true
                        return@launch
                    }
                    val payload = JSONObject()
                        .put(
                            "timezone",
                            Validators.normalizeDigits(timezone).trim().uppercase()
                        )
                        .put("ntpSwitch", if (ntpOn) "1" else "0")
                        // Panel always sends servers; turning NTP off
                        // preserves loaded ones, not half-edited ones.
                        .put(
                            "timeServer",
                            ntpServerValue(
                                if (ntpOn) servers[0] else loadedServers[0]
                            )
                        )
                        .put(
                            "timeServer2",
                            ntpServerValue(
                                if (ntpOn) servers[1] else loadedServers[1]
                            )
                        )
                        .put(
                            "timeServer3",
                            ntpServerValue(
                                if (ntpOn) servers[2] else loadedServers[2]
                            )
                        )
                        .put(
                            "timeServer4",
                            ntpServerValue(
                                if (ntpOn) servers[3] else loadedServers[3]
                            )
                        )
                    payload.put("datetime", transformed)
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(11, tr("تنظیم ساعت مودم"), payload)
                    }
                    val ok = fwSuccessOne(result)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load(keepStatus = true) else busy = false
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
                    val ok = fwSuccessOne(result)
                    status = if (ok) tr("ساعت مودم با گوشی همگام شد.")
                    else result.error ?: tr("همگام‌سازی ناموفق بود")
                    statusError = !ok
                    if (ok) load(keepStatus = true) else busy = false
                }
            }
        )
    }
}

@Composable
internal fun SfpCard(client: ModemClient) {
    FwFormCard(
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
        ),
        successCheck = {
            ModemClient.strictSuccessBase(it) &&
                it.json?.optString("flag") == "0"
        },
        // The switch value itself must be present and non-null;
        // a flag/success-only reply does not enable saving a guess.
        loadedCheck = { json ->
            json != null && ModemClient.present(json, "sfpIpaSwitch")
        },
        confirmTextFor = { values ->
            when (values["sfpIpaSwitch"]) {
                "1" -> tr("هشدار: حالت SFP روشن می‌شود؛ این فقط برای اتصال خاص فیبر است و روی اتصال معمولی ممکن است اینترنت را قطع کند. مطمئنی؟")
                "2" -> tr("هشدار: حالت IPA روشن می‌شود؛ این فقط برای اتصال‌های خاص شبکه است و روی اتصال معمولی ممکن است اینترنت را قطع کند. مطمئنی؟")
                else -> tr("حالت SFP / IPA خاموش می‌شود.")
            }
        }
    )
}

@Composable
internal fun ScheduleRebootCard(client: ModemClient) {
    FwFormCard(
        client,
        FormSpec(
            title = tr("ری‌استارت زمان‌دار"),
            cmd = 263,
            fields = listOf(
                FField("timrRestartSwitch", tr("ری‌استارت خودکار زمان‌دار"), FType.SWITCH),
                FField("restartHour", tr("ساعت (۰ تا ۲۳)"), FType.NUMBER, defaultValue = "4"),
                FField("restartMinute", tr("دقیقه (۰ تا ۵۹)"), FType.NUMBER, defaultValue = "0"),
                FField("restartSecond", tr("ثانیه (۰ تا ۵۹)"), FType.NUMBER, defaultValue = "0"),
                // In the GET (capture 2026-12-28, both blank) but
                // not in the panel's POST (timeToRestart.js):
                // read-only, never editable-but-not-sent.
                FField("restartDate", tr("تاریخ ری‌استارت (خواندنی)"), FType.READONLY),
                FField("restartMode", tr("حالت ری‌استارت زمان‌دار (خواندنی)"), FType.READONLY),
                FField(
                    "restartWeek",
                    tr("روزهای هفته با کاما، مثل 0,1,2,3,4,5,6"),
                    FType.TEXT,
                    defaultValue = "0,1,2,3,4,5,6"
                )
            ),
            note = tr("مودم در ساعت انتخاب‌شده در آن روزها خودش ری‌استارت می‌شود و چند دقیقه اینترنت قطع است. نگاشت دقیق عدد روزها در پنل مشخص نیست؛ برای هر روز هفته همه‌ی عددها را بگذار.")
        ),
        loadedCheck = { json ->
            json.fwHasValue("timrRestartSwitch") &&
                (!json.fwSwitchOn("timrRestartSwitch") ||
                    listOf(
                        "restartHour", "restartMinute", "restartSecond",
                        "restartWeek"
                    ).all { json.fwHasValue(it) })
        },
        validator = { values ->
            fun weekDays(): List<String> =
                Validators.normalizeDigits(values["restartWeek"].orEmpty())
                    .replace("،", ",")
                    .split(",").map { it.trim() }
                    .filter { it.isNotEmpty() }
            if (values["timrRestartSwitch"] != "1") null
            else fwRangeError(values, "restartHour", "ساعت", 0..23)
                ?: fwRangeError(values, "restartMinute", "دقیقه", 0..59)
                ?: fwRangeError(values, "restartSecond", "ثانیه", 0..59)
                ?: when {
                    weekDays().isEmpty() ->
                        tr("دست‌کم یک روز هفته لازم است.")
                    weekDays().any {
                        it !in listOf("0", "1", "2", "3", "4", "5", "6")
                    } -> tr("روزهای هفته باید عددهای ۰ تا ۶ با کاما باشند؛ مقدار نامعتبر حذف نمی‌شود، اصلاحش کن.")
                    else -> null
                }
        },
        buildPayload = { values, _ ->
            val payload = JSONObject().put(
                "timrRestartSwitch",
                if (values["timrRestartSwitch"] == "1") "1" else "0"
            )
            if (values["timrRestartSwitch"] == "1") {
                // Validator has rejected unparsable values already.
                fun pad(key: String): String =
                    Validators.normalizeDigits(values[key].orEmpty()).trim()
                        .toInt().toString().padStart(2, '0')
                payload.put("restartHour", pad("restartHour"))
                payload.put("restartMinute", pad("restartMinute"))
                payload.put("restartSecond", pad("restartSecond"))
                payload.put(
                    "restartWeek",
                    Validators.normalizeDigits(values["restartWeek"].orEmpty())
                        .replace("،", ",")
                        .split(",").map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .joinToString(",")
                )
            }
            payload
        }
    )
}

@Composable
internal fun LogsCard(client: ModemClient, section: Int = 0) {
    // section: 0 system log, 1 export (web-panel note only), 2 log info/settings
    val scope = rememberCoroutineScope()
    var logText by remember("logs", section) { mutableStateOf<String?>(null) }
    var status by remember("logs", section) { mutableStateOf<String?>(null) }
    var statusError by remember("logs", section) { mutableStateOf(false) }
    var busy by remember("logs", section) { mutableStateOf(false) }
    var confirmClear by remember("logs", section) { mutableStateOf(false) }
    var confirmSaveSettings by remember("logs", section) { mutableStateOf(false) }
    var grade by remember("logs", section) { mutableStateOf("0") }
    var sizeKb by remember("logs", section) { mutableStateOf("") }
    var gradeLoaded by remember("logs", section) { mutableStateOf(false) }
    var gradeLoadedOk by remember("logs", section) { mutableStateOf(false) }

    suspend fun loadGrade(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(322, tr("تنظیمات لاگ"))
            }
            val json = result.json
            gradeLoadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                json.fwHasValue("logGrade") && json.fwHasValue("logSize") &&
                logSizeKbText(json.optString("logSize")) != null
            if (gradeLoadedOk && json != null) {
                grade = json.optString("logGrade")
                // Decimal KB kept exactly (1500 bytes -> "1.5").
                sizeKb = logSizeKbText(json.optString("logSize")).orEmpty()
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            gradeLoaded = true
        } finally {
            busy = false
        }
    }

    LaunchedEffect("logs", section) { if (section == 2) loadGrade() }

    SectionCard(
        tr(
            when (section) {
                1 -> "خروجی لاگ"
                2 -> "اطلاعات لاگ"
                else -> "لاگ سیستم"
            }
        )
    ) {
        StatusLine(status, statusError)
        if (section == 1) {
            // Export is web-panel only; no in-app action here.
            Text(
                tr("خروجی گرفتن از فایل لاگ (Export Log) از پنل وب انجام می‌شود؛ فایل آنجا دانلود می‌شود."),
                color = Muted, fontSize = 13.sp
            )
        }
        if (section == 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            client.getCmd(17, tr("لاگ سیستم"))
                        }
                        busy = false
                        // cmd 17 answers raw text; the panel shows its
                        // lines reversed (newest first), not escaped JSON.
                        val raw = result.rawText
                        logText = when {
                            raw != null && raw.isNotBlank() ->
                                raw.lines().reversed().joinToString("\n")
                            result.ok -> tr("اطلاعاتی نیست.")
                            else -> result.error ?: tr("لاگ خوانده نشد.")
                        }
                        status = if (result.ok) tr("لاگ خوانده شد.")
                        else result.error ?: tr("لاگ خوانده نشد.")
                        statusError = !result.ok && !result.unsupported
                    }
                },
                enabled = !busy
            ) { Text(tr("مشاهده‌ی لاگ")) }
            OutlinedButton(onClick = { confirmClear = true }, enabled = !busy) {
                Text(tr("پاک کردن لاگ"))
            }
        }
        if (section == 0 && logText != null) {
            val full = logText.orEmpty()
            if (full.length > 4000) {
                Text(
                    tr("فقط ۴۰۰۰ نویسه‌ی اول (جدیدترین‌ها) نشان داده می‌شود؛ لاگ کامل %s نویسه است.")
                        .format(full.length.toString()),
                    color = Color(0xFFFCA5A5), fontSize = 13.sp
                )
            }
            Text(full.take(4000), fontSize = 12.sp, color = Muted)
        }
        if (section == 0) {
            Text(
                tr("لاگ سیستم را اینجا ببین یا پاک کن؛ خروجی فایل و تنظیمات سطح و حجم در زیرتب‌های جدا هستند."),
                color = Muted, fontSize = 13.sp
            )
        }
        if (section == 2 && !gradeLoaded) {
            Text(tr("در حال خواندن تنظیمات لاگ…"), color = Muted)
        } else if (section == 2) {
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (logSizeBytesFromKb(sizeKb) == null) {
                        status = tr("حجم لاگ باید عددی بین ۱ تا ۲۰۰۰ کیلوبایت باشد.")
                        statusError = true
                        return@Button
                    }
                    // Confirm before changing log settings.
                    confirmSaveSettings = true
                },
                enabled = !busy && gradeLoadedOk
            ) { Text(tr("ذخیره‌ی تنظیمات لاگ")) }
            OutlinedButton(
                onClick = { scope.launch { loadGrade() } },
                enabled = !busy
            ) { Text(tr("خواندن دوباره")) }
            }
        }
        if (section == 2) {
            Text(
                tr("سطح و حجم لاگ اینجا تنظیم می‌شود؛ مشاهده و پاک‌کردن لاگ در زیرتب لاگ سیستم است."),
                color = Muted, fontSize = 13.sp
            )
        }
    }

    if (confirmSaveSettings) {
        ConfirmDialog(
            title = tr("ذخیره‌ی تنظیمات لاگ؟"),
            text = tr("این تنظیمات روی مودم اعمال می‌شود."),
            onDismiss = { confirmSaveSettings = false },
            onConfirm = {
                confirmSaveSettings = false
                val sizeBytes = logSizeBytesFromKb(sizeKb)
                if (sizeBytes == null) {
                    status = tr("حجم لاگ باید عددی بین ۱ تا ۲۰۰۰ کیلوبایت باشد.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            322, tr("تنظیمات لاگ"),
                            JSONObject().put("logGrade", grade)
                                .put("logSize", sizeBytes)
                        )
                    }
                    val ok = fwSuccessOne(result)
                    status = if (ok) tr("تنظیمات لاگ ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) loadGrade(keepStatus = true) else busy = false
                }
            }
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
                    val ok = result.ok && result.json != null &&
                        !ModemClient.hasErrorIndicators(result.json)
                    if (ok) logText = null
                    status = if (ok) tr("لاگ پاک شد.")
                    else result.error ?: tr("پاک کردن لاگ ناموفق بود")
                    statusError = !ok
                }
            }
        )
    }
}

@Composable
internal fun FotaCard(client: ModemClient) {
    FwFormCard(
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
            note = tr("هشدار: به‌روزرسانی فریمور ممکن است آنلاک مودم را از بین ببرد؛ بدون اطمینان دست نزن. این تنظیمات را اپراتور تعیین می‌کند.")
        ),
        loadedCheck = { json ->
            json.fwHasValue("fotaSwitch") &&
                (!json.fwSwitchOn("fotaSwitch") ||
                    listOf(
                        "serverRule", "url", "backupUrl", "username",
                        "password", "checkTime", "idleTime"
                    ).all { json.fwHasField(it) })
        },
        lockOnUncertain = true,
        validator = { values ->
            fun validUrl(raw: String): Boolean {
                // URLs are sent exactly as typed: no digit
                // normalization, so Persian digits in a path/host
                // are preserved rather than silently rewritten.
                val text = raw.trim()
                if (text.any { it.isWhitespace() }) return false
                val schemeEnd = text.indexOf("://")
                if (schemeEnd <= 0) return false
                val scheme = text.substring(0, schemeEnd).lowercase()
                if (scheme !in listOf("http", "https", "ftp")) return false
                val rest = text.substring(schemeEnd + 3)
                val hostPort = rest.substringBefore("/")
                    .substringBefore("?").substringBefore("#")
                    .substringAfter("@")
                if (hostPort.isEmpty()) return false
                val host = hostPort.substringBefore(":")
                val port = hostPort.substringAfter(":", "")
                return Validators.isValidHost(host) &&
                    (port.isEmpty() || Validators.isValidPort(port))
            }
            when {
                values["fotaSwitch"] != "1" -> null
                values["url"].orEmpty().isBlank() ->
                    tr("نشانی سرور به‌روزرسانی لازم است.")
                !validUrl(values["url"].orEmpty()) ->
                    tr("نشانی سرور به‌روزرسانی درست نیست؛ نشانی کامل مثل https://example.com/path وارد کن.")
                values["backupUrl"].orEmpty().isNotBlank() &&
                    !validUrl(values["backupUrl"].orEmpty()) ->
                    tr("نشانی پشتیبان درست نیست؛ نشانی کامل مثل https://example.com/path وارد کن.")
                else -> fwRangeError(values, "serverRule", "قانون سرور", 0..1000000)
                    ?: fwRangeError(values, "checkTime", "فاصله‌ی بررسی", 0..1000000)
                    ?: fwRangeError(values, "idleTime", "زمان بیکاری", 0..1000000)
            }
        },
        buildPayload = { values, _ ->
            val payload = JSONObject().put(
                "fotaSwitch",
                if (values["fotaSwitch"] == "1") "1" else "0"
            )
            if (values["fotaSwitch"] == "1") {
                // serverRule/checkTime/idleTime are numbers in the panel.
                // The validator has rejected blank/unparsable values, so
                // no field is silently dropped here.
                listOf("serverRule", "checkTime", "idleTime").forEach { key ->
                    val parsed = Validators.normalizeDigits(
                        values[key].orEmpty()
                    ).trim().toIntOrNull()
                    if (parsed != null) payload.put(key, parsed)
                }
                payload.put("url", values["url"].orEmpty().trim())
                payload.put("backupUrl", values["backupUrl"].orEmpty().trim())
                payload.put("username", values["username"].orEmpty().trim())
                payload.put("password", values["password"].orEmpty())
            }
            payload
        },
        confirmTextFor = { values ->
            if (values["fotaSwitch"] == "1") {
                tr("هشدار: به‌روزرسانی فریمور ممکن است آنلاک مودم را از بین ببرد؛ بدون اطمینان دست نزن. این تنظیمات را اپراتور تعیین می‌کند.")
            } else {
                tr("این تنظیمات روی مودم اعمال می‌شود.")
            }
        }
    )
}

@Composable
internal fun AutoUpgradeCard(client: ModemClient) {
    FwFormCard(
        client,
        FormSpec(
            title = tr("به‌روزرسانی خودکار سیستم"),
            cmd = 240,
            fields = listOf(
                FField("autoValue", tr("به‌روزرسانی خودکار روشن باشد"), FType.SWITCH),
                FField("tr069Enabld", tr("وضعیت TR-069"), FType.READONLY)
            )
        ),
        loadedCheck = { it.fwHasValue("autoValue") },
        confirmTextFor = { values ->
            if (values["autoValue"] == "1") {
                tr("هشدار: به‌روزرسانی خودکار ممکن است آنلاک مودم را از بین ببرد؛ خاموش نگهش دار مگر با اطمینان کامل.")
            } else {
                tr("این تنظیمات روی مودم اعمال می‌شود.")
            }
        }
    )
    InfoCard(
        client = client,
        cmd = 238,
        title = tr("بررسی نسخه‌ی جدید"),
        note = tr("هشدار: به‌روزرسانی خودکار ممکن است آنلاک مودم را از بین ببرد؛ خاموش نگهش دار مگر با اطمینان کامل.")
    )
    UpgradeNowCard(client)
}

/**
 * Online upgrade: cmd 239. Start is {subcmd:1} with no method (= GET
 * default); status is polled every second like the panel
 * (2=downloading, 3=upgrading, 4=download failed, 5=rebooting,
 * 7=auto-loading, other=failed after a short grace period).
 * A download/upgrade already running on entry resumes polling.
 */
@Composable
private fun UpgradeNowCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var status by remember("upgradeNow") { mutableStateOf<String?>(null) }
    var statusError by remember("upgradeNow") { mutableStateOf(false) }
    var busy by remember("upgradeNow") { mutableStateOf(false) }
    var confirm by remember("upgradeNow") { mutableStateOf(false) }
    // A sent-but-unanswered start locks retry until the poll proves
    // a definite failure; the upgrade may already be running.
    var uncertainLocked by remember("upgradeNow") { mutableStateOf(false) }

    fun stateText(state: String): String = when (state) {
        "2" -> tr("در حال دانلود نسخه‌ی جدید است.")
        "3" -> tr("در حال نصب نسخه‌ی جدید است.")
        "4" -> tr("دانلود نسخه‌ی جدید ناموفق بود.")
        "5" -> tr("مودم در حال ری‌استارت است.")
        "7" -> tr("در حال بارگذاری خودکار است.")
        else -> tr("به‌روزرسانی ناموفق بود؛ وضعیت را از پنل وب بررسی کن.")
    }

    /** Returns "failed" (definite), "done" (rebooting) or "unknown". */
    suspend fun poll(): String {
        var downloadPolls = 0
        var upgradePolls = 0
        var gracePolls = 0
        while (true) {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(239, tr("وضعیت به‌روزرسانی"))
            }
            val state = result.json?.optString("upgrade_from_web").orEmpty()
            when (state) {
                "2", "7" -> {
                    status = stateText(state)
                    statusError = false
                    if (++downloadPolls > 900) {
                        status = tr("دانلود نسخه‌ی جدید بیش از حد طول کشید؛ وضعیت را از پنل وب بررسی کن.")
                        statusError = true
                        return "unknown"
                    }
                }
                "3" -> {
                    status = stateText(state)
                    statusError = false
                    if (++upgradePolls > 300) {
                        status = tr("نصب نسخه‌ی جدید بیش از حد طول کشید؛ وضعیت را از پنل وب بررسی کن.")
                        statusError = true
                        return "unknown"
                    }
                }
                "5" -> {
                    status = stateText(state)
                    statusError = false
                    return "done"
                }
                "4" -> {
                    status = stateText(state)
                    statusError = true
                    return "failed"
                }
                else -> {
                    if (result.unsupported) {
                        status = result.error
                        statusError = false
                        return "unknown"
                    }
                    // Brief grace period right after starting: the modem
                    // has not reported a state yet, which is not a failure.
                    if (++gracePolls > 5) {
                        status = stateText(state)
                        statusError = true
                        return "unknown"
                    }
                    status = tr("درخواست به‌روزرسانی فرستاده شد؛ منتظر شروع دانلود…")
                    statusError = false
                }
            }
            delay(1000)
        }
    }

    LaunchedEffect("upgradeNow") {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(239, tr("وضعیت به‌روزرسانی"))
        }
        val state = result.json?.optString("upgrade_from_web").orEmpty()
        if (state == "2" || state == "3" || state == "7") {
            busy = true
            try {
                poll()
            } finally {
                busy = false
            }
        }
    }

    SectionCard(tr("به‌روزرسانی آنلاین همین حالا")) {
        StatusLine(status, statusError)
        Text(
            tr("مودم نسخه‌ی جدید را دانلود و نصب می‌کند و ری‌استارت می‌شود؛ وسط کار برق مودم را قطع نکن."),
            color = Muted, fontSize = 13.sp
        )
        Button(
            onClick = { confirm = true },
            enabled = !busy && !uncertainLocked
        ) {
            Text(tr("شروع به‌روزرسانی"))
        }
    }

    if (confirm) {
        ConfirmDialog(
            title = tr("شروع به‌روزرسانی آنلاین؟"),
            text = tr("مودم نسخه‌ی جدید را دانلود و نصب می‌کند و ری‌استارت می‌شود؛ وسط کار برق مودم را قطع نکن.") +
                " " + tr("هشدار: به‌روزرسانی فریمور ممکن است آنلاک مودم را از بین ببرد؛ بدون اطمینان دست نزن. این تنظیمات را اپراتور تعیین می‌کند."),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                busy = true
                scope.launch {
                    try {
                        val start = withContext(Dispatchers.IO) {
                            // Write-like GET: serialized via actionCmd.
                            client.actionCmd(
                                239, tr("به‌روزرسانی آنلاین"),
                                JSONObject().put("subcmd", 1)
                            )
                        }
                        val startOk = start.ok && start.json != null &&
                            !ModemClient.hasErrorIndicators(start.json)
                        if (!startOk && !start.uncertain) {
                            status = start.error
                                ?: tr("شروع به‌روزرسانی ناموفق بود؛ وضعیت را از پنل وب بررسی کن.")
                            statusError = !start.unsupported
                            return@launch
                        }
                        if (start.uncertain) {
                            // Sent but unanswered: it may already be
                            // downloading. Lock retry and poll the
                            // real state instead of starting again.
                            uncertainLocked = true
                            status = tr("درخواست به‌روزرسانی فرستاده شد ولی پاسخ مودم نرسید؛ ممکن است دانلود شروع شده باشد. تلاش دوباره قفل شد و وضعیت واقعی بررسی می‌شود.")
                            statusError = true
                            val outcome = poll()
                            if (outcome == "failed") {
                                uncertainLocked = false
                            } else if (outcome == "unknown") {
                                status = tr("وضعیت به‌روزرسانی مشخص نشد و تلاش دوباره قفل است؛ وضعیت را از پنل وب بررسی کن و بعد از این بخش بیرون برو و برگرد.")
                                statusError = true
                            }
                            return@launch
                        }
                        status = tr("درخواست به‌روزرسانی فرستاده شد؛ منتظر شروع دانلود…")
                        statusError = false
                        poll()
                    } finally {
                        busy = false
                    }
                }
            }
        )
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

    fun validate(): String? {
        val cmdText = command.trim()
        val forbidden = listOf('`', '$', '&', '(', ')', '|', '{', '}', ';')
        return when {
            cmdText.isEmpty() -> tr("دستور را وارد کن.")
            forbidden.any { cmdText.contains(it) } ->
                tr("دستور نباید شامل این نویسه‌ها باشد: ` $ & ( ) | { } ;")
            else -> null
        }
    }

    SectionCard(tr("دستور AT")) {
        StatusLine(status, statusError)
        ExtraTextField(tr("دستور AT، مثل AT+CSQ"), command) { command = it }
        Text(
            tr("خطرناک: دستور اشتباه می‌تواند اتصال یا تنظیمات مودم را به‌هم بزند. فقط دستوری را بفرست که دقیقاً می‌دانی چه می‌کند."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        Button(
            onClick = {
                val problem = validate()
                if (problem != null) {
                    status = problem
                    statusError = true
                } else {
                    confirm = true
                }
            },
            enabled = !busy
        ) {
            Text(tr("فرستادن دستور"))
        }
        if (resultText != null) {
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
                val problem = validate()
                when {
                    problem != null -> {
                        status = problem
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
                            val ok = result.ok && result.json != null &&
                                !ModemClient.hasErrorIndicators(result.json)
                            status = if (ok) tr("دستور فرستاده شد.")
                            else result.error ?: tr("فرستادن دستور ناموفق بود")
                            statusError = !ok
                            if (ok) command = ""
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
    var loadedCapturePort by remember("diagnosis") { mutableStateOf("") }
    var captureLoaded by remember("diagnosis") { mutableStateOf(false) }
    var captureLoadedOk by remember("diagnosis") { mutableStateOf(false) }
    var status by remember("diagnosis") { mutableStateOf<String?>(null) }
    var statusError by remember("diagnosis") { mutableStateOf(false) }
    var busy by remember("diagnosis") { mutableStateOf(false) }
    var pendingAction by remember("diagnosis") { mutableStateOf<String?>(null) }

    suspend fun loadCapture(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(245, tr("ضبط بسته از راه دور"))
            }
            captureLoadedOk = result.ok && result.json != null &&
                !ModemClient.hasErrorIndicators(result.json) &&
                result.json.fwHasValue("rpcapd_enable") &&
                result.json.fwHasField("rpcapd_port")
            if (captureLoadedOk) {
                captureOn = result.json.fwSwitchOn("rpcapd_enable")
                capturePort = result.json?.optString("rpcapd_port").orEmpty()
                loadedCapturePort = capturePort
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    fwReloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                statusError = !result.unsupported
            }
            captureLoaded = true
        } finally {
            busy = false
        }
    }

    LaunchedEffect("diagnosis") { loadCapture() }

    fun validateAction(action: String): String? = when (action) {
        "pingStart" -> {
            val times = Validators.parseUnsignedInt(pingTimes)
            if (pingUrl.isBlank() || times == null || times !in 1..3600) {
                tr("نشانی و تعداد پینگ (۱ تا ۳۶۰۰) را درست وارد کن.")
            } else {
                null
            }
        }
        "traceStart" -> {
            val portText = Validators.normalizeDigits(tracePort).trim()
            val port = Validators.parseUnsignedInt(tracePort)
            if (traceUrl.isBlank() ||
                (portText.isNotEmpty() && (port == null || port !in 1..65535))
            ) {
                tr("نشانی مقصد و پورت درست (۱ تا ۶۵۵۳۵ یا خالی) وارد کن.")
            } else {
                null
            }
        }
        "captureSave" -> {
            val port = Validators.parseUnsignedInt(capturePort)
            if (captureOn && (port == null || port !in 1..65535)) {
                tr("پورت ضبط از راه دور باید بین ۱ تا ۶۵۵۳۵ باشد.")
            } else {
                null
            }
        }
        else -> null
    }

    fun requestAction(action: String) {
        val problem = validateAction(action)
        if (problem != null) {
            status = problem
            statusError = true
        } else {
            pendingAction = action
        }
    }

    suspend fun runAction(action: String): Pair<Boolean, String> {
        return when (action) {
            "pingStart" -> {
                val times = Validators.parseUnsignedInt(pingTimes)
                if (pingUrl.isBlank() || times == null || times !in 1..3600) {
                    false to tr("نشانی و تعداد پینگ (۱ تا ۳۶۰۰) را درست وارد کن.")
                } else {
                    val r = withContext(Dispatchers.IO) {
                        client.postCmd(
                            168, tr("پینگ"),
                            JSONObject().put("subcmd", 0)
                                .put("pingTimes", times)
                                .put("url", pingUrl.trim())
                        )
                    }
                    // cmd 168 start replies carry no success field to
                    // check, so only claim the request was sent.
                    r.ok to if (r.ok) tr("درخواست شروع پینگ فرستاده شد؛ نتیجه در پنل وب دیده می‌شود.")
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
                r.ok to if (r.ok) tr("درخواست توقف پینگ فرستاده شد.")
                else r.error ?: tr("توقف ناموفق بود")
            }
            "traceStart" -> {
                val portText = Validators.normalizeDigits(tracePort).trim()
                val port = Validators.parseUnsignedInt(tracePort) ?: -1
                if (traceUrl.isBlank() ||
                    (portText.isNotEmpty() && port !in 1..65535)
                ) {
                    false to tr("نشانی مقصد و پورت درست (۱ تا ۶۵۵۳۵ یا خالی) وارد کن.")
                } else {
                    val r = withContext(Dispatchers.IO) {
                        client.postCmd(
                            168, tr("ردیابی مسیر"),
                            JSONObject().put("subcmd", 2).put("stopped", "0")
                                .put("port", port).put("url", traceUrl.trim())
                        )
                    }
                    r.ok to if (r.ok) tr("درخواست شروع ردیابی مسیر فرستاده شد؛ نتیجه در پنل وب دیده می‌شود.")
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
                r.ok to if (r.ok) tr("درخواست توقف ردیابی مسیر فرستاده شد.")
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
                    r.ok to if (r.ok) tr("درخواست شروع ضبط ترافیک فرستاده شد؛ فایلش بعد از توقف از پنل وب دانلود می‌شود.")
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
                r.ok to if (r.ok) tr("درخواست توقف ضبط ترافیک فرستاده شد؛ فایل از پنل وب دانلود می‌شود.")
                else r.error ?: tr("توقف ناموفق بود")
            }
            "captureSave" -> {
                val port = Validators.normalizeDigits(capturePort).trim()
                    .toIntOrNull()
                if (captureOn && (port == null || port !in 1..65535)) {
                    false to tr("پورت ضبط از راه دور باید بین ۱ تا ۶۵۵۳۵ باشد.")
                } else {
                    val r = withContext(Dispatchers.IO) {
                        client.postCmd(
                            245, tr("ضبط بسته از راه دور"),
                            JSONObject()
                                .put("rpcapd_enable", if (captureOn) "1" else "0")
                                .put(
                                    "rpcapd_port",
                                    // Panel always sends the port;
                                    // turning off preserves loaded.
                                    Validators.normalizeDigits(
                                        if (captureOn) capturePort
                                        else loadedCapturePort
                                    ).trim()
                                )
                        )
                    }
                    val saveFail = checkboxValueOrDefault(
                        r.json?.opt("saveFail"), default = false
                    )
                    val ok = !saveFail && r.ok && r.json != null &&
                        !ModemClient.hasErrorIndicators(r.json)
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
            Button(onClick = { requestAction("pingStart") }, enabled = !busy) {
                Text(tr("شروع پینگ"))
            }
            OutlinedButton(onClick = { requestAction("pingStop") }, enabled = !busy) {
                Text(tr("توقف پینگ"))
            }
        }
        Text(tr("ردیابی مسیر (Tracepath)"), fontSize = 15.sp)
        ExtraTextField(tr("نشانی مقصد ردیابی"), traceUrl) { traceUrl = it }
        ExtraTextField(tr("پورت (اختیاری)"), tracePort) { tracePort = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { requestAction("traceStart") }, enabled = !busy) {
                Text(tr("شروع ردیابی"))
            }
            OutlinedButton(onClick = { requestAction("traceStop") }, enabled = !busy) {
                Text(tr("توقف ردیابی"))
            }
        }
        Text(tr("ضبط ترافیک (tcpdump)"), fontSize = 15.sp)
        ExtraTextField(tr("نام رابط شبکه (اختیاری)"), tcpInterface) { tcpInterface = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { requestAction("tcpStart") }, enabled = !busy) {
                Text(tr("شروع ضبط"))
            }
            OutlinedButton(onClick = { requestAction("tcpStop") }, enabled = !busy) {
                Text(tr("توقف ضبط"))
            }
        }
        Text(tr("ضبط بسته از راه دور"), fontSize = 15.sp)
        if (!captureLoaded) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
        } else {
            ExtraSwitchRow(tr("ضبط از راه دور روشن باشد"), captureOn) { captureOn = it }
            ExtraTextField(tr("پورت ضبط از راه دور"), capturePort) { capturePort = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { requestAction("captureSave") },
                    enabled = !busy && captureLoadedOk
                ) {
                    Text(tr("ذخیره‌ی ضبط از راه دور"))
                }
                OutlinedButton(
                    onClick = { scope.launch { loadCapture() } },
                    enabled = !busy
                ) { Text(tr("خواندن دوباره")) }
            }
        }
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
            tr("آپلود فایل فریمور عمداً در اپ نیست و فقط از پنل وب مودم انجام می‌شود؛ چون قطع شدن این کار وسط راه می‌تواند مودم را از کار بیندازد. برای این کار با مرورگر وارد پنل مودم شو و از بخش Management استفاده کن."),
            color = Muted, fontSize = 13.sp
        )
    }
}
