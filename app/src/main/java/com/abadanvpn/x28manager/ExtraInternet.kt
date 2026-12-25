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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ------------------------------------------------------------ helpers

@Composable
private fun ExtraSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(tr(label), modifier = Modifier.weight(1f))
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}

@Composable
private fun ExtraChoiceRow(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    enabled: Boolean = true,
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
                enabled = enabled,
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

/** Panel success `1==success`, judged strictly (see ModemClient). */
private fun successOne(result: CmdResult): Boolean =
    ModemClient.successOneSuccess(result)

private fun successTruthy(result: CmdResult): Boolean =
    ModemClient.successTruthySuccess(result)

/** Switch fields arrive as "1"/"0" on some pages and "true"/"false" on
 * others; normalize to "1"/"0" on load so an unchanged save never turns
 * a switch that was on (as "true") off. */
private fun switchOnValue(value: String): Boolean =
    value.trim() == "1" || value.trim() == "true"

private fun JSONObject?.switchOn(key: String): Boolean = switchOnValue(str(key))

/** Key present with a non-null, non-empty value. */
private fun JSONObject?.hasValue(key: String): Boolean =
    this != null && has(key) && !isNull(key) && str(key).isNotEmpty()

/** Key present and non-null; an empty string still counts (IP/NTP fields). */
private fun JSONObject?.hasField(key: String): Boolean =
    this != null && has(key) && !isNull(key)

/** Keep a saved/partial message visible when the follow-up reload fails. */
private fun reloadFailedMessage(previous: String?, error: String?): String =
    if (previous.isNullOrBlank()) {
        error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
    } else {
        tr("%s خواندن دوباره ناموفق بود؛ مقادیر نمایش‌داده‌شده ممکن است قدیمی باشند.")
            .format(previous)
    }

/**
 * Local form card with loadedOk gating (save disabled until a successful
 * load), strict per-page success check, validator and reload delay.
 * Password fields are never trimmed.
 */
@Composable
private fun InternetFormCard(
    client: ModemClient,
    spec: FormSpec,
    validator: ((Map<String, String>) -> String?)? = null,
    successCheck: (CmdResult) -> Boolean = { successOne(it) },
    reloadDelayMs: Long = 0,
    confirmText: String? = null,
    buildPayload: ((Map<String, String>) -> JSONObject)? = null,
    /** Extra key-field requirement; empty/partial payloads disable saving. */
    loadedCheck: ((JSONObject?) -> Boolean)? = null,
    /** Per-key switch normalization on load (UE-config asymmetry). */
    normalizeSwitch: ((String, String) -> String)? = null,
    /** When set, saving with unchanged values is a no-op with this message. */
    noChangeMessage: String? = null,
    confirmTextFor: ((Map<String, String>) -> String?)? = null,
    /** Payload builder that also sees the loaded GET (preserve-on-off). */
    buildPayloadWithLoaded: ((Map<String, String>, JSONObject?) -> JSONObject)? = null
) {
    val scope = rememberCoroutineScope()
    val formKey = listOf(
        spec.cmd, spec.loadCmd, spec.getExtra?.toString(), spec.fields.map { it.key }
    )
    val values = remember(formKey) {
        androidx.compose.runtime.mutableStateMapOf<String, String>()
    }
    var loadedJson by remember(formKey) { mutableStateOf<JSONObject?>(null) }
    var loaded by remember(formKey) { mutableStateOf(false) }
    var loadedOk by remember(formKey) { mutableStateOf(false) }
    var status by remember(formKey) { mutableStateOf<String?>(null) }
    var statusError by remember(formKey) { mutableStateOf(false) }
    var busy by remember(formKey) { mutableStateOf(false) }
    var confirm by remember(formKey) { mutableStateOf(false) }
    var loadedValues by remember(formKey) { mutableStateOf<Map<String, String>>(emptyMap()) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(spec.loadCmd ?: spec.cmd, spec.title, spec.getExtra)
            }
            val json = result.json
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                (loadedCheck?.invoke(json) ?: formPayloadOk(spec, json))
            if (loadedOk) {
                loadedJson = json
                spec.fields.forEach { field ->
                    var v = json?.optString(field.key).orEmpty()
                    if (v == "null") v = ""
                    if (v.isEmpty()) v = field.defaultValue
                    if (field.type == FType.SWITCH) {
                        v = normalizeSwitch?.invoke(field.key, v)
                            ?: if (switchOnValue(v)) "1" else "0"
                    }
                    values[field.key] = v
                }
                loadedValues = values.toMap()
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    reloadFailedMessage(status, result.error)
                } else {
                    result.error
                        ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                }
                // Typed unsupported (empty body) is a neutral notice.
                statusError = !result.unsupported
            }
            loaded = true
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
        spec.fields.forEach { field ->
            val value = values[field.key].orEmpty()
            when (field.type) {
                FType.SWITCH -> {
                    val on = (value == "1" || value == "true") != field.invert
                    ExtraSwitchRow(field.label, on, enabled = loadedOk && !busy) { checked ->
                        values[field.key] = if (checked != field.invert) "1" else "0"
                    }
                }
                FType.CHOICE -> ExtraChoiceRow(
                    field.label, value, field.options,
                    enabled = loadedOk && !busy
                ) {
                    values[field.key] = it
                }
                FType.READONLY -> KeyValueRow(field.label, value.ifEmpty { "-" })
                else -> {
                    var showPassword by remember(field.key) { mutableStateOf(false) }
                    OutlinedTextField(
                        value = value,
                        onValueChange = { values[field.key] = it },
                        label = { Text(tr(field.label)) },
                        singleLine = true,
                        enabled = loadedOk && !busy,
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
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        if (spec.note != null) {
            Text(tr(spec.note), color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    // Validate first; only ask for confirmation when valid.
                    val snapshot = values.toMap()
                    val problem = validator?.invoke(snapshot)
                    when {
                        problem != null -> {
                            status = problem
                            statusError = true
                        }
                        noChangeMessage != null && spec.fields
                            .filter { it.type != FType.READONLY }
                            .all { snapshot[it.key].orEmpty() ==
                                loadedValues[it.key].orEmpty() } -> {
                            status = noChangeMessage
                            statusError = false
                        }
                        else -> confirm = true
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
                    val payload = buildPayloadWithLoaded?.invoke(
                        snapshot, loadedJson
                    ) ?: buildPayload?.invoke(snapshot) ?: JSONObject().apply {
                        spec.postExtra?.let { extra ->
                            val keys = extra.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                put(k, extra.get(k))
                            }
                        }
                        spec.fields.forEach { field ->
                            val omitKey = spec.omitWhenSwitchOff
                            if (omitKey != null &&
                                snapshot[omitKey] !in listOf("1", "true") &&
                                field.key != omitKey
                            ) return@forEach
                            if (field.type != FType.READONLY) {
                                val raw = snapshot[field.key].orEmpty()
                                put(
                                    field.key,
                                    when {
                                        field.type == FType.PASSWORD -> raw
                                        field.type == FType.NUMBER ->
                                            Validators.normalizeDigits(raw).trim()
                                        else -> raw.trim()
                                    }
                                )
                            }
                        }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(spec.cmd, spec.title, payload)
                    }
                    val ok = successCheck(result)
                    if (ok && reloadDelayMs > 0) delay(reloadDelayMs)
                    status = if (ok) tr("ذخیره شد.")
                    else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    // busy stays on until the reload finishes.
                    if (ok) load(keepStatus = true) else busy = false
                }
            }
        )
    }
}

// ------------------------------------------------------------ traffic

/**
 * Traffic load gate. The panel reads nothing but limitSwitch while the
 * limit is off, so limitSize/unit/startDate are only required when the
 * loaded limit is on; when it is on, all three must be present or a
 * save would overwrite them with defaults.
 */
internal fun trafficLoadedOk(
    limitSwitch: String?,
    limitSize: String?,
    unit: String?,
    startDate: String?
): Boolean {
    if (limitSwitch.isNullOrBlank()) return false
    val on = limitSwitch.trim() == "1" || limitSwitch.trim() == "true"
    if (!on) return true
    return !limitSize.isNullOrBlank() && !unit.isNullOrBlank() &&
        !startDate.isNullOrBlank()
}

/**
 * Canonical traffic-limit value, or null when invalid. The panel
 * itself treats limitSize as a decimal (its default is "0.00" and
 * only a numeric range is checked), so decimals such as 2.5 GB are
 * accepted end to end and posted as entered (canonicalised only in
 * spelling: "2.50" -> "2.5", ".5" -> "0.5"). Exponent/hex/NaN forms
 * the modem may not parse are rejected, never silently replaced.
 */
internal fun trafficDecimalValue(text: String): String? {
    val normalized = Validators.normalizeDigits(text).trim()
    if (!normalized.matches(Regex("^\\+?(\\d+(\\.\\d*)?|\\.\\d+)$"))) {
        return null
    }
    val value = try {
        java.math.BigDecimal(normalized.removePrefix("+"))
    } catch (e: NumberFormatException) {
        return null
    }
    if (value.signum() <= 0 ||
        value > java.math.BigDecimal("99999")
    ) {
        return null
    }
    return value.stripTrailingZeros().toPlainString()
}

/**
 * Values actually posted for a traffic save: a blank/invalid field
 * while the limit is off preserves the loaded value instead of wiping
 * it (panel defaults only when nothing was ever loaded).
 */
internal fun trafficSaveValues(
    limitOn: Boolean,
    limitSize: String,
    unit: String,
    startDate: String,
    loadedLimitSize: String,
    loadedUnit: String,
    loadedStartDate: String
): Triple<String, String, String> {
    // A valid entered value (decimal included) is posted as entered.
    // Blank/invalid while off must not overwrite the stored limit;
    // while on, the validator rejects invalid input before this runs,
    // so no entered value is ever silently substituted.
    val size = trafficDecimalValue(limitSize)
        ?: trafficDecimalValue(loadedLimitSize) ?: "1"
    val unitValue = unit.trim().takeIf { it in listOf("0", "1", "2") }
        ?: loadedUnit.takeIf { it in listOf("0", "1", "2") } ?: "1"
    val day = Validators.normalizeDigits(startDate).trim()
    val dayValue = if (day.toIntOrNull() in 1..28) day
    else loadedStartDate.takeIf {
        Validators.normalizeDigits(it).trim().toIntOrNull() in 1..28
    }?.let { Validators.normalizeDigits(it).trim() } ?: "1"
    return Triple(size, unitValue, dayValue)
}

/**
 * Calibrate payload value: entered amount converted to MB, decimal
 * kept exactly (1.5 GB -> "1536", 1.1 MB -> "1.1", never truncated
 * to whole MB). Null when the entered value is not a valid decimal.
 */
internal fun trafficCalibrateUsedFlow(value: String, unit: String): String? {
    val canonical = trafficDecimalValue(value) ?: return null
    val factor = when (unit) {
        "1" -> java.math.BigDecimal(1024)
        "2" -> java.math.BigDecimal(1048576)
        else -> java.math.BigDecimal.ONE
    }
    return java.math.BigDecimal(canonical).multiply(factor)
        .stripTrailingZeros().toPlainString()
}

@Composable
internal fun TrafficCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var limitOn by remember { mutableStateOf(false) }
    var limitSize by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("1") }
    var startDate by remember { mutableStateOf("1") }
    // As loaded from the modem, for preserve-on-save while off.
    var loadedLimitSize by remember { mutableStateOf("") }
    var loadedUnit by remember { mutableStateOf("") }
    var loadedStartDate by remember { mutableStateOf("") }
    var usedMb by remember { mutableStateOf<Double?>(null) }
    var calibrateValue by remember { mutableStateOf("") }
    var calibrateUnit by remember { mutableStateOf("1") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) { client.getCmd(337, tr("ترافیک")) }
            val json = result.json
            // limitSwitch is required; with the limit on, limitSize,
            // unit and startDate too. While off the panel reads
            // nothing else, so a save stays possible and preserves
            // whatever was loaded. An empty/partial reply with the
            // limit on must not enable saving defaults over it.
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                trafficLoadedOk(
                    json.str("limitSwitch").ifEmpty { null },
                    json.str("limitSize").ifEmpty { null },
                    json.str("flow_limit_unit").ifEmpty { null },
                    json.str("startDate").ifEmpty { null }
                )
            if (loadedOk && json != null) {
                limitOn = json.switchOn("limitSwitch")
                loadedLimitSize = json.str("limitSize")
                loadedUnit = json.str("flow_limit_unit")
                loadedStartDate = json.str("startDate")
                limitSize = loadedLimitSize
                unit = loadedUnit.ifEmpty { "1" }
                startDate = loadedStartDate.ifEmpty { "1" }
                usedMb = json.str("mon_download_flow").toDoubleOrNull()
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) reloadFailedMessage(status, result.error)
                else result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
        }
    }

    fun validate(action: String): String? {
        val day = Validators.normalizeDigits(startDate).trim().toIntOrNull()
        // While the limit is off the panel does not read startDate, so
        // saving (e.g. just turning the limit off) is not blocked by a
        // missing/invalid day; the loaded day is preserved instead.
        if (action == "save" && limitOn && (day == null || day !in 1..28)) {
            return tr("روز شروع دوره باید بین ۱ تا ۲۸ باشد.")
        }
        if (action == "save" && limitOn &&
            trafficDecimalValue(limitSize) == null
        ) {
            return tr("مقدار سقف باید عددی بزرگ‌تر از صفر و حداکثر ۹۹۹۹۹ باشد.")
        }
        if (action == "calibrate") {
            // Never send usedFlow=0 for a typo or a sub-megabyte value:
            // after conversion to MB at least 1 MB must remain.
            val parsed = trafficDecimalValue(calibrateValue)?.toDoubleOrNull()
            if (parsed == null || !parsed.isFinite() || parsed <= 0.0 ||
                parsed > 99999.0
            ) {
                return tr("مصرف واقعی باید عددی بزرگ‌تر از صفر و حداکثر ۹۹۹۹۹ باشد؛ چیزی ثبت نشد.")
            }
            val mb = when (calibrateUnit) {
                "1" -> parsed * 1024.0
                "2" -> parsed * 1048576.0
                else -> parsed
            }
            if (mb < 1.0) {
                return tr("مصرف واقعی بعد از تبدیل کمتر از یک مگابایت می‌شود؛ مقدار بزرگ‌تری وارد کن، چیزی ثبت نشد.")
            }
        }
        return null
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
            Button(
                onClick = {
                    val problem = validate("save")
                    if (problem != null) {
                        status = problem; statusError = true
                    } else confirmAction = "save"
                },
                enabled = !busy && loadedOk
            ) {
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
            OutlinedButton(
                onClick = {
                    val problem = validate("calibrate")
                    if (problem != null) {
                        status = problem; statusError = true
                    } else confirmAction = "calibrate"
                },
                enabled = !busy && loadedOk
            ) {
                Text(tr("ثبت مصرف واقعی"))
            }
            OutlinedButton(onClick = { confirmAction = "clear" }, enabled = !busy && loadedOk) {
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
                val problem = validate(action)
                if (problem != null) {
                    status = problem
                    statusError = true
                    return@ConfirmDialog
                }
                val calibrateUsedFlow =
                    trafficCalibrateUsedFlow(calibrateValue, calibrateUnit)
                busy = true
                scope.launch {
                    val payload = when (action) {
                        "clear" -> JSONObject().put("statisticsReset", "1")
                        "calibrate" -> {
                            val usedFlow = calibrateUsedFlow ?: return@launch
                            JSONObject()
                                .put("statisticsReset", "1")
                                .put("usedFlow", usedFlow)
                        }
                        else -> {
                            val (size, unitValue, dayValue) =
                                trafficSaveValues(
                                    limitOn, limitSize, unit, startDate,
                                    loadedLimitSize, loadedUnit,
                                    loadedStartDate
                                )
                            JSONObject()
                                .put("limitSwitch", if (limitOn) 1 else 0)
                                .put("limitSize", size)
                                .put("flow_limit_unit", unitValue)
                                .put("startDate", dayValue)
                        }
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(337, tr("ترافیک"), payload)
                    }
                    val ok = if (action == "save") successOne(result)
                    else result.ok && result.json != null &&
                        !ModemClient.hasErrorIndicators(result.json)
                    status = if (ok) tr("انجام شد.")
                    else result.error ?: tr("ناموفق بود")
                    statusError = !ok
                    if (ok) load(keepStatus = true) else busy = false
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
    var loadedOk by remember { mutableStateOf(false) }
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

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(134, tr("وضعیت سیم‌کارت"))
            }
            val json = result.json
            // PIN/PUK lock state and the PIN-check switch must all be
            // known; a missing one is shown as unknown, never as off.
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                json.hasValue("lock_pin_flag") &&
                json.hasValue("lock_puk_flag") &&
                json.hasValue("lock_pin_switch")
            if (loadedOk && json != null) {
                pinLocked = json.switchOn("lock_pin_flag")
                pukLocked = json.switchOn("lock_puk_flag")
                pinSwitchOn = json.switchOn("lock_pin_switch")
                pinLeft = json.str("pin_left_times")
                pukLeft = json.str("puk_left_times")
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) reloadFailedMessage(status, result.error)
                else result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
        }
    }

    // Attempts left, parsed as a number: unknown (missing/non-numeric)
    // or exhausted (<= 0) disables the action instead of guessing.
    val pinLeftCount = Validators.normalizeDigits(pinLeft).trim()
        .toIntOrNull()
    val pukLeftCount = Validators.normalizeDigits(pukLeft).trim()
        .toIntOrNull()
    val pinActionEnabled = pinLeftCount != null && pinLeftCount > 0
    val pukActionEnabled = pukLeftCount != null && pukLeftCount > 0

    fun validate(action: String): String? {
        if (action in listOf("enable", "disable", "unlock", "change") &&
            !pinActionEnabled
        ) {
            return tr("تعداد تلاش باقی‌مانده‌ی PIN مشخص نیست یا تمام شده است؛ PIN وارد نکن.")
        }
        if (action == "puk" && !pukActionEnabled) {
            return tr("تعداد تلاش باقی‌مانده‌ی PUK مشخص نیست یا تمام شده است؛ PUK وارد نکن.")
        }
        val validPin = pin.length in 4..8
        val validNew = newPin.length in 4..8 && newPin == confirmPin
        return when (action) {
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
    }

    fun requestConfirm(action: String) {
        val problem = validate(action)
        if (problem != null) {
            status = problem
            statusError = true
        } else {
            confirmAction = action
        }
    }

    LaunchedEffect(Unit) { load() }

    @Composable
    fun pinField(label: String, value: String, onChange: (String) -> Unit) {
        var showPin by remember(label) { mutableStateOf(false) }
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(Validators.normalizeDigits(it).filter { c -> c in '0'..'9' }.take(8)) },
            label = { Text(tr(label)) },
            singleLine = true,
            visualTransformation = if (showPin) {
                androidx.compose.ui.text.input.VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = { PasswordEyeToggle(showPin) { showPin = !showPin } },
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
            if (!loadedOk) tr("نامشخص")
            else if (pinSwitchOn) tr("روشن") else tr("خاموش")
        )
        if (pinLocked) KeyValueRow(tr("وضعیت"), tr("منتظر وارد کردن PIN"))
        if (pukLocked) KeyValueRow(tr("وضعیت"), tr("قفل شده؛ PUK لازم است"))
        if (pinLeft.isNotEmpty()) KeyValueRow(tr("تلاش باقی‌مانده‌ی PIN"), pinLeft)
        if (pukLeft.isNotEmpty()) KeyValueRow(tr("تلاش باقی‌مانده‌ی PUK"), pukLeft)
        Text(
            tr("هشدار: PIN اشتباه چند بار پشت سر هم، سیم‌کارت را قفل می‌کند و PUK اشتباه آن را برای همیشه می‌سوزاند."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
        if (pinLeftCount != null && pinLeftCount <= 0) {
            Text(
                tr("تلاش PIN تمام شده است؛ دیگر PIN وارد نکن و فقط از PUK استفاده کن."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        } else if (loadedOk && pinLeftCount == null) {
            Text(
                tr("تعداد تلاش باقی‌مانده‌ی PIN از مودم خوانده نشد؛ برای امنیت، کارهای PIN غیرفعال است."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        if (pukLeftCount != null && pukLeftCount <= 0) {
            Text(
                tr("تلاش PUK تمام شده است؛ سیم‌کارت ممکن است برای همیشه سوخته باشد."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
        Spacer(Modifier.height(8.dp))
        pinField(tr("PIN فعلی"), pin) { pin = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { requestConfirm(if (pinSwitchOn) "disable" else "enable") },
                enabled = !busy && loadedOk && pinActionEnabled
            ) {
                Text(if (pinSwitchOn) tr("خاموش کردن بررسی PIN") else tr("روشن کردن بررسی PIN"))
            }
            if (pinLocked) {
                OutlinedButton(onClick = { requestConfirm("unlock") }, enabled = !busy && loadedOk && pinActionEnabled) {
                    Text(tr("باز کردن قفل با PIN"))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("تغییر PIN"), fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(6.dp))
        pinField(tr("PIN جدید"), newPin) { newPin = it }
        pinField(tr("تکرار PIN جدید"), confirmPin) { confirmPin = it }
        Button(onClick = { requestConfirm("change") }, enabled = !busy && loadedOk && pinActionEnabled) {
            Text(tr("تغییر PIN"))
        }
        if (pukLocked) {
            Spacer(Modifier.height(12.dp))
            Text(tr("باز کردن با PUK"), fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.height(6.dp))
            pinField(tr("کد PUK (۸ رقم)"), puk) { puk = it }
            Button(onClick = { requestConfirm("puk") }, enabled = !busy && loadedOk && pukActionEnabled) {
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
            text = when (action) {
                "puk" -> tr("هشدار جدی: PUK اشتباه می‌تواند سیم‌کارت را برای همیشه بسوزاند و دیگر قابل برگشت نیست. فقط اگر از درستی کد PUK و PIN جدید کاملاً مطمئنی ادامه بده.")
                "enable" -> tr("بررسی PIN روشن می‌شود؛ از این به بعد هر بار مودم روشن شود PIN لازم است. PIN اشتباه چند بار پشت سر هم سیم‌کارت را قفل می‌کند. مطمئنی؟")
                "disable" -> tr("بررسی PIN خاموش می‌شود و سیم‌کارت بدون PIN کار می‌کند. مطمئنی؟")
                "change" -> tr("PIN سیم‌کارت عوض می‌شود؛ PIN جدید را یادداشت کن. مطمئنی؟")
                else -> tr("اگر PIN اشتباه باشد، سیم‌کارت ممکن است قفل شود و به PUK نیاز پیدا کند. مطمئنی؟")
            },
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                val problem = validate(action)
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
                    val ok = ModemClient.messageZeroSuccess(result)
                    status = if (ok) tr("انجام شد؛ چند ثانیه صبر کن و دوباره بخوان.")
                    else result.error ?: tr("ناموفق بود؛ PIN را بررسی کن.")
                    statusError = !ok
                    pin = ""; puk = ""; newPin = ""; confirmPin = ""
                    delay(5000)
                    load(keepStatus = true)
                }
            }
        )
    }
}

// ------------------------------------------------------------ SIM switch / display / UE

@Composable
internal fun SimSwitchCard(client: ModemClient) {
    InternetFormCard(
        client,
        FormSpec(
            title = tr("تعویض سیم‌کارت"),
            cmd = 246,
            disconnectRisk = true,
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
        ),
        successCheck = {
            ModemClient.strictSuccessBase(it) && it.json?.str("flag") == "1"
        },
        reloadDelayMs = 3000,
        loadedCheck = { it.hasValue("current_card_type") },
        noChangeMessage = tr("سیم فعال همان است که انتخاب شده؛ تغییری نکرده و چیزی فرستاده نشد."),
        confirmText = tr("هشدار: سیم فعال عوض می‌شود و اتصال اینترنت قطع می‌شود؛ مودم ممکن است ری‌استارت شود و اگر سیم انتخاب‌شده فعال نباشد اینترنت قطع می‌ماند. مطمئنی؟")
    )
}

@Composable
internal fun DisplaySolutionCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf("A") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(235, tr("نمایش 4G/5G"))
            }
            loadedOk = result.ok && result.json != null &&
                !ModemClient.hasErrorIndicators(result.json) &&
                result.json.str("buffer") in listOf("A", "B", "C", "D")
            if (loadedOk) {
                value = result.json.str("buffer")
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) reloadFailedMessage(status, result.error)
                else result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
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
            Button(onClick = { confirm = true }, enabled = !busy && loadedOk) { Text(tr("ذخیره")) }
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
                    val ok = successOne(result)
                    status = if (ok) tr("ذخیره شد.") else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load(keepStatus = true) else busy = false
                }
            }
        )
    }
}

@Composable
internal fun UeConfigCard(client: ModemClient) {
    InternetFormCard(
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
        ),
        successCheck = { successTruthy(it) },
        loadedCheck = { json ->
            json.hasField("srs_sw") && json.hasField("lteSwitch") &&
                json.hasField("nrSwitch")
        },
        // Panel asymmetry: srs_sw is on only for "1", while the MIMO
        // switches are on for anything except "0".
        normalizeSwitch = { key, value ->
            if (key == "srs_sw") {
                if (value.trim() == "1") "1" else "0"
            } else {
                if (value.trim() != "0") "1" else "0"
            }
        }
    )
}

// ------------------------------------------------------------ network extras

private data class NetworkStep(
    val label: String,
    val cmd: Int,
    val payload: JSONObject,
    val check: (CmdResult) -> Boolean
)

@Composable
internal fun NetworkExtrasCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var roaming by remember { mutableStateOf(false) }
    var flight by remember { mutableStateOf(false) }
    var lteCa by remember { mutableStateOf(false) }
    var nrCa by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    // Values as last read from the modem; only changed fields are sent.
    var origRoaming by remember { mutableStateOf(false) }
    var origFlight by remember { mutableStateOf(false) }
    var origLteCa by remember { mutableStateOf(false) }
    var origNrCa by remember { mutableStateOf(false) }
    // nrCA is optional: some firmware omits it, and then it is neither
    // shown nor sent.
    var nrCaLoaded by remember { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(218, tr("حالت شبکه"))
            }
            val json = result.json
            loadedOk = result.ok && json != null &&
                !ModemClient.hasErrorIndicators(json) &&
                json.hasValue("roamingEnable") && json.hasValue("flightMode") &&
                json.hasValue("lteCA")
            if (loadedOk && json != null) {
                roaming = json.switchOn("roamingEnable")
                flight = json.switchOn("flightMode")
                lteCa = json.switchOn("lteCA")
                nrCaLoaded = json.hasValue("nrCA")
                nrCa = if (nrCaLoaded) json.switchOn("nrCA") else false
                origRoaming = roaming
                origFlight = flight
                origLteCa = lteCa
                origNrCa = nrCa
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) reloadFailedMessage(status, result.error)
                else result.error
                    ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = !result.unsupported
            }
            loaded = true
        } finally {
            busy = false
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
        if (nrCaLoaded) {
            ExtraSwitchRow(tr("تجمیع فرکانسی 5G (NR CA)"), nrCa) { nrCa = it }
        }
        Text(
            tr("حالت پرواز اینترنت و پیامک را کامل قطع می‌کند. رومینگ ممکن است هزینه‌ی اضافه داشته باشد."),
            color = Muted, fontSize = 13.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (roaming == origRoaming && flight == origFlight &&
                        lteCa == origLteCa &&
                        (!nrCaLoaded || nrCa == origNrCa)
                    ) {
                        status = tr("تغییری نکرده است؛ چیزی ذخیره نشد.")
                        statusError = false
                    } else {
                        confirmAction = "save"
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
            text = when {
                action == "rescan" -> tr("اتصال چند دقیقه قطع می‌شود؛ مطمئنی؟")
                flight && !origFlight -> tr("حالت پرواز روشن می‌شود و اینترنت و پیامک کامل قطع می‌شوند. مطمئنی؟")
                roaming && !origRoaming -> tr("دیتای رومینگ روشن می‌شود و ممکن است هزینه‌ی اضافه داشته باشد. مطمئنی؟")
                else -> tr("این تنظیمات روی مودم اعمال می‌شود.")
            },
            onDismiss = { confirmAction = null },
            onConfirm = {
                confirmAction = null
                busy = true
                scope.launch {
                    if (action == "rescan") {
                        val result = withContext(Dispatchers.IO) {
                            // Write-like GET: serialized via actionCmd.
                            client.actionCmd(288, tr("جست‌وجوی شبکه"))
                        }
                        val ok = result.ok && result.json.str("message") == "0"
                        status = if (ok) tr("انجام شد.")
                        else result.error ?: tr("ناموفق بود")
                        statusError = !ok
                        load(keepStatus = true)
                        return@launch
                    }
                    val messageOk: (CmdResult) -> Boolean = {
                        val m = it.json.str("message")
                        it.ok && it.json != null &&
                            !ModemClient.hasErrorIndicators(it.json) &&
                            (m == "0" || m == "" || m == "success")
                    }
                    // Only changed fields, one per call like the panel.
                    // Flight mode off goes first (so the other changes can
                    // take effect) and flight mode on goes last.
                    val steps = mutableListOf<NetworkStep>()
                    if (flight != origFlight && !flight) {
                        steps.add(
                            NetworkStep(
                                tr("حالت پرواز"), 226,
                                JSONObject().put("flightMode", "0"), messageOk
                            )
                        )
                    }
                    if (roaming != origRoaming) {
                        steps.add(
                            NetworkStep(
                                tr("دیتای رومینگ"), 220,
                                JSONObject().put(
                                    "roamingEnable", if (roaming) "1" else "0"
                                )
                            ) { successOne(it) }
                        )
                    }
                    if (lteCa != origLteCa) {
                        steps.add(
                            NetworkStep(
                                tr("تجمیع فرکانسی 4G (LTE CA)"), 226,
                                JSONObject().put("lteCA", if (lteCa) "1" else "0"),
                                messageOk
                            )
                        )
                    }
                    if (nrCaLoaded && nrCa != origNrCa) {
                        steps.add(
                            NetworkStep(
                                tr("تجمیع فرکانسی 5G (NR CA)"), 226,
                                JSONObject().put("nrCA", if (nrCa) "1" else "0"),
                                messageOk
                            )
                        )
                    }
                    if (flight != origFlight && flight) {
                        steps.add(
                            NetworkStep(
                                tr("حالت پرواز"), 226,
                                JSONObject().put("flightMode", "1"), messageOk
                            )
                        )
                    }
                    val applied = mutableListOf<String>()
                    var failedLabel: String? = null
                    var error: String? = null
                    for (step in steps) {
                        val result = withContext(Dispatchers.IO) {
                            client.postCmd(step.cmd, tr("تنظیمات شبکه"), step.payload)
                        }
                        if (step.check(result)) {
                            applied.add(step.label)
                        } else {
                            failedLabel = step.label
                            error = result.error
                            break
                        }
                    }
                    val ok = failedLabel == null
                    status = when {
                        ok -> tr("انجام شد.")
                        applied.isEmpty() -> tr(
                            "مرحله‌ی %s ناموفق بود؛ چیزی اعمال نشد."
                        ).format(failedLabel)
                        else -> tr(
                            "بخشی اعمال شد: %s. مرحله‌ی %s ناموفق بود و بقیه انجام نشد؛ وضعیت واقعی دوباره خوانده می‌شود."
                        ).format(applied.joinToString(", "), failedLabel)
                    }
                    if (!ok && error != null && applied.isEmpty()) {
                        status = tr("%s (%s)").format(status, error)
                    }
                    statusError = !ok
                    load(keepStatus = true)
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
    // null = lock state unknown: scan/select stay disabled.
    var plmnLocked by remember { mutableStateOf<Boolean?>(null) }

    fun parseList(json: JSONObject?) {
        entries.clear()
        val raw = json.str("sccan_plmn_list")
        raw.split("|").forEach { entry ->
            val parts = entry.split(",")
            if (parts.size >= 5 && parts[1].isNotBlank()) {
                val e = PlmnEntry(parts[0], parts[1], parts[2], parts[3], parts[4])
                if (entries.none { it.plmn == e.plmn && it.act == e.act }) {
                    entries.add(e)
                }
            }
        }
    }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                client.getCmd(228, tr("اپراتورها"))
            }
            val ok = result.ok && result.json != null &&
                !ModemClient.hasErrorIndicators(result.json)
            if (ok) {
                parseList(result.json)
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                // Keep the previous list; an error reply is not an empty list.
                status = if (keepStatus) reloadFailedMessage(status, result.error)
                else result.error ?: tr("خواندن از مودم ناموفق بود؛ ذخیره غیرفعال است.")
                statusError = !result.unsupported
            }
            val lockResult = withContext(Dispatchers.IO) {
                client.getCmd(219, tr("قفل PLMN"))
            }
            plmnLocked = if (lockResult.ok &&
                lockResult.json.str("lockPlmn") in listOf("0", "1")
            ) {
                lockResult.json.str("lockPlmn") == "1"
            } else {
                null
            }
            loaded = true
        } finally {
            busy = false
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
                            enabled = !busy && plmnLocked == false
                        ) { Text(tr("انتخاب")) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { confirmAction = "scan" }, enabled = !busy && plmnLocked == false) {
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
        Text(
            tr("روی این فریمور اسکن PLMN در پنل هم درست کار نمی‌کند؛ اگر لیست خالی ماند، مشکل از مودم است."),
            color = Muted, fontSize = 13.sp
        )
        if (plmnLocked == true) {
            Text(
                tr("قفل PLMN روشن است؛ اسکن و انتخاب دستی غیرفعال‌اند."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        } else if (plmnLocked == null && loaded) {
            Text(
                tr("وضعیت قفل PLMN مشخص نیست؛ اسکن و انتخاب دستی غیرفعال‌اند."),
                color = Color(0xFFFCA5A5), fontSize = 13.sp
            )
        }
    }

    InternetFormCard(
        client,
        FormSpec(
            title = tr("قفل PLMN"),
            cmd = 219,
            disconnectRisk = true,
            fields = listOf(
                FField("lockPlmn", tr("قفل PLMN فعال باشد"), FType.SWITCH),
                FField("lockPlmnList", tr("لیست PLMNها با کاما"), FType.TEXT)
            ),
            note = tr("هر PLMN پنج یا شش رقم است؛ حداکثر ۶۴ مورد. قفل اشتباه یعنی قطع کامل اینترنت.")
        ),
        validator = { values ->
            val items = Validators.normalizeDigits(values["lockPlmnList"].orEmpty())
                .replace("،", ",")
                .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            when {
                // Turning the lock off is never blocked by the list.
                values["lockPlmn"] != "1" -> null
                items.isEmpty() ->
                    tr("برای روشن کردن قفل PLMN دست‌کم یک PLMN لازم است.")
                items.size > 64 -> tr("حداکثر ۶۴ PLMN می‌توان ثبت کرد.")
                items.any { it.length !in 5..6 || !it.all { c -> c in '0'..'9' } } ->
                    tr("هر PLMN باید پنج یا شش رقم باشد.")
                items.distinct().size != items.size ->
                    tr("PLMN تکراری در لیست هست.")
                else -> null
            }
        },
        loadedCheck = { json ->
            json.hasValue("lockPlmn") && json.hasField("lockPlmnList")
        },
        buildPayloadWithLoaded = { values, loaded ->
            // Panel sends the list even when turning off, so preserve
            // the loaded list instead of a half-edited invalid one.
            val list = if (values["lockPlmn"] == "1") {
                Validators.normalizeDigits(values["lockPlmnList"].orEmpty())
                    .replace("،", ",")
                    .split(",").map { it.trim() }
                    .filter { it.isNotEmpty() }.joinToString(",")
            } else {
                loaded?.optString("lockPlmnList").orEmpty()
            }
            JSONObject()
                .put("lockPlmn", values["lockPlmn"].orEmpty().ifEmpty { "0" })
                .put("lockPlmnList", list)
        }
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
                    val ok = if (action == "scan") {
                        // Trust the returned list only on a strict
                        // success: a failed/expired scan can still
                        // carry a stale cached list.
                        ModemClient.strictSuccessBase(result) &&
                            result.json.str("sccan_plmn_list").isNotEmpty()
                    } else {
                        ModemClient.messageZeroSuccess(result)
                    }
                    status = if (ok) tr("انجام شد؛ لیست را دوباره بخوان.")
                    else result.error ?: tr("ناموفق بود")
                    statusError = !ok
                    if (ok && result.json != null) {
                        parseList(result.json)
                    }
                    load(keepStatus = true)
                }
            }
        )
    }
}

// ------------------------------------------------------------ phonebook

/**
 * A phonebook row Id is only usable for edit/delete when it is a plain
 * non-negative number (JSON number or digit string). Missing, null,
 * blank or comma-carrying values are rejected: delId accepts a
 * comma-joined list, so a crafted Id could delete several contacts.
 */
internal fun phonebookIdValid(contact: JSONObject?): Boolean {
    if (contact == null || !ModemClient.present(contact, "Id")) {
        return false
    }
    val raw = contact.opt("Id")
    val text = Validators.normalizeDigits(raw?.toString().orEmpty()).trim()
    return text.isNotEmpty() && text.all { it in '0'..'9' }
}

@Composable
internal fun PhonebookTab(client: ModemClient) {
    val scope = rememberCoroutineScope()
    val contacts = remember { mutableStateListOf<JSONObject>() }
    var loaded by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }
    var total by remember { mutableStateOf("") }
    var capacity by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    // Add/edit payload awaiting the confirm-before-change dialog.
    var pendingSave by remember { mutableStateOf<JSONObject?>(null) }
    var pendingIsEdit by remember { mutableStateOf(false) }

    suspend fun load(keepStatus: Boolean = false) {
        busy = true
        try {
            val fresh = mutableListOf<JSONObject>()
            var page = 1
            var totalCount: Int? = null
            var seenTotal: String? = null
            var lastOk = true
            var lastError: String? = null
            var lastUnsupported = false
            // Duplicate-page guard + page cap: a modem that ignores
            // page_num (or reports an absurd total) must not produce a
            // duplicated/truncated list that looks complete.
            val maxPages = 100
            val seenPageSignatures = mutableSetOf<String>()
            val seenContactKeys = mutableSetOf<String>()
            var truncated = false
            while (page <= maxPages) {
                if (totalCount != null && fresh.size >= totalCount) break
                // Sanity cap from the reported total: never fetch more
                // pages than the total can fill (plus the first page).
                if (totalCount != null &&
                    page > (totalCount + 9) / 10 + 1
                ) {
                    truncated = fresh.size < totalCount
                    break
                }
                val result = withContext(Dispatchers.IO) {
                    client.getCmd(
                        361, tr("دفترچه تلفن"),
                        JSONObject().put("subcmd", 0).put("per_page", 10)
                            .put("page_num", page)
                    )
                }
                val json = result.json
                val data = ModemClient.phonebookData(json)
                if (!result.ok || json == null || data == null ||
                    ModemClient.hasErrorIndicators(json)
                ) {
                    lastOk = false
                    lastError = result.error
                    lastUnsupported = result.unsupported
                    break
                }
                if (json.str("dev_used_record_number").isNotEmpty()) {
                    total = json.str("dev_used_record_number")
                    seenTotal = total
                }
                if (json.str("dev_max_record_number").isNotEmpty()) {
                    capacity = json.str("dev_max_record_number")
                }
                totalCount = seenTotal?.let {
                    Validators.normalizeDigits(it).trim().toIntOrNull()
                }
                val capacityCount = Validators.normalizeDigits(capacity)
                    .trim().toIntOrNull()
                if (totalCount != null && (totalCount < 0 ||
                        totalCount > maxPages * 10 ||
                        (capacityCount != null && capacityCount > 0 &&
                            totalCount > capacityCount))
                ) {
                    // Absurd total: the list cannot be trusted complete.
                    truncated = true
                    break
                }
                val signature = data.toString()
                if (data.length() > 0 && !seenPageSignatures.add(signature)) {
                    truncated = true
                    break
                }
                var addedNew = 0
                var hasNonObject = false
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i)
                    if (item == null) {
                        hasNonObject = true
                        continue
                    }
                    val key = item.opt("Id")?.toString()
                        ?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: item.toString()
                    if (seenContactKeys.add(key)) {
                        fresh.add(item)
                        addedNew++
                    }
                }
                if (hasNonObject) {
                    truncated = true
                    break
                }
                if (data.length() > 0 && addedNew == 0) {
                    // Same contacts again: duplicate page.
                    truncated = true
                    break
                }
                // Without dev_used_record_number, a full page means there
                // may be another one; a short page is the last.
                if (data.length() == 0) break
                if (totalCount == null && data.length() < 10) break
                page++
            }
            if (page > maxPages &&
                (totalCount == null || fresh.size < totalCount)
            ) {
                truncated = true
            }
            if (totalCount != null && fresh.size < totalCount) {
                truncated = true
            }
            if (truncated) {
                lastOk = false
                if (lastError == null) {
                    lastError = tr("خواندن دفترچه تلفن کامل نشد؛ فهرست ممکن است ناقص باشد و ویرایش غیرفعال است.")
                }
            }
            if (lastOk || fresh.isNotEmpty()) {
                contacts.clear()
                contacts.addAll(fresh)
            }
            loaded = true
            loadedOk = lastOk
            if (lastOk) {
                if (!keepStatus) {
                    status = null
                    statusError = false
                }
            } else {
                status = if (keepStatus) {
                    reloadFailedMessage(status, lastError)
                } else {
                    lastError ?: tr("خواندن دفترچه تلفن ناموفق بود")
                }
                statusError = !lastUnsupported
            }
        } finally {
            busy = false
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
            // Edit/delete need a valid numeric Id: a missing/blank/
            // comma-carrying Id could edit or delete the wrong (or
            // several) contacts, so those rows stay read-only.
            val validId = phonebookIdValid(contact)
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
                    if (!validId) {
                        Text(
                            tr("شناسه‌ی این مخاطب معتبر نیست؛ ویرایش و حذف آن غیرفعال است."),
                            fontSize = 12.sp, color = Color(0xFFFCA5A5)
                        )
                    }
                }
                TextButton(
                    onClick = { editing = contact },
                    enabled = !busy && loadedOk && validId
                ) {
                    Text(tr("ویرایش"))
                }
                TextButton(
                    onClick = { deleting = contact },
                    enabled = !busy && loadedOk && validId
                ) {
                    Text(tr("حذف"), color = Color(0xFFFCA5A5))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val cap = capacity.toIntOrNull()
                    val used = total.toIntOrNull() ?: contacts.size
                    if (cap != null && cap > 0 && used >= cap) {
                        status = tr("دفترچه تلفن پر است؛ اول یک مخاطب را حذف کن.")
                        statusError = true
                    } else {
                        adding = true
                    }
                },
                enabled = !busy && loadedOk
            ) {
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
                if (isEdit && !phonebookIdValid(editing)) {
                    adding = false
                    editing = null
                    status = tr("شناسه‌ی این مخاطب معتبر نیست؛ ویرایش و حذف آن غیرفعال است.")
                    statusError = true
                    return@PhonebookEditDialog
                }
                adding = false
                editing = null
                // Confirm before changing the modem phonebook.
                pendingSave = payload
                pendingIsEdit = isEdit
            }
        )
    }

    pendingSave?.let { payload ->
        ConfirmDialog(
            title = if (pendingIsEdit) tr("ویرایش مخاطب؟")
            else tr("افزودن مخاطب؟"),
            text = tr("«%s» در دفترچه تلفن مودم ذخیره می‌شود.")
                .format(payload.str("name")),
            onDismiss = { pendingSave = null },
            onConfirm = {
                pendingSave = null
                val isEdit = pendingIsEdit
                if (isEdit && !phonebookIdValid(payload)) {
                    status = tr("شناسه‌ی این مخاطب معتبر نیست؛ ویرایش و حذف آن غیرفعال است.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    payload.put("subcmd", if (isEdit) 1 else 0)
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(360, tr("دفترچه تلفن"), payload)
                    }
                    val ok = ModemClient.messageZeroSuccess(result)
                    status = if (ok) tr("ذخیره شد.") else result.error ?: tr("ذخیره ناموفق بود")
                    statusError = !ok
                    if (ok) load(keepStatus = true) else busy = false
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
                if (!phonebookIdValid(contact)) {
                    status = tr("شناسه‌ی این مخاطب معتبر نیست؛ ویرایش و حذف آن غیرفعال است.")
                    statusError = true
                    return@ConfirmDialog
                }
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            362, tr("دفترچه تلفن"),
                            JSONObject().put("subcmd", 0)
                                .put("delId", contact.opt("Id") ?: contact.str("Id"))
                        )
                    }
                    val ok = ModemClient.messageZeroSuccess(result)
                    status = if (ok) tr("حذف شد.") else result.error ?: tr("حذف ناموفق بود")
                    statusError = !ok
                    if (ok) load(keepStatus = true) else busy = false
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

    AppAlertDialog(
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
                fun normalizedNumber(value: String): String =
                    Validators.normalizeDigits(value).trim()
                val emailText = email.trim()
                val emailOk = emailText.isEmpty() ||
                    (emailText.length <= 99 &&
                        Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
                            .matches(emailText) &&
                        !emailText.contains("..") &&
                        !emailText.startsWith(".") &&
                        !emailText.substringBefore("@").endsWith(".") &&
                        !emailText.substringAfter("@").startsWith(".") &&
                        !emailText.endsWith("."))
                error = when {
                    name.isBlank() -> tr("نام لازم است.")
                    !phonePattern.matches(normalizedNumber(mobile)) ->
                        tr("شماره موبایل درست نیست.")
                    home.isNotBlank() &&
                        !phonePattern.matches(normalizedNumber(home)) ->
                        tr("تلفن خانه درست نیست.")
                    office.isNotBlank() &&
                        !phonePattern.matches(normalizedNumber(office)) ->
                        tr("تلفن محل کار درست نیست.")
                    !emailOk -> tr("ایمیل درست نیست.")
                    else -> null
                }
                if (error == null) {
                    // Edit starts from the original row so location, the
                    // Id type and any unknown fields survive round-trip.
                    val payload = if (contact != null) {
                        JSONObject(contact.toString())
                    } else {
                        JSONObject().put("location", "1")
                    }
                    if (!payload.has("location")) payload.put("location", "1")
                    payload
                        .put("name", name.trim())
                        .put("mobilNumber", normalizedNumber(mobile))
                        .put("homeNumber", normalizedNumber(home))
                        .put("officeNumber", normalizedNumber(office))
                        .put("email", emailText)
                        .put("group", group)
                    onSave(payload)
                }
            }) { Text(tr("ذخیره")) }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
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
    fun zeroDash(value: String): String = if (value == "0") "-" else value
    val cqiA = zeroDash(radio.str("CQI"))
    val cqiB = zeroDash(radio.str("CQI_5G"))
    add(
        "CQI",
        when {
            cqiA.isNotEmpty() && cqiB.isNotEmpty() -> "$cqiA / $cqiB"
            cqiA.isNotEmpty() -> cqiA
            else -> cqiB
        }
    )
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
            if (radio.switchOn("ul64qam_support")) tr("بله") else tr("نه")
        )
    }
    if (radio.str("dl256qam_support").isNotEmpty()) {
        add(
            tr("پشتیبانی 256QAM دانلود"),
            if (radio.switchOn("dl256qam_support")) tr("بله") else tr("نه")
        )
    }
    add("Rank", pair("rank_4g", "rank_5g"))
    add("TAC", pair("tac_4g", "tac_5g"))
    add(tr("PLMN اپراتور"), radio.str("PLMN"))
    val dialSeconds = radio.str("dial_time").toLongOrNull()
    add(
        tr("مدت اتصال فعلی"),
        if (dialSeconds == null || dialSeconds < 0) {
            radio.str("dial_time")
        } else {
            val days = dialSeconds / 86400
            val hours = (dialSeconds % 86400) / 3600
            val minutes = (dialSeconds % 3600) / 60
            val seconds = dialSeconds % 60
            when {
                days > 0 -> tr("%s روز و %s ساعت و %s دقیقه")
                    .format(days, hours, minutes)
                hours > 0 -> tr("%s ساعت و %s دقیقه").format(hours, minutes)
                minutes > 0 -> tr("%s دقیقه و %s ثانیه").format(minutes, seconds)
                else -> tr("%s ثانیه").format(seconds)
            }
        }
    )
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
    val portRates = device.str("negotiatton_rate").split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { token ->
            val value = token.toDoubleOrNull()
            when {
                value == null -> token
                value <= 0.0 -> null
                value % 1.0 == 0.0 -> value.toLong().toString()
                else -> value.toString().trimEnd('0').trimEnd('.')
            }
        }
    addDevice(tr("سرعت پورت‌ها (Mbps)"), portRates.joinToString(", "))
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
    var busy by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }
    LaunchedEffect(reloadKey) {
        busy = true
        try {
            result = withContext(Dispatchers.IO) {
                client.getCmd(282, tr("دکل‌های همسایه"))
            }
        } finally {
            busy = false
        }
    }

    SectionCard(tr("دکل‌های همسایه")) {
        val r = result
        if (r == null) {
            Text(tr("در حال خواندن از مودم…"), color = Muted)
            return@SectionCard
        }
        if (!r.ok || r.json == null ||
            ModemClient.hasErrorIndicators(r.json)
        ) {
            // An error-shaped JSON reply is an error, not an empty list.
            StatusLine(
                r.error ?: tr("خواندن دکل‌های همسایه ناموفق بود."),
                !r.unsupported
            )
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
        OutlinedButton(
            onClick = {
                result = null
                reloadKey++
            },
            enabled = !busy
        ) { Text(tr("خواندن دوباره")) }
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
    InfoCard(client, 421, tr("کالیبراسیون WCDMA"))
    InfoCard(client, 273, tr("اطلاعات ENDC"))
    InfoCard(client, 274, tr("حافظه و فایل‌سیستم"))
}
