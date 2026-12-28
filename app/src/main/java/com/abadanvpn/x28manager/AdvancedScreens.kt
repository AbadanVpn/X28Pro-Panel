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

// ------------------------------------------------------------ network mode

// Exactly the modes the modem panel itself offers (verified from the
// user's panel screenshots, 2026-12-22).
internal val NETWORK_MODES = listOf(
    "2" to "فقط 3G", "4" to "فقط 4G", "40" to "فقط 4G TDD",
    "20" to "فقط 4G FDD", "6" to "4G/3G", "C" to "فقط 5G NSA",
    "10" to "فقط 5G SA", "1C" to "5G (SA+NSA)/4G", "1E" to "خودکار"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkModeCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(256, tr("حالت شبکه"))
        }
        val json = result.json
        val loadedMode = json?.optString("networkMode").orEmpty().uppercase()
        // Empty/unknown mode is a load failure, never a default: Apply
        // stays disabled until a known mode is read from the modem.
        if (result.ok && json != null &&
            loadedMode in NETWORK_MODES.map { it.first }
        ) {
            loadFailed = false
            mode = loadedMode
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
            loadFailed = true
            mode = ""
            status = result.error ?: tr("خواندن حالت شبکه ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("حالت شبکه (4G/5G)")) {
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
        AppDropdown(
            label = "حالت شبکه",
            value = mode,
            options = NETWORK_MODES,
            enabled = !busy,
            onChange = { mode = it }
        )
        Button(
            onClick = { confirmSave = true },
            enabled = !busy && mode in NETWORK_MODES.map { it.first },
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
                    // busy held through the reload delay.
                    if (result.ok) {
                        delay(3000)
                        if (load(keepFormOnFailure = true)) {
                            status = tr("حالت شبکه اعمال شد.")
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

// ------------------------------------------------------------ band lock

internal fun hexToBits(hex: String): String {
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
internal fun supportedBands(hex: String): List<Int> {
    val bits = hexToBits(hex).reversed()
    return bits.indices.filter { bits[it] == '1' }.map { it + 1 }
}

private fun lockedBands(maskHex: String): Set<Int> = supportedBands(maskHex).toSet()

/** Strict hex: no whitespace, no invalid chars, non-empty unless allowed. */
internal fun isValidBandHex(hex: String, allowEmpty: Boolean): Boolean =
    if (hex.isEmpty()) allowEmpty else hex.matches(Regex("[0-9A-Fa-f]+"))

internal fun bandsToHex(bands: Set<Int>): String {
    if (bands.isEmpty()) return ""
    val size = maxOf(128, bands.maxOrNull() ?: 128)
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

/** Mask bits outside the supported (all_band) set; kept on save. */
internal fun preservedBandBits(
    maskHex: String,
    supported: Collection<Int>
): Set<Int> = lockedBands(maskHex) - supported.toSet()

/**
 * Save mask: the selected supported bands plus every bit of the
 * original mask that lies outside all_band, so a save never silently
 * drops bands the panel's supported list does not mention.
 */
internal fun bandMaskWithPreserved(
    selected: Collection<Int>,
    supported: Collection<Int>,
    originalMaskHex: String
): String = bandsToHex(
    selected.intersect(supported.toSet()) +
        preservedBandBits(originalMaskHex, supported)
)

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
    // Original masks, so bits outside all_band survive the save.
    var originalMask4g by remember { mutableStateOf("") }
    var originalMask5g by remember { mutableStateOf("") }
    var rawBand by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(161, tr("قفل باند"))
        }
        val json = result.json
        // BOTH bands, both switches and both masks must be present and
        // valid hex (no OR, no defaults written back over the modem).
        val gateOk = result.ok && json != null &&
            isValidBandHex(json.optString("all_band_4g"), allowEmpty = false) &&
            isValidBandHex(json.optString("all_band_5g"), allowEmpty = false) &&
            json.optString("band_4g_switch") in listOf("0", "1") &&
            json.optString("band_5g_switch") in listOf("0", "1") &&
            json.has("band_4g_mask") && json.has("band_5g_mask") &&
            isValidBandHex(json.optString("band_4g_mask"), allowEmpty = true) &&
            isValidBandHex(json.optString("band_5g_mask"), allowEmpty = true)
        if (gateOk && json != null) {
            lock4g = json.optString("band_4g_switch") == "1"
            lock5g = json.optString("band_5g_switch") == "1"
            supported4g = supportedBands(json.optString("all_band_4g"))
            supported5g = supportedBands(json.optString("all_band_5g"))
            rawBand = json
            originalMask4g = json.optString("band_4g_mask")
            originalMask5g = json.optString("band_5g_mask")
            // Chips only offer supported bands; mask bits outside
            // all_band are preserved separately on save (below).
            selected4g.clear()
            selected4g.addAll(
                lockedBands(json.optString("band_4g_mask"))
                    .intersect(supported4g.toSet())
            )
            selected5g.clear()
            selected5g.addAll(
                lockedBands(json.optString("band_5g_mask"))
                    .intersect(supported5g.toSet())
            )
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
            status = result.error ?: tr("خواندن قفل باند ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("قفل باند فرکانسی")) {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("قفل باند 4G"), modifier = Modifier.weight(1f))
            Switch(
                checked = lock4g, onCheckedChange = { lock4g = it },
                enabled = !busy
            )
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
                        enabled = !busy,
                        label = { Text("B$band") }
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("قفل باند 5G"), modifier = Modifier.weight(1f))
            Switch(
                checked = lock5g, onCheckedChange = { lock5g = it },
                enabled = !busy
            )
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
                        enabled = !busy,
                        label = { Text("N$band") }
                    )
                }
            }
        }
        if (preservedBandBits(originalMask4g, supported4g).isNotEmpty() ||
            preservedBandBits(originalMask5g, supported5g).isNotEmpty()
        ) {
            Text(
                tr("باندهایی خارج از فهرست پشتیبانی‌شده در ماسک فعلی هست و هنگام ذخیره حفظ می‌شوند."),
                color = Muted, fontSize = 13.sp
            )
        }
        Button(
            onClick = {
                when {
                    // At-least-one is checked on the intersected set.
                    lock4g && selected4g.intersect(supported4g.toSet())
                        .isEmpty() -> {
                        status = tr("برای قفل باند 4G دست‌کم یک باند انتخاب کن")
                        statusError = true
                    }
                    lock5g && selected5g.intersect(supported5g.toSet())
                        .isEmpty() -> {
                        status = tr("برای قفل باند 5G دست‌کم یک باند انتخاب کن")
                        statusError = true
                    }
                    else -> confirmSave = true
                }
            },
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
                    val mask4g = bandMaskWithPreserved(
                        selected4g, supported4g, originalMask4g
                    )
                    val mask5g = bandMaskWithPreserved(
                        selected5g, supported5g, originalMask5g
                    )
                    // Never send an empty mask with the lock switched on.
                    if ((lock4g && mask4g.isEmpty()) ||
                        (lock5g && mask5g.isEmpty())
                    ) {
                        busy = false
                        status = tr("برای قفل باند دست‌کم یک باند پشتیبانی‌شده انتخاب کن")
                        statusError = true
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            161, tr("قفل باند"),
                            // 3G lock fields round-trip unchanged.
                            mergePreserved(
                                JSONObject()
                                    .put("band5gRadio", if (lock5g) "1" else "0")
                                    .put("band4gRadio", if (lock4g) "1" else "0")
                                    .put("lock5gBand", mask5g)
                                    .put("lock4gBand", mask4g),
                                rawBand
                            )
                        )
                    }
                    // busy held through the reload delay.
                    if (result.ok) {
                        delay(3000)
                        if (load(keepFormOnFailure = true)) {
                            status = tr("قفل باند اعمال شد.")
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

// ------------------------------------------------------------ PCI lock

/** Panel cap on PCI entries per band: maxNum, default 10. */
internal fun pciMaxNum(raw: String?): Int =
    raw?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 10

/** Parses a PCI list (Persian digits/comma accepted); null if invalid. */
internal fun parsePciList(value: String, max: Long): List<Long>? {
    val text = Validators.normalizeDigits(value)
        .replace('،', ',').trim()
    if (text.isEmpty()) return emptyList()
    val entries = text.split(",").map { it.trim() }
    if (entries.any { it.isEmpty() }) return null
    val numbers = entries.map { it.toLongOrNull() ?: return null }
    if (numbers.any { it !in 0..max }) return null
    if (numbers.distinct().size != numbers.size) return null
    return numbers
}

@Composable
internal fun PciLockCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var pciSwitch by remember { mutableStateOf("0") }
    var lockMode by remember { mutableStateOf("0") }
    var loadedLockMode by remember { mutableStateOf("0") }
    var list4g by remember { mutableStateOf("") }
    var list5g by remember { mutableStateOf("") }
    var scanResult by remember { mutableStateOf("") }
    var scanResult5g by remember { mutableStateOf("") }
    var maxNum by remember { mutableStateOf(10) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(341, tr("قفل دکل (PCI)"))
        }
        val json = result.json
        if (result.ok && json != null &&
            json.optString("pciSwitch") in listOf("0", "1", "2") &&
            json.has("pci4gList") && json.has("pci5gList")
        ) {
            pciSwitch = json.optString("pciSwitch")
            lockMode = json.optString("lockMode").takeIf { it in listOf("0","1") } ?: "0"
            loadedLockMode = lockMode
            list4g = json.optString("pci4gList")
            list5g = json.optString("pci5gList")
            maxNum = pciMaxNum(json.optString("maxNum"))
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
            status = result.error ?: tr("خواندن قفل PCI ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("قفل دکل (PCI)")) {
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
        AppDropdown(
            label = "قفل سلول (Cell Lock)",
            value = pciSwitch,
            options = listOf(
                "0" to tr("بسته (Close)"),
                "1" to tr("خودکار (Auto)"),
                "2" to tr("دستی (Manual)")
            ),
            enabled = !busy,
            onChange = { pciSwitch = it }
        )
        if (pciSwitch != "0") {
            AppDropdown(
                label = "حالت قفل",
                value = lockMode,
                options = listOf("0" to "PCI", "1" to "ECI/NCI"),
                enabled = !busy,
                onChange = { lockMode = it }
            )
        }
        if (pciSwitch != "0") {
            OutlinedTextField(
                value = list4g, onValueChange = { list4g = it },
                label = { Text(tr("PCIهای 4G با کاما، مثل 123,456")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = list5g, onValueChange = { list5g = it },
                label = { Text(tr("PCIهای 5G با کاما")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    when {
                        pciSwitch == "2" && list4g.isBlank() && list5g.isBlank() -> {
                            status = tr("برای قفل PCI دست‌کم یک PCI وارد کن")
                            statusError = true
                        }
                        pciSwitch != "0" && parsePciList(list4g, if (lockMode == "1") 268435455L else 503L) == null -> {
                            status = tr("PCIهای 4G باید عددهای ۰ تا ۵۰۳ و بدون تکرار باشند")
                            statusError = true
                        }
                        pciSwitch != "0" && parsePciList(list5g, if (lockMode == "1") 68719476735L else 1007L) == null -> {
                            status = tr("PCIهای 5G باید عددهای ۰ تا ۱۰۰۷ و بدون تکرار باشند")
                            statusError = true
                        }
                        pciSwitch != "0" && (
                            (parsePciList(list4g, if (lockMode == "1") 268435455L else 503L)?.size ?: 0) > maxNum ||
                                (parsePciList(list5g, if (lockMode == "1") 68719476735L else 1007L)?.size ?: 0) > maxNum
                            ) -> {
                            status = tr("تعداد PCIهای هر باند حداکثر %s است")
                                .format(maxNum)
                            statusError = true
                        }
                        else -> confirmSave = true
                    }
                },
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
                        fun scanRows(suffix: String): String {
                            val pcis = json?.optString("pcid_$suffix")
                                .orEmpty().split(",")
                                .map { it.trim() }.filter { it.isNotEmpty() }
                            if (pcis.isEmpty()) return ""
                            val rsrps = json?.optString("rsrp_$suffix")
                                .orEmpty().split(",")
                            val earfcns = json?.optString("earfcn_$suffix")
                                .orEmpty().split(",")
                            return pcis.indices.joinToString("\n") { i ->
                                "PCI ${pcis[i]} • " +
                                    "RSRP ${rsrps.getOrElse(i) { "-" }} • " +
                                    "EARFCN ${earfcns.getOrElse(i) { "-" }}"
                            }
                        }
                        val message = json?.optString("message").orEmpty()
                        if (result.ok && json != null &&
                            message !in listOf("500", "501", "506", "507")
                        ) {
                            scanResult = scanRows("4g")
                            scanResult5g = scanRows("5g")
                            if (scanResult.isEmpty() &&
                                scanResult5g.isEmpty()
                            ) {
                                status = tr("دکلی در اسکن دیده نشد.")
                                statusError = false
                            } else {
                                // A successful scan clears any earlier
                                // scan/save error still on screen.
                                status = null
                                statusError = false
                            }
                        } else {
                            scanResult = ""
                            scanResult5g = ""
                            status = result.error ?: tr("اسکن ناموفق بود")
                            statusError = true
                        }
                    }
                },
                enabled = !busy
            ) { Text(tr("اسکن دکل‌های اطراف")) }
        }
        if (scanResult.isNotEmpty()) {
            Text(tr("دکل‌های دیده‌شده (4G):"), fontWeight = FontWeight.Bold)
            Text(scanResult, fontSize = 14.sp)
        }
        if (scanResult5g.isNotEmpty()) {
            Text(tr("دکل‌های دیده‌شده (5G):"), fontWeight = FontWeight.Bold)
            Text(scanResult5g, fontSize = 14.sp)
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
            text = tr("هشدار: قفل PCI اشتباه می‌تواند اینترنت را کامل قطع کند و مودم دوباره وصل می‌شود. مطمئنی؟"),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    // Panel posts lockMode alone first (saveMode),
                    // then the main save without it.
                    if (pciSwitch != "0" && lockMode != loadedLockMode) {
                        val modeResult = withContext(Dispatchers.IO) {
                            client.postCmd(
                                341, tr("قفل دکل (PCI)"),
                                JSONObject().put("lockMode", lockMode)
                            )
                        }
                        if (!modeResult.ok) {
                            status = modeResult.error
                                ?: tr("اعمال ناموفق بود")
                            statusError = true
                            busy = false
                            return@launch
                        }
                        loadedLockMode = lockMode
                    }
                    val extra = JSONObject().put("pciSwitch", pciSwitch)
                    if (pciSwitch != "0") {
                        extra.put(
                            "pci4gList",
                            parsePciList(list4g, if (lockMode == "1") 268435455L else 503L).orEmpty()
                                .joinToString(",")
                        )
                            .put(
                                "pci5gList",
                                parsePciList(list5g, if (lockMode == "1") 68719476735L else 1007L).orEmpty()
                                    .joinToString(",")
                            )
                    }
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(341, tr("قفل دکل (PCI)"), extra)
                    }
                    // busy held through the reload; success status is
                    // set after it so the reload cannot erase it.
                    if (result.ok) {
                        if (load(keepFormOnFailure = true)) {
                            status = tr("قفل PCI اعمال شد.")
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


// ------------------------------------------------- local physical cell lock

/** Parses "earfcn:pci, ..." entries; null when invalid. */
internal fun parsePhyCell4g(value: String): List<Pair<Int, Int?>>? {
    val text = Validators.normalizeDigits(value).replace('،', ',').trim()
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<Pair<Int, Int?>>()
    for (entry in text.split(",").map { it.trim() }) {
        val parts = entry.split(":").map { it.trim() }
        if (parts.size !in 1..2) return null
        val freq = parts[0].toIntOrNull()?.takeIf { it in 1..16777215 }
            ?: return null
        val pci = if (parts.size == 2 && parts[1].isNotEmpty()) {
            parts[1].toIntOrNull()?.takeIf { it in 0..503 } ?: return null
        } else null
        out.add(freq to pci)
    }
    return if (out.distinct().size == out.size) out else null
}

/** Parses "band:arfcn:pci, ..." entries; null when invalid. */
internal fun parsePhyCell5g(value: String): List<Triple<Int, Int, Int?>>? {
    val text = Validators.normalizeDigits(value).replace('،', ',').trim()
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<Triple<Int, Int, Int?>>()
    for (entry in text.split(",").map { it.trim() }) {
        val parts = entry.split(":").map { it.trim() }
        if (parts.size !in 2..3) return null
        val band = parts[0].toIntOrNull()?.takeIf { it in 1..264 }
            ?: return null
        val freq = parts[1].toIntOrNull()?.takeIf { it in 1..2016666 }
            ?: return null
        val pci = if (parts.size == 3 && parts[2].isNotEmpty()) {
            parts[2].toIntOrNull()?.takeIf { it in 0..1007 } ?: return null
        } else null
        out.add(Triple(band, freq, pci))
    }
    return if (out.distinct().size == out.size) out else null
}

/**
 * Current 4G carriers from cmd 160: FREQ/PCI are "+"-separated
 * per carrier under carrier aggregation (real capture
 * 2026-12-28: FREQ "42290+43092", PCI "244+244"). Counts must
 * match and every PCI must be 0..503; anything else is null
 * (unknown), never a guessed pairing.
 */
internal fun parseCurrentPhyCell4g(
    freq: String?,
    pci: String?
): List<Pair<Int, Int>>? {
    val freqs = Validators.normalizeDigits(freq.orEmpty()).trim()
        .split("+").map { it.trim() }.filter { it.isNotEmpty() }
    val pcis = Validators.normalizeDigits(pci.orEmpty()).trim()
        .split("+").map { it.trim() }.filter { it.isNotEmpty() }
    if (freqs.isEmpty() || freqs.size != pcis.size) return null
    val out = freqs.zip(pcis).map { (f, p) ->
        val fv = f.toIntOrNull()?.takeIf { it in 1..16777215 }
            ?: return null
        val pv = p.toIntOrNull()?.takeIf { it in 0..503 }
            ?: return null
        fv to pv
    }
    return out.distinct()
}

/** Current 5G carriers, same "+"-separated shape; PCI 0..1007. */
internal fun parseCurrentPhyCell5g(
    band: String?,
    freq: String?,
    pci: String?
): List<Triple<Int, Int, Int>>? {
    fun parts(value: String?): List<String> =
        Validators.normalizeDigits(value.orEmpty()).trim()
            .split("+").map { it.trim() }.filter { it.isNotEmpty() }
    val bands = parts(band)
    val freqs = parts(freq)
    val pcis = parts(pci)
    if (freqs.isEmpty() || bands.size != freqs.size ||
        pcis.size != freqs.size
    ) return null
    val out = freqs.indices.map { i ->
        val bv = bands[i].toIntOrNull()?.takeIf { it in 1..264 }
            ?: return null
        val fv = freqs[i].toIntOrNull()?.takeIf { it in 1..2016666 }
            ?: return null
        val pv = pcis[i].toIntOrNull()?.takeIf { it in 0..1007 }
            ?: return null
        Triple(bv, fv, pv)
    }
    return out.distinct()
}

/**
 * Local Physical Cell Locking: cmd 160. 4G subcmd 0
 * (lte_lock_sw/freq/pci), 5G subcmd 1 (nr_lock_sw/freq/pci/band),
 * exactly as the panel JS sends. Unlock sends empty lists.
 */
@Composable
internal fun PhyCellLockCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var mode4g by remember { mutableStateOf("0") }
    var mode5g by remember { mutableStateOf("0") }
    var list4g by remember { mutableStateOf("") }
    var list5g by remember { mutableStateOf("") }
    var current4g by remember { mutableStateOf("") }
    var current5g by remember { mutableStateOf("") }
    var rawPhy by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmBand by remember { mutableStateOf<Int?>(null) }

    suspend fun load(): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(160, tr("قفل فیزیکی سلول"))
        }
        val json = result.json
        if (result.ok && json != null &&
            !ModemClient.hasErrorIndicators(json) &&
            json.optString("lte_lock_sw") in listOf("0", "1", "") &&
            json.optString("nr_lock_sw") in listOf("0", "1", "")
        ) {
            rawPhy = json
            mode4g = if (json.optString("lte_lock_sw") == "1") "1" else "0"
            mode5g = if (json.optString("nr_lock_sw") == "1") "1" else "0"
            val f4 = json.optString("lte_lock_freq").split(",")
            val p4 = json.optString("lte_lock_pci").split(",")
            list4g = f4.indices.filter { f4[it].isNotBlank() }
                .joinToString(", ") {
                    f4[it].trim() + ":" + p4.getOrElse(it) { "" }.trim()
                }
            val f5 = json.optString("nr_lock_freq").split(",")
            val p5 = json.optString("nr_lock_pci").split(",")
            val b5 = json.optString("nr_lock_cell_band").split(",")
            list5g = f5.indices.filter { f5[it].isNotBlank() }
                .joinToString(", ") {
                    b5.getOrElse(it) { "" }.trim() + ":" + f5[it].trim() +
                        ":" + p5.getOrElse(it) { "" }.trim()
                }
            // Show every current carrier; with more than one
            // (carrier aggregation) Lock Current is ambiguous and
            // blocked below instead of guessing the primary.
            current4g = parseCurrentPhyCell4g(
                json.optString("FREQ"), json.optString("PCI")
            )?.joinToString(", ") { "${it.first}:${it.second}" }
                .orEmpty()
            current5g = parseCurrentPhyCell5g(
                json.optString("current_band_5g"),
                json.optString("FREQ_5G"), json.optString("PCI_5G")
            )?.joinToString(", ") {
                "${it.first}:${it.second}:${it.third}"
            }.orEmpty()
            loaded = true; loadFailed = false
            status = null; statusError = false
            return true
        }
        loaded = false; loadFailed = true
        status = result.error ?: tr("خواندن قفل فیزیکی سلول ناموفق بود")
        statusError = true
        return false
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("قفل فیزیکی سلول (Local Physical Cell Locking)")) {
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
        if (current4g.isNotEmpty()) {
            KeyValueRow(tr("سلول فعلی 4G (EARFCN:PCI)"), current4g)
        }
        AppDropdown(
            label = "قفل سلول 4G",
            value = mode4g,
            options = listOf(
                "0" to tr("باز (Unlock)"),
                "1" to tr("قفل سلول مشخص (Lock Specific)"),
                "current" to tr("قفل سلول فعلی (Lock Current)")
            ),
            enabled = !busy,
            onChange = { mode4g = it }
        )
        if (mode4g == "1") {
            OutlinedTextField(
                value = list4g, onValueChange = { list4g = it },
                label = { Text(tr("EARFCN:PCI با کاما، مثل 1450:63")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Button(
            onClick = {
                when {
                    mode4g == "current" &&
                        parsePhyCell4g(current4g).isNullOrEmpty() -> {
                        status = tr("سلول فعلی 4G خوانده نشده است.")
                        statusError = true
                    }
                    mode4g == "current" &&
                        (parsePhyCell4g(current4g)?.size ?: 0) > 1 -> {
                        status = tr("مودم الان چند حامل 4G دارد و مشخص نیست کدام اصلی است؛ قفل سلول فعلی انجام نمی‌شود. از «قفل سلول مشخص» همان حاملی را که می‌خواهی وارد کن: %s")
                            .format(current4g)
                        statusError = true
                    }
                    mode4g == "1" && parsePhyCell4g(list4g).isNullOrEmpty() -> {
                        status = tr("برای قفل 4G دست‌کم یک EARFCN:PCI معتبر وارد کن (PCI بین ۰ تا ۵۰۳).")
                        statusError = true
                    }
                    else -> confirmBand = 4
                }
            },
            enabled = !busy
        ) { Text(tr("اعمال قفل 4G")) }
        if (current5g.isNotEmpty()) {
            KeyValueRow(tr("سلول فعلی 5G (Band:ARFCN:PCI)"), current5g)
        }
        AppDropdown(
            label = "قفل سلول 5G",
            value = mode5g,
            options = listOf(
                "0" to tr("باز (Unlock)"),
                "1" to tr("قفل سلول مشخص (Lock Specific)")
            ),
            enabled = !busy,
            onChange = { mode5g = it }
        )
        if (mode5g == "1") {
            OutlinedTextField(
                value = list5g, onValueChange = { list5g = it },
                label = { Text(tr("Band:ARFCN:PCI با کاما، مثل 78:627264:100")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Button(
            onClick = {
                if (mode5g == "1" && parsePhyCell5g(list5g).isNullOrEmpty()) {
                    status = tr("برای قفل 5G دست‌کم یک Band:ARFCN:PCI معتبر وارد کن (PCI بین ۰ تا ۱۰۰۷).")
                    statusError = true
                } else confirmBand = 5
            },
            enabled = !busy
        ) { Text(tr("اعمال قفل 5G")) }
        Text(
            tr("قفل فیزیکی اشتباه اینترنت را کامل قطع می‌کند؛ فقط وقتی اعمال کن که EARFCN/ARFCN و PCI دقیق را می‌دانی."),
            color = Color(0xFFFCA5A5), fontSize = 13.sp
        )
    }

    confirmBand?.let { band ->
        ConfirmDialog(
            title = tr("اعمال قفل فیزیکی سلول؟"),
            text = tr("هشدار: قفل اشتباه اینترنت را قطع می‌کند و مودم دوباره وصل می‌شود. مطمئنی؟"),
            onDismiss = { confirmBand = null },
            onConfirm = {
                confirmBand = null
                busy = true
                scope.launch {
                    val extra = if (band == 4) {
                        val entries = when (mode4g) {
                            "current" -> parsePhyCell4g(current4g).orEmpty()
                            "1" -> parsePhyCell4g(list4g).orEmpty()
                            else -> emptyList()
                        }
                        JSONObject()
                            .put("subcmd", 0)
                            .put("lte_lock_sw", if (entries.isEmpty()) "0" else "1")
                            .put("lte_lock_freq", entries.joinToString(",") { it.first.toString() })
                            .put("lte_lock_pci", entries.joinToString(",") { it.second?.toString().orEmpty() })
                    } else {
                        val entries = if (mode5g == "1") {
                            parsePhyCell5g(list5g).orEmpty()
                        } else emptyList()
                        JSONObject()
                            .put("subcmd", 1)
                            .put("nr_lock_sw", if (entries.isEmpty()) "0" else "1")
                            .put("nr_lock_freq", entries.joinToString(",") { it.second.toString() })
                            .put("nr_lock_pci", entries.joinToString(",") { it.third?.toString().orEmpty() })
                            .put("nr_lock_cell_band", entries.joinToString(",") { it.first.toString() })
                    }
                    mergePreserved(extra, rawPhy)
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(160, tr("قفل فیزیکی سلول"), extra)
                    }
                    if (result.ok && result.json?.optString("success") in listOf("1", "true")) {
                        if (load()) {
                            status = tr("قفل فیزیکی سلول اعمال شد.")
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

// ------------------------------------------------------------ port forward

/**
 * Inclusive bounds of a port value: a single port ("8000") or a
 * panel range ("8000:8010"). Null when invalid (out of 1..65535,
 * reversed range, or malformed). Persian digits accepted.
 */
internal fun portRangeBounds(value: String): IntRange? {
    val text = Validators.normalizeDigits(value).trim()
    val parts = text.split(":")
    if (parts.size !in 1..2) return null
    val numbers = parts.map { part ->
        if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
        part.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    }
    val begin = numbers.first()
    val end = numbers.last()
    return if (begin <= end) begin..end else null
}

internal fun isValidPortOrRange(value: String): Boolean =
    portRangeBounds(value) != null

internal fun portRangesOverlap(first: String, second: String): Boolean {
    val a = portRangeBounds(first) ?: return false
    val b = portRangeBounds(second) ?: return false
    return a.first <= b.last && b.first <= a.last
}

/** Edit-dialog input filter: digits plus at most one range colon. */
internal fun filterPortRangeInput(value: String): String {
    val kept = Validators.normalizeDigits(value)
        .filter { it in '0'..'9' || it == ':' }
    val colonAt = kept.indexOf(':')
    val single = if (colonAt < 0) {
        kept
    } else {
        kept.substring(0, colonAt + 1) +
            kept.substring(colonAt + 1).replace(":", "")
    }
    return single.take(11) // "65535:65535"
}

private data class PortRule(
    var port: String,
    var mappingIp: String,
    var mappingPort: String,
    var protocol: String,
    var remark: String,
    var enabled: Boolean,
    var ifName: String = "DEFAULT",
    /** Original modem object, so unknown fields survive the round-trip. */
    var raw: JSONObject? = null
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
    var addingNew by remember { mutableStateOf(false) }
    var loadedOk by remember { mutableStateOf(false) }

    suspend fun load() {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(27, tr("پورت‌فوروارد"), JSONObject().put("getfun", true))
        }
        // Only a successful load may replace the list / enable Apply;
        // otherwise Apply would wipe modem rules with datas:[].
        // A non-object entry blocks saving instead of being dropped.
        // Missing/null datas = empty list; malformed datas blocks saving.
        val datasArray = ModemClient.datasList(result.json)
        val hasNonObject = result.ok && datasArray == null
        loadedOk = result.ok && rulesCheckboxOk(datasArray, "enableRule")
        if (loadedOk) {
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
                            enabled = checkboxValueOrDefault(obj.opt("enableRule")),
                            ifName = obj.optString("ifName").ifEmpty { "DEFAULT" },
                            raw = JSONObject(obj.toString())
                        )
                    )
                }
            }
        }
        loaded = true
        if (!loadedOk) {
            status = if (hasNonObject) {
                tr("فهرست پورت‌فوروارد مورد نامعتبر دارد؛ ذخیره غیرفعال است")
            } else {
                result.error ?: tr("خواندن پورت‌فوروارد ناموفق بود")
            }
            statusError = true
        } else {
            status = null
            statusError = false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard(tr("پورت‌فوروارد")) {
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
                    checked = rule.enabled,
                    onCheckedChange = { rules[index] = rule.copy(enabled = it) },
                    enabled = loadedOk && !busy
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { addingNew = true },
                enabled = loadedOk && !busy && rules.size < 32
            ) { Text(tr("افزودن قانون")) }
            Button(
                onClick = {
                    val invalid = rules.any { rule ->
                        !isValidPortOrRange(rule.port) ||
                            !isValidPortOrRange(rule.mappingPort) ||
                            !Validators.isValidIpv4(rule.mappingIp)
                    }
                    // Overlapping external ports (ranges included) +
                    // overlapping protocol twice can never both work.
                    val duplicate = rules.indices.any { i ->
                        rules.indices.any { j ->
                            i < j &&
                                portRangesOverlap(
                                    rules[i].port, rules[j].port
                                ) &&
                                (rules[i].protocol.uppercase() ==
                                    rules[j].protocol.uppercase() ||
                                    rules[i].protocol.uppercase() ==
                                    "TCP/UDP" ||
                                    rules[j].protocol.uppercase() ==
                                    "TCP/UDP")
                        }
                    }
                    when {
                        invalid -> {
                            status = tr("همه‌ی قانون‌ها باید پورت یا بازه‌ی پورت معتبر و IP داخلی معتبر داشته باشند")
                            statusError = true
                        }
                        rules.size > 32 -> {
                            status = tr("تعداد قانون‌های پورت‌فوروارد از سقف ۳۲ بیشتر است")
                            statusError = true
                        }
                        duplicate -> {
                            status = tr("پورت بیرونی تکراری با پروتکل یکسان در قانون‌ها هست")
                            statusError = true
                        }
                        else -> confirmSave = true
                    }
                },
                enabled = !busy && loadedOk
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

    if (addingNew) {
        // Draft only joins the list on confirm; cancel leaves no empty rule.
        PortRuleEditDialog(
            rule = PortRule("", "", "", "TCP", "", true),
            onDismiss = { addingNew = false },
            onSave = { edited ->
                rules.add(edited)
                addingNew = false
            }
        )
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
                        val port = Validators.normalizeDigits(rule.port).trim()
                        val mappingIp =
                            Validators.normalizeDigits(rule.mappingIp).trim()
                        val mappingPort =
                            Validators.normalizeDigits(rule.mappingPort).trim()
                        datas.put(
                            Validators.mergedJson(
                                rule.raw,
                                JSONObject()
                                    .put("port", port)
                                    .put("mappingIpPort", "$mappingIp:$mappingPort")
                                    .put("mappingIp", mappingIp)
                                    .put("mappingPort", mappingPort)
                                    .put("remark", rule.remark)
                                    .put("enableRule", rule.enabled)
                                    .put("protocol", rule.protocol.uppercase())
                                    .put("ifName", rule.ifName.ifEmpty { "DEFAULT" })
                            )
                        )
                    }
                    val save = withContext(Dispatchers.IO) {
                        client.postCmd(
                            27, tr("پورت‌فوروارد"),
                            JSONObject().put("success", true).put("datas", datas)
                        )
                    }
                    // Panel judges both saves by success==1, not by
                    // any ok-looking answer; cmd 20 only after that.
                    val saveOk = ModemClient.successOneSuccess(save)
                    val apply = if (saveOk) {
                        withContext(Dispatchers.IO) {
                            client.postCmd(20, tr("اعمال فیلتر"), JSONObject())
                        }
                    } else {
                        null
                    }
                    val ok = saveOk && apply != null &&
                        ModemClient.successOneSuccess(apply)
                    if (ok) {
                        // busy held through the reload; the success
                        // status is set after it (a failed reload
                        // keeps its own error instead).
                        load()
                        if (loadedOk) {
                            status = tr("قانون‌ها اعمال شد.")
                            statusError = false
                        }
                    } else {
                        status = if (!saveOk) {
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
    var ifName by remember { mutableStateOf(rule.ifName) }
    var error by remember { mutableStateOf<String?>(null) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("قانون پورت‌فوروارد")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppDropdown(
                    label = "پروتکل",
                    value = protocol,
                    options = listOf("TCP" to "TCP", "UDP" to "UDP"),
                    onChange = { protocol = it }
                )
                AppDropdown(
                    label = "رابط",
                    value = ifName,
                    options = listOf(
                        "DEFAULT" to "DEFAULT", "APN" to "APN",
                        "WAN" to "WAN", "PPTP" to "PPTP", "GRE" to "GRE"
                    ),
                    onChange = { ifName = it }
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = filterPortRangeInput(it) },
                    label = {
                        Text(tr("پورت بیرونی (یا بازه، مثل 8000:8010)"))
                    },
                    singleLine = true
                )
                OutlinedTextField(
                    value = mappingIp, onValueChange = { mappingIp = it.trim() },
                    label = { Text(tr("IP دستگاه داخلی")) }, singleLine = true
                )
                OutlinedTextField(
                    value = mappingPort,
                    onValueChange = {
                        mappingPort = filterPortRangeInput(it)
                    },
                    label = {
                        Text(tr("پورت داخلی (یا بازه، مثل 8000:8010)"))
                    },
                    singleLine = true
                )
                OutlinedTextField(
                    value = remark, onValueChange = { remark = it },
                    label = { Text(tr("توضیح")) }, singleLine = true
                )
                error?.let {
                    Text(trStatus(it), color = Color(0xFFFCA5A5), fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when {
                    !isValidPortOrRange(port) ||
                        !isValidPortOrRange(mappingPort) ->
                        error = tr("پورت یا بازه‌ی پورت معتبر نیست؛ مثل 8000 یا 8000:8010 و شروع نباید از پایان بزرگ‌تر باشد")
                    !Validators.isValidIpv4(mappingIp) ->
                        error = tr("IP دستگاه داخلی معتبر نیست")
                    else -> onSave(
                        rule.copy(
                            port = Validators.normalizeDigits(port).trim(),
                            mappingIp = Validators.normalizeDigits(mappingIp)
                                .trim(),
                            mappingPort = Validators.normalizeDigits(
                                mappingPort
                            ).trim(),
                            protocol = protocol.uppercase(),
                            remark = remark,
                            ifName = ifName
                        )
                    )
                }
            }) { Text(tr("ثبت در لیست")) }
        },
        dismissButton = {
            DialogCancelButton(onDismiss)
        }
    )
}

// ------------------------------------------------------------ DMZ / UPnP

/**
 * True/false when LAN is known, null when unknown. The modem's own
 * address and the subnet's network/broadcast addresses are never a
 * valid DMZ target.
 */
internal fun dmzIpInLan(ip: String, lanIp: String, netMask: String): Boolean? {
    val ipValue = Validators.ipv4ToLong(ip) ?: return false
    val lanValue = Validators.ipv4ToLong(lanIp) ?: return null
    if (!Validators.isValidNetmask(netMask)) return null
    val maskValue = Validators.ipv4ToLong(netMask) ?: return null
    if (ipValue == lanValue) return false
    val network = lanValue and maskValue
    val broadcast = network or (maskValue.inv() and 0xFFFFFFFFL)
    if (ipValue == network || ipValue == broadcast) return false
    return (ipValue and maskValue) == network
}

/**
 * DMZ payload: turning DMZ off preserves the loaded target IP
 * (never sends "" over it, and never a half-edited value), so
 * turning it back on later still has its device.
 */
internal fun dmzPayload(enabled: Boolean, ip: String, loadedIp: String): JSONObject =
    JSONObject()
        .put("subcmd", 6)
        .put("success", true)
        .put("enabled", if (enabled) "1" else "0")
        .put(
            "ip",
            Validators.normalizeDigits(if (enabled) ip else loadedIp).trim()
        )

@Composable
internal fun DmzCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var dmzSwitch by remember { mutableStateOf(false) }
    var dmzIp by remember { mutableStateOf("") }
    var loadedDmzIp by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var lanIp by remember { mutableStateOf("") }
    var lanNetMask by remember { mutableStateOf("") }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val result = withContext(Dispatchers.IO) {
            client.getCmd(
                172, "DMZ",
                JSONObject().put("subcmd", 6).put("success", true)
            )
        }
        // LAN address only for subnet validation, not part of the gate.
        val network = withContext(Dispatchers.IO) {
            client.getCmd(3, tr("تنظیمات DHCP"))
        }
        if (network.ok && network.json != null) {
            lanIp = network.json.optString("lanIp")
            lanNetMask = network.json.optString("netMask")
        }
        val json = result.json
        if (result.ok && json != null &&
            isKnownSwitchValue(json.opt("enabled")) &&
            ModemClient.present(json, "ip") &&
            isScalarFieldValue(json.opt("ip"))
        ) {
            dmzSwitch = knownSwitchOn(json.opt("enabled")) == true
            dmzIp = json.optString("ip")
            loadedDmzIp = dmzIp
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
            status = result.error ?: tr("خواندن DMZ ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard("DMZ") {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("DMZ روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = dmzSwitch, onCheckedChange = { dmzSwitch = it },
                enabled = !busy
            )
        }
        if (dmzSwitch) {
            OutlinedTextField(
                value = dmzIp, onValueChange = { dmzIp = it.trim() },
                label = { Text(tr("IP دستگاه DMZ، مثل IP ثابت PS5")) },
                singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Button(
            onClick = {
                if (dmzSwitch && !Validators.isValidIpv4(dmzIp)) {
                    status = tr("IP دستگاه DMZ معتبر نیست")
                    statusError = true
                } else if (dmzSwitch && dmzIpInLan(dmzIp, lanIp, lanNetMask) == null) {
                    // LAN read failed: subnet membership is unverifiable,
                    // so do not save an unchecked DMZ target.
                    status = tr("آدرس LAN مودم خوانده نشد؛ اول «خواندن دوباره» را بزن تا زیرشبکه بررسی شود.")
                    statusError = true
                } else if (dmzSwitch && dmzIpInLan(dmzIp, lanIp, lanNetMask) == false) {
                    status = tr("IP دستگاه DMZ باید داخل زیرشبکه‌ی LAN باشد و آدرس خود مودم یا آدرس شبکه/پخش نباشد")
                    statusError = true
                } else {
                    confirmSave = true
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال DMZ")) }
        OutlinedButton(
            onClick = { scope.launch { load(keepFormOnFailure = true) } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("خواندن دوباره")) }
        Text(
            tr("DMZ همه‌ی ترافیک ورودی را به یک دستگاه می‌فرستد؛ با CGNAT ") +
                tr("ایرانسل اثرش روی NAT تایپ محدود است."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال DMZ؟"),
            text = tr("هشدار امنیتی: DMZ همه‌ی ترافیک ورودی را به آن دستگاه می‌فرستد و آن را در معرض اینترنت می‌گذارد. مطمئنی؟"),
            onDismiss = { confirmSave = false },
            onConfirm = {
                confirmSave = false
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        client.postCmd(
                            172, "DMZ",
                            dmzPayload(dmzSwitch, dmzIp, loadedDmzIp)
                        )
                    }
                    // busy held through the reload; success status is
                    // set after it so the reload cannot erase it.
                    if (result.ok) {
                        if (load(keepFormOnFailure = true)) {
                            status = tr("DMZ اعمال شد.")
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
internal fun UpnpCard(client: ModemClient) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var upnpSwitch by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var mappings by remember { mutableStateOf("") }

    suspend fun load(keepFormOnFailure: Boolean = false): Boolean {
        val mapResult = withContext(Dispatchers.IO) {
            client.getCmd(33, "UPnP")
        }
        mappings = mapResult.json?.optString("upnpStatus").orEmpty()
        val result = withContext(Dispatchers.IO) {
            client.getCmd(333, "UPnP")
        }
        val json = result.json
        if (result.ok && json != null &&
            json.optString("upnpSwitch") in listOf("0", "1")
        ) {
            upnpSwitch = json.optString("upnpSwitch") == "1"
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
            status = result.error ?: tr("خواندن UPnP ناموفق بود")
            statusError = true
            return false
        }
    }

    LaunchedEffect(Unit) { load() }

    SectionCard("UPnP") {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("UPnP روشن باشد"), modifier = Modifier.weight(1f))
            Switch(
                checked = upnpSwitch, onCheckedChange = { upnpSwitch = it },
                enabled = !busy
            )
        }
        Button(
            onClick = { confirmSave = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) { Text(tr("اعمال UPnP")) }
        if (mappings.isNotBlank()) {
            Text(tr("نگاشت‌های فعلی UPnP:"), fontWeight = FontWeight.Bold)
            mappings.split(";").filter { it.isNotBlank() }.forEach { row ->
                Text(row.trim(), color = Muted, fontSize = 13.sp)
            }
        }
        Text(
            tr("UPnP به دستگاه‌ها اجازه می‌دهد خودشان پورت باز کنند؛ برای بازی ") +
                tr("مفید است ولی پشت CGNAT ایرانسل محدودیت خودش را دارد."),
            color = Muted, fontSize = 13.sp
        )
    }

    if (confirmSave) {
        ConfirmDialog(
            title = tr("اعمال UPnP؟"),
            text = tr("هشدار امنیتی: UPnP به دستگاه‌ها و برنامه‌ها اجازه می‌دهد خودشان پورت باز کنند. مطمئنی؟"),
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
                    // busy held through the reload; success status is
                    // set after it so the reload cannot erase it.
                    if (result.ok) {
                        if (load(keepFormOnFailure = true)) {
                            status = tr("UPnP اعمال شد.")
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
