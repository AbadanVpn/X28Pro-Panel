package com.abadanvpn.x28manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object Crypto {
    fun md5Hex(input: String): String = digestHex("MD5", input)
    fun sha256Hex(input: String): String = digestHex("SHA-256", input)

    private fun digestHex(algorithm: String, input: String): String {
        val bytes = MessageDigest.getInstance(algorithm)
            .digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Panel login sends a random 64-char hex session id (md5+md5). */
    fun randomSessionId(): String {
        val random = SecureRandom()
        return md5Hex(random.nextLong().toString() + System.nanoTime()) +
            md5Hex(random.nextLong().toString() + System.nanoTime())
    }
}

data class CmdResult(
    val cmd: Int,
    val title: String,
    val ok: Boolean,
    val json: JSONObject? = null,
    val error: String? = null,
    /** True when the modem said NO_AUTH / LOGIN_TIMEOUT. */
    val sessionExpired: Boolean = false,
    /** Plain-text body for raw commands (266/267/273/421/17 GET). */
    val rawText: String? = null,
    /** Success notice to show instead of the generic saved text. */
    val notice: String? = null,
    /** Empty-body read: feature not implemented on this firmware. */
    val unsupported: Boolean = false,
    /**
     * The request was sent but its response was lost (timeout/EOF/empty
     * or unreadable body): the action may already be applied. Callers
     * must not blindly retry a non-idempotent action; [error] says so.
     */
    val uncertain: Boolean = false
)

open class ModemException(message: String) : Exception(message)

/** Empty HTTP 200 body; typed so language of message cannot break checks. */
class EmptyResponseException(message: String) : ModemException(message)

/** Request bytes were sent but the response never (fully) arrived. */
class UncertainResponseException(message: String) : ModemException(message)

/**
 * Talks to the ZLT X28 Pro vendor panel exactly the way its own web UI does:
 * JSON POSTs with a numeric `cmd` to /cgi-bin/http.cgi on the home LAN.
 * Login flow (from the panel's login.js):
 *   1. cmd 232 GET_NEXT_LOGIN_TIME -> one-time challenge in `token`
 *   2. cmd 100 LOGIN with passwd = sha256(challenge + password)
 *   3. cmd 233 RESET_LOGIN_TIME -> rotating token required on POST commands
 *
 * All POST commands (and the token rotation after them), login and logout
 * run under [postMutex]: the rotating token is single-use, so two parallel
 * POSTs would otherwise invalidate each other's token.
 */
class ModemClient(private val context: Context, ipInput: String) {

    /** Normalized (ASCII digits/dots) panel address. */
    val ip: String = Validators.normalizeDigits(ipInput).trim()

    init {
        // Plain HTTP panel: never talk to a public address.
        require(isPrivateIp(ip)) { "Panel address must be a private LAN IP" }
    }

    var language: String = "EN"
        private set
    var sessionId: String = ""
        private set
    var level: String = ""
        private set
    private var postToken: String = ""

    /**
     * Invoked (once per session, on the calling IO thread, never while
     * [postMutex] is held) when the modem reports NO_AUTH/LOGIN_TIMEOUT.
     * The UI should drop back to the login screen.
     */
    var onSessionExpired: (() -> Unit)? = null
    private val expiryNotified = AtomicBoolean(false)

    private val postMutex = ReentrantLock()

    private fun wifiNetwork(): Network? {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.allNetworks.firstOrNull { network ->
                val caps = cm.getNetworkCapabilities(network)
                caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun openConnection(url: URL): HttpURLConnection =
        (wifiNetwork()?.openConnection(url) ?: url.openConnection()) as HttpURLConnection

    /** Read at most [limit] bytes; throws instead of buffering unbounded data. */
    private fun readCapped(stream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > limit) {
                    throw ModemException(tr("پاسخ مودم بیش از حد بزرگ بود و خوانده نشد."))
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    private fun rawRequest(
        payload: JSONObject,
        refererPath: String,
        uncertainOnLostResponse: Boolean = false
    ): Pair<Int, String> {
        val url = URL("http://$ip/cgi-bin/http.cgi")
        val connection = openConnection(url)
        // Once the body is written the modem may apply the action even
        // if the answer is then lost; failures before that point (DNS/
        // connect/refused) mean nothing was sent.
        var sent = false
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8000
            connection.readTimeout = 12000
            connection.doOutput = true
            connection.setRequestProperty(
                "Content-Type", "application/x-www-form-urlencoded; charset=UTF-8"
            )
            connection.setRequestProperty("Accept", "*/*")
            connection.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            connection.setRequestProperty("Referer", "http://$ip/$refererPath")
            connection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                    "X28Manager/${BuildConfig.VERSION_NAME}"
            )
            val body = payload.toString().toByteArray(Charsets.UTF_8)
            connection.setRequestProperty("Content-Length", body.size.toString())
            connection.outputStream.use { it.write(body) }
            sent = true

            val code = connection.responseCode
            val stream = if (code in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: connection.inputStream
            }
            val text = readCapped(stream, MAX_RESPONSE_BYTES)
                .toString(Charsets.UTF_8).trim()
            return code to text
        } catch (e: Exception) {
            if (sent && uncertainOnLostResponse &&
                e !is UncertainResponseException
            ) {
                throw UncertainResponseException(uncertainMessage())
            }
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun uncertainMessage(): String = tr(
        "ارسال شد ولی پاسخ مودم نرسید؛ ممکن است انجام شده باشد. " +
            "قبل از تکرار، وضعیت فعلی را دوباره بخوان و بررسی کن."
    )

    private fun rawPost(
        payload: JSONObject,
        refererPath: String,
        uncertainOnLostResponse: Boolean = false
    ): JSONObject {
        val (code, text) = rawRequest(payload, refererPath, uncertainOnLostResponse)
        if (code !in 200..299) {
            // The request reached the modem; a non-2xx answer does not
            // prove the write was not applied.
            if (uncertainOnLostResponse) {
                throw UncertainResponseException(uncertainMessage())
            }
            throw ModemException(tr("مودم خطای HTTP %s داد").format(code))
        }
        if (text.isEmpty()) {
            // On a write, an empty 200 body is a lost answer, not proof
            // the action did not happen.
            if (uncertainOnLostResponse) {
                throw UncertainResponseException(uncertainMessage())
            }
            throw EmptyResponseException(tr("مودم پاسخ خالی داد (HTTP %s)").format(code))
        }
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            if (uncertainOnLostResponse) {
                throw UncertainResponseException(uncertainMessage())
            }
            throw ModemException(tr("پاسخ مودم قابل خواندن نبود: %s").format(text.take(120)))
        }
    }

    private fun basePayload(cmd: Int, method: String): JSONObject {
        return JSONObject()
            .put("cmd", cmd)
            .put("method", method)
            .put("language", language)
            .put("sessionId", sessionId)
    }

    private fun mergeExtra(payload: JSONObject, extra: JSONObject?) {
        if (extra == null) return
        val keys = extra.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            // Callers must never override routing/session fields (a form
            // payload echoing them back would break the rotating token).
            if (key in setOf("cmd", "method", "sessionId", "token", "language")) continue
            payload.put(key, extra.get(key))
        }
    }

    fun initPage(): JSONObject? {
        return try {
            val payload = JSONObject()
                .put("cmd", 80)
                .put("method", "GET")
                .put("language", language)
                .put("sessionId", "")
            val result = rawPost(payload, "login.html")
            val lang = result.optString("language").trim()
            if (lang.isNotEmpty()) language = lang.uppercase()
            result
        } catch (e: Exception) {
            null
        }
    }

    fun login(username: String, password: String) {
        postMutex.withLock {
            initPage()

            val challengePayload = JSONObject()
                .put("cmd", 232)
                .put("method", "GET")
                .put("language", language)
                .put("sessionId", "")
            val challengeResult = rawPost(challengePayload, "login.html")
            val challenge = challengeResult.optString("token")
            if (challenge.isEmpty()) {
                throw ModemException(tr("مودم کد ورود موقت نداد؛ چند ثانیه صبر کن و دوباره تلاش کن"))
            }

            val payload = JSONObject()
                .put("cmd", 100)
                .put("method", "POST")
                .put("language", language)
                .put("sessionId", Crypto.randomSessionId())
                .put("username", username)
                .put("passwd", Crypto.sha256Hex(challenge + password))
                .put("isAutoUpgrade", "0")
                .put("subcmd", 0)
                .put("token", "")
            val result = rawPost(payload, "login.html")

            if (result.optString("login_fail") == "fail" ||
                result.optString("login_fail2") == "fail"
            ) {
                val times = result.optString("login_times")
                val hint = if (times.isNotEmpty()) tr(" (تلاش‌های ثبت‌شده: %s)").format(times) else ""
                throw ModemException(
                    tr("نام کاربری یا رمز اشتباه است%s. چند بار پشت سر هم تلاش نکن؛ ").format(hint) +
                        tr("پنل بعد از چند خطا ورود را موقت قفل می‌کند.")
                )
            }
            val newSession = result.optString("sessionId")
            if (newSession.isEmpty()) {
                val message = result.optString("message")
                throw ModemException(
                    if (message.isNotEmpty()) tr("ورود ناموفق: %s").format(message)
                    else tr("ورود ناموفق بود؛ پاسخ مودم نشست معتبر نداد")
                )
            }
            sessionId = newSession
            level = result.optString("user_level")
            expiryNotified.set(false)
            postToken = ""
            when (refreshPostTokenInternal()) {
                TOKEN_EXPIRED -> {
                    sessionId = ""
                    level = ""
                    postToken = ""
                    throw ModemException(tr("نشست منقضی شده؛ دوباره وارد شو"))
                }
                TOKEN_FAILED -> {
                    // Logged in but no POST token: writes would all fail,
                    // so do not enter the app in a half-working state.
                    sessionId = ""
                    level = ""
                    postToken = ""
                    throw ModemException(
                        tr("ورود انجام شد ولی توکن ارسال از مودم گرفته نشد؛ دوباره تلاش کن")
                    )
                }
            }
        }
    }

    /**
     * Caller must already hold [postMutex]. Returns TOKEN_OK,
     * TOKEN_EXPIRED or TOKEN_FAILED. A failed/empty refresh clears the
     * old (single-use) token instead of keeping a stale one; read-only
     * GET commands still work without the POST token.
     */
    private fun refreshPostTokenInternal(): Int {
        return try {
            val result = rawPost(basePayload(233, "GET"), "index.html")
            if (isSessionExpired(result)) {
                postToken = ""
                return TOKEN_EXPIRED
            }
            val token = result.optString("token")
            postToken = token
            if (token.isNotEmpty()) TOKEN_OK else TOKEN_FAILED
        } catch (e: Exception) {
            postToken = ""
            TOKEN_FAILED
        }
    }

    fun refreshPostToken() {
        val state = postMutex.withLock { refreshPostTokenInternal() }
        if (state == TOKEN_EXPIRED) notifySessionExpired()
    }

    private fun notifySessionExpired() {
        if (expiryNotified.compareAndSet(false, true)) {
            try {
                onSessionExpired?.invoke()
            } catch (e: Exception) {
                // UI callback must never break the IO caller.
            }
        }
    }

    private fun expiredResult(cmd: Int, title: String, json: JSONObject?): CmdResult {
        notifySessionExpired()
        return CmdResult(
            cmd, title, ok = false, json = json,
            error = tr("نشست منقضی شده؛ دوباره وارد شو"),
            sessionExpired = true
        )
    }

    fun getCmd(cmd: Int, title: String, extra: JSONObject? = null): CmdResult =
        getCmdImpl(cmd, title, extra, writeLike = false)

    /**
     * Write-like action the panel sends as a GET (eSIM download/reset,
     * WPS PIN/PBC, online-upgrade start, network rescan). Serialized
     * under [postMutex] like a POST so it can never race a POST's
     * rotating token or another action, and a lost response is
     * reported as sent-but-unconfirmed instead of a plain failure.
     */
    fun actionCmd(cmd: Int, title: String, extra: JSONObject? = null): CmdResult =
        postMutex.withLock { getCmdImpl(cmd, title, extra, writeLike = true) }

    private fun getCmdImpl(
        cmd: Int,
        title: String,
        extra: JSONObject?,
        writeLike: Boolean
    ): CmdResult {
        // Calibration / ENDC / system-log reads answer plain text, not JSON.
        if (cmd in RAW_TEXT_COMMANDS) return getRawCmd(cmd, title, extra)
        return try {
            val payload = basePayload(cmd, "GET")
            mergeExtra(payload, extra)
            val result = rawPost(payload, "index.html", writeLike)
            if (isSessionExpired(result)) {
                expiredResult(cmd, title, result)
            } else if (successCheck(cmd, result, isPost = false)) {
                CmdResult(cmd, title, ok = true, json = result)
            } else {
                CmdResult(
                    cmd, title, ok = false, json = result,
                    error = errorText(result)
                )
            }
        } catch (e: UncertainResponseException) {
            CmdResult(
                cmd, title, ok = false, error = e.message,
                notice = e.message, uncertain = true
            )
        } catch (e: Exception) {
            CmdResult(
                cmd, title, ok = false, error = readError(e),
                unsupported = e is EmptyResponseException
            )
        }
    }

    /**
     * An empty HTTP 200 body on a read means this firmware does not
     * implement the feature (seen on cmd 371/271/293) — say so plainly
     * instead of a generic read error. Saving stays disabled either way.
     */
    private fun readError(e: Exception): String =
        if (e is EmptyResponseException) {
            tr("این قابلیت روی فریمور مودم تو پشتیبانی نمی‌شود (مودم پاسخ خالی داد)؛ ذخیره غیرفعال است.")
        } else {
            friendlyError(e)
        }

    /** Plain-text read (panel `returnHtml:true` pages). */
    fun getRawCmd(cmd: Int, title: String, extra: JSONObject? = null): CmdResult {
        return try {
            val payload = basePayload(cmd, "GET")
            mergeExtra(payload, extra)
            val (code, text) = rawRequest(payload, "index.html")
            when {
                text == "NO_AUTH" || text == "LOGIN_TIMEOUT" ->
                    expiredResult(cmd, title, null)
                code !in 200..299 -> CmdResult(
                    cmd, title, ok = false,
                    error = tr("مودم خطای HTTP %s داد").format(code)
                )
                else -> {
                    // The modem may still answer a JSON error object.
                    val json = try {
                        if (text.startsWith("{")) JSONObject(text) else null
                    } catch (e: Exception) {
                        null
                    }
                    when {
                        json != null && isSessionExpired(json) ->
                            expiredResult(cmd, title, json)
                        json != null && !successCheck(cmd, json, isPost = false) ->
                            CmdResult(
                                cmd, title, ok = false, json = json,
                                error = errorText(json), rawText = text
                            )
                        else -> CmdResult(
                            cmd, title, ok = true,
                            // Wrapper keeps older json-only callers (log view)
                            // showing the text instead of an error.
                            json = json ?: JSONObject().put("raw_text", text),
                            rawText = text
                        )
                    }
                }
            }
        } catch (e: Exception) {
            CmdResult(cmd, title, ok = false, error = friendlyError(e))
        }
    }

    /** POST commands carry the rotating token, then it rotates again. */
    fun postCmd(cmd: Int, title: String, extra: JSONObject): CmdResult {
        var expired = false
        val result = try {
            postMutex.withLock {
                // No token, no POST: an empty token would be rejected
                // (or worse, half-applied) by the panel.
                if (postToken.isEmpty()) {
                    when (refreshPostTokenInternal()) {
                        TOKEN_EXPIRED -> {
                            expired = true
                            return@withLock CmdResult(
                                cmd, title, ok = false,
                                error = tr("نشست منقضی شده؛ دوباره وارد شو"),
                                sessionExpired = true
                            )
                        }
                        else -> if (postToken.isEmpty()) {
                            return@withLock CmdResult(
                                cmd, title, ok = false,
                                error = tr(
                                    "توکن ارسال از مودم گرفته نشد؛ چیزی ارسال نشد. دوباره تلاش کن"
                                )
                            )
                        }
                    }
                }
                val payload = basePayload(cmd, "POST").put("token", postToken)
                mergeExtra(payload, extra)
                val json = try {
                    rawPost(payload, "index.html", uncertainOnLostResponse = true)
                } catch (e: Exception) {
                    // Rotate even when the request itself blew up: the
                    // panel may still have consumed the single-use token.
                    if (refreshPostTokenInternal() == TOKEN_EXPIRED) {
                        // Modem reachable and session gone: the action was
                        // most likely applied but its answer was lost.
                        // Report it as sent (not a plain failure) so a
                        // non-repeatable action is not blindly retried.
                        expired = true
                        val notice = tr(
                            "ارسال شد ولی پاسخ کامل نیامد و نشست منقضی شده؛ دوباره وارد شو و قبل از تکرار، نتیجه را بررسی کن"
                        )
                        return@withLock CmdResult(
                            cmd, title, ok = true, error = notice,
                            sessionExpired = true, notice = notice,
                            uncertain = true
                        )
                    }
                    // Sent but the answer was lost (timeout/EOF/empty or
                    // unreadable body): not a plain failure and never an
                    // invitation to retry a non-idempotent action.
                    if (e is UncertainResponseException) {
                        return@withLock CmdResult(
                            cmd, title, ok = false, error = e.message,
                            notice = e.message, uncertain = true
                        )
                    }
                    throw e
                }
                // Rotate even on failure: the panel may have consumed the token.
                val tokenExpired = refreshPostTokenInternal() == TOKEN_EXPIRED
                when {
                    isSessionExpired(json) -> {
                        expired = true
                        CmdResult(
                            cmd, title, ok = false, json = json,
                            error = tr("نشست منقضی شده؛ دوباره وارد شو"),
                            sessionExpired = true
                        )
                    }
                    successCheck(cmd, json, isPost = true) -> {
                        if (tokenExpired) {
                            // Applied, then the session died on rotation:
                            // success + expiry notice, never a failure
                            // that invites repeating the action.
                            expired = true
                            val notice =
                                tr("انجام شد، ولی نشست منقضی شده؛ دوباره وارد شو")
                            CmdResult(
                                cmd, title, ok = true, json = json,
                                error = notice, sessionExpired = true,
                                notice = notice
                            )
                        } else {
                            CmdResult(cmd, title, ok = true, json = json)
                        }
                    }
                    tokenExpired -> {
                        expired = true
                        CmdResult(
                            cmd, title, ok = false, json = json,
                            error = tr("نشست منقضی شده؛ دوباره وارد شو"),
                            sessionExpired = true
                        )
                    }
                    else -> CmdResult(
                        cmd, title, ok = false, json = json,
                        error = errorText(json)
                    )
                }
            }
        } catch (e: Exception) {
            CmdResult(cmd, title, ok = false, error = friendlyError(e))
        }
        // Notify outside the lock so the UI may call logout() safely.
        if (expired) notifySessionExpired()
        return result
    }

    /**
     * Ask the modem to export its config (cmd 180), then download the file
     * the panel links to. Returns null on any failure — never a stale file
     * from an earlier export.
     */
    fun downloadConfig(): ByteArray? {
        return try {
            val export = getCmd(180, tr("خروجی تنظیمات"))
            if (!export.ok || export.json == null ||
                hasErrorIndicators(export.json)
            ) {
                return null
            }
            val url = URL("http://$ip/cfg_export_config_file.conf")
            val connection = openConnection(url)
            try {
                connection.requestMethod = "GET"
                // A redirect means the login page, not the config file.
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 8000
                connection.readTimeout = 15000
                connection.setRequestProperty("Referer", "http://$ip/index.html")
                connection.setRequestProperty("Cookie", "sessionId=$sessionId")
                if (connection.responseCode !in 200..299) return null
                val bytes = readCapped(connection.inputStream, MAX_CONFIG_BYTES)
                when {
                    // Session expiry first: it can arrive as a JSON
                    // body ({"message":"NO_AUTH"}), which the generic
                    // JSON rejection below would otherwise swallow
                    // without ever notifying the UI to log out.
                    isConfigSessionExpired(bytes) -> {
                        notifySessionExpired()
                        null
                    }
                    isPlausibleConfig(bytes) -> bytes
                    else -> null
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    fun logout() {
        postMutex.withLock {
            try {
                rawPost(basePayload(101, "GET"), "index.html")
            } catch (e: Exception) {
                // Best effort only.
            }
            sessionId = ""
            postToken = ""
            level = ""
        }
    }

    fun friendlyError(e: Exception): String {
        // Our own messages are already Persian and safe to show.
        if (e is ModemException) {
            return e.message ?: tr("ارتباط با مودم ناموفق بود؛ وای‌فای و آدرس پنل را چک کن و دوباره تلاش کن.")
        }
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            msg.contains("failed to connect", true) ||
                msg.contains("Connection refused", true) ||
                msg.contains("Network is unreachable", true) ||
                msg.contains("No route to host", true) ->
                tr("به مودم (%s) نرسیدم. گوشی باید روی وای‌فای همان مودم باشد و VPN خاموش باشد.").format(ip)
            msg.contains("timeout", true) || msg.contains("timed out", true) ->
                tr("مودم دیر جواب داد؛ اتصال وای‌فای را چک کن و دوباره تلاش کن.")
            // Never surface a raw (English) exception to the user.
            else -> tr("ارتباط با مودم ناموفق بود؛ وای‌فای و آدرس پنل را چک کن و دوباره تلاش کن.")
        }
    }

    companion object {
        /** Hard cap for any single panel response body. */
        const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        const val MAX_CONFIG_BYTES = 8 * 1024 * 1024

        private const val TOKEN_OK = 0
        private const val TOKEN_EXPIRED = 1
        private const val TOKEN_FAILED = 2

        /** Commands whose GET answer is plain text, not JSON (PANEL-API-MAP). */
        val RAW_TEXT_COMMANDS = setOf(266, 267, 273, 421, 17)

        /** Read-only commands used in phase 1, with Persian titles. */
        val READ_COMMANDS: List<Pair<Int, String>> get() = listOf(
            401 to "داشبورد",
            113 to "وضعیت سیستم",
            205 to "اطلاعات شبکه",
            133 to "اطلاعات WAN",
            207 to "اطلاعات دستگاه",
            43 to "نسخه دستگاه",
            223 to "دستگاه‌های DHCP",
            224 to "متصل‌های وای‌فای ۲٫۴",
            225 to "متصل‌های وای‌فای ۵"
        )

        /**
         * RFC1918 private IPv4 only (10/8, 172.16/12, 192.168/16).
         * The panel is plain HTTP, so the app must never be pointed at a
         * public address. Hostnames, ports and IPv6 are rejected.
         */
        fun isPrivateIp(value: String): Boolean {
            // Persian/Arabic digits and the Persian decimal separator
            // (٫) are accepted and normalized before checking.
            val parts = Validators.normalizeDigits(value).trim().split(".")
            if (parts.size != 4) return false
            val octets = parts.map { part ->
                if (part.isEmpty() || part.length > 3 ||
                    !part.all { it in '0'..'9' } ||
                    (part.length > 1 && part.startsWith("0"))
                ) return false
                part.toIntOrNull() ?: return false
            }
            if (octets.any { it !in 0..255 }) return false
            return when (octets[0]) {
                10 -> true
                172 -> octets[1] in 16..31
                192 -> octets[1] == 168
                else -> false
            }
        }

        /**
         * NO_AUTH / LOGIN_TIMEOUT only in the top-level `message`/`status`
         * fields. Nested/arbitrary fields (e.g. an SMS body containing
         * that text) must not log the user out.
         */
        fun isSessionExpired(json: JSONObject): Boolean =
            listOf("message", "status").any { key ->
                val value = json.opt(key)?.toString()?.trim()
                value == "NO_AUTH" || value == "LOGIN_TIMEOUT"
            }

        private fun truthy(value: Any?): Boolean? = when (value) {
            null, JSONObject.NULL -> null
            is Boolean -> value
            is Number -> value.toDouble() != 0.0
            is String -> when (value.trim().lowercase()) {
                "1", "true", "success", "ok" -> true
                "0", "false", "", "fail", "failed", "failure", "error" -> false
                else -> null
            }
            else -> null
        }

        // Per-command `flag` semantics from PANEL-API-MAP.md: some pages
        // succeed on flag=="1", others on flag=="0". Generic flag handling
        // would misjudge half of them, so unknown commands ignore `flag`
        // (e.g. cmd 270 AT, where flag carries the result text).
        private val FLAG_ONE_SUCCESS = setOf(246, 260, 249, 250)
        // 115 = IP-reservation lease save: panel judges it flag=="0".
        private val FLAG_ZERO_SUCCESS = setOf(290, 251, 458, 363, 255, 115)
        // GET-shaped commands the panel still judges by message=="0".
        private val MESSAGE_ZERO_GET = setOf(288)
        // POST pages with no field check at all in the panel (any success
        // callback counts): 332 VXLAN, 17 log clear, 337 traffic reset,
        // 336 WAN link detect, 30 default filter, 168 network tools
        // (PANEL-API-MAP.md). Only these may succeed on an empty {} answer.
        private val UNCHECKED_POST = setOf(332, 17, 337, 336, 30, 168)

        /**
         * Rule-list `datas` as the panel treats it: missing/null means
         * an empty list (real modem, 2026-12-23: empty filter/parental/
         * route lists answer without `datas`). Returns null only for a
         * malformed answer: non-array `datas`, or a non-object entry
         * (dropping it would delete it on the next save).
         */
        fun datasList(json: JSONObject?): JSONArray? {
            if (json == null) return null
            if (!json.has("datas") || json.isNull("datas")) return JSONArray()
            val datas = json.optJSONArray("datas") ?: return null
            val allObjects = (0 until datas.length()).all {
                datas.optJSONObject(it) != null
            }
            return if (allObjects) datas else null
        }

        /**
         * New-rule enableLink from a default-filter (28/29/30) answer.
         * Panel: no `datas` (or empty) means its default value, so
         * enableLink=false; datas[0].acceptAll truthy also gives false.
         * Null only for malformed datas / non-object first entry.
         */
        fun defaultFilterEnableLink(json: JSONObject?): Boolean? {
            if (json == null || hasErrorIndicators(json)) return null
            val datas = datasList(json) ?: return null
            if (datas.length() == 0) return false
            val first = datas.optJSONObject(0) ?: return null
            val acceptAll = first.opt("acceptAll")
            val on = acceptAll == true ||
                acceptAll?.toString()?.trim() in listOf("true", "1") ||
                (acceptAll is Number && acceptAll.toInt() == 1)
            return !on
        }

        /**
         * Phonebook `data`: missing/null = empty phonebook (modem omits
         * it when no contacts, like rule-list `datas`). Null only when
         * malformed (non-array or non-object entry).
         */
        fun phonebookData(json: JSONObject?): JSONArray? {
            if (json == null) return null
            if (!json.has("data") || json.isNull("data")) return JSONArray()
            val data = json.optJSONArray("data") ?: return null
            val allObjects = (0 until data.length()).all {
                data.optJSONObject(it) != null
            }
            return if (allObjects) data else null
        }

        /** Key present with a real value; JSON null counts as absent. */
        fun present(json: JSONObject, key: String): Boolean =
            json.has(key) && !json.isNull(key)

        /** Trimmed string form of a present value, else null. */
        private fun presentString(json: JSONObject, key: String): String? =
            if (present(json, key)) json.opt(key)?.toString()?.trim() else null

        private val ERROR_MESSAGES = setOf(
            "fail", "failed", "failure", "error", "function close",
            "not_verified", "invalid", "denied", "unauthorized", "timeout"
        )

        private fun isErrorMessage(message: String?): Boolean {
            val m = message?.trim()?.lowercase() ?: return false
            return m in ERROR_MESSAGES || m.startsWith("error") ||
                m.startsWith("fail")
        }

        /**
         * Any explicit failure indicator in a response, regardless of
         * which success field a page uses. Forms whose panel page has no
         * strict success field must still fail on these (and on a
         * network failure, where there is no JSON at all).
         */
        fun hasErrorIndicators(json: JSONObject): Boolean {
            if (isSessionExpired(json)) return true
            if (json.optString("login_fail") == "fail" ||
                json.optString("login_fail2") == "fail"
            ) return true
            // JSON null is treated as absent for every indicator field,
            // never as the string "null" or as a failure code.
            if (present(json, "success") &&
                truthy(json.opt("success")) == false
            ) return true
            if (presentString(json, "errorCode")?.let { it != "0" } == true) {
                return true
            }
            if (presentString(json, "sendInfo")?.let { it != "0" } == true) {
                return true
            }
            if (presentString(json, "isSuccess")?.let { it != "0" } == true) {
                return true
            }
            if (truthy(json.opt("saveFail")) == true) return true
            return isErrorMessage(presentString(json, "message"))
        }

        /**
         * Strict success base, mirroring the Wi-Fi pages' check:
         * transport ok, a JSON body, no error indicators, and no
         * numeric non-zero `message` (an error code, never success).
         * A lone success-looking field on a failed/expired answer
         * must never be reported as success.
         */
        fun strictSuccessBase(result: CmdResult): Boolean {
            if (!result.ok) return false
            val json = result.json ?: return false
            if (hasErrorIndicators(json)) return false
            val message = presentString(json, "message")
            val numeric = message?.toIntOrNull()
            return numeric == null || numeric == 0
        }

        /** Panel success `message=="0"`, judged strictly. */
        fun messageZeroSuccess(result: CmdResult): Boolean =
            strictSuccessBase(result) &&
                presentString(result.json!!, "message") == "0"

        /** Panel success `1==success` (1/true/"1"), judged strictly. */
        fun successOneSuccess(result: CmdResult): Boolean {
            if (!strictSuccessBase(result)) return false
            val json = result.json ?: return false
            if (!present(json, "success")) return false
            val v = json.opt("success")
            return v == 1 || v == true || v?.toString() == "1"
        }

        /** Truthy `success`, judged strictly. */
        fun successTruthySuccess(result: CmdResult): Boolean {
            if (!strictSuccessBase(result)) return false
            val json = result.json ?: return false
            if (!present(json, "success")) return false
            val v = json.opt("success")
            return v == true || (v is Number && v.toInt() != 0) ||
                v?.toString() == "1" || v?.toString() == "true"
        }

        /**
         * True when a config-download body is a session-expiry
         * answer: plain NO_AUTH/LOGIN_TIMEOUT (optionally quoted)
         * or a JSON object whose top-level message/status says so.
         */
        fun isConfigSessionExpired(bytes: ByteArray): Boolean {
            val text = bytes.toString(Charsets.UTF_8)
                .trim().trim('\uFEFF').trim()
            if (text in setOf(
                    "NO_AUTH", "LOGIN_TIMEOUT",
                    "\"NO_AUTH\"", "\"LOGIN_TIMEOUT\""
                )
            ) {
                return true
            }
            if (!text.startsWith("{")) return false
            return try {
                isSessionExpired(JSONObject(text))
            } catch (e: Exception) {
                false
            }
        }

        /**
         * A downloaded body that can plausibly be the config export.
         * The real file's exact shape is not in the panel captures
         * (it may be binary or key=value text), so this rejects only
         * what cannot be a config: empty/tiny bodies, HTML login or
         * error pages, JSON answers, and short plain-text error
         * replies ("error", "404 Not Found", ...). Anything larger
         * or structured passes untouched.
         */
        fun isPlausibleConfig(bytes: ByteArray): Boolean {
            if (bytes.size < 16) return false
            val text = bytes.toString(Charsets.UTF_8)
                .trimStart().trimStart('\uFEFF').trimStart()
            if (text.startsWith("<") || text.startsWith("{") ||
                text.startsWith("[")
            ) {
                return false
            }
            val trimmed = text.trim()
            val singleLine = !trimmed.contains('\n')
            if (singleLine && trimmed.length < 200) {
                val lower = trimmed.lowercase()
                val errorWords = listOf(
                    "error", "fail", "not found", "unauthorized",
                    "forbidden", "no_auth", "login_timeout",
                    "invalid", "denied", "timeout"
                )
                // key=value structure is config-shaped even when a
                // value contains an error-like word (timeout=30).
                if (!trimmed.contains('=') &&
                    errorWords.any { lower.contains(it) }
                ) {
                    return false
                }
                // A one-line body with no key=value structure and no
                // whitespace-separated fields is an error reply, not
                // a full modem config.
                if (!trimmed.contains('=') &&
                    trimmed.split(Regex("\\s+")).size < 3
                ) {
                    return false
                }
            }
            return true
        }

        /**
         * Panel success conditions vary per page (PANEL-API-MAP.md):
         * `success` bool/1/"1", `flag`, `errorCode=="0"`, `sendInfo=="0"`,
         * `message` "0"/"success"/"" and a few unchecked pages.
         * Any explicit failure indicator fails, even beside a success one.
         * For plain data GETs an unrelated `message` value is not a failure.
         */
        fun successCheck(cmd: Int, json: JSONObject, isPost: Boolean = false): Boolean {
            if (isSessionExpired(json)) return false
            if (json.optString("login_fail") == "fail" ||
                json.optString("login_fail2") == "fail"
            ) return false

            // 245 REMOTE_PACKET_CAPTURE: the panel judges the POST by
            // `saveFail` alone — truthy is failure, anything else
            // (absent, JSON null, "0", false) is success.
            if (cmd == 245 && isPost) {
                return truthy(json.opt("saveFail")) != true
            }

            // Explicit failure indicators always win. JSON null counts
            // as absent for success/errorCode/sendInfo/isSuccess/
            // message/flag, never as the string "null" or a failure.
            if (present(json, "success") &&
                truthy(json.opt("success")) == false
            ) return false
            if (presentString(json, "errorCode")?.let { it != "0" } == true) {
                return false
            }
            if (presentString(json, "sendInfo")?.let { it != "0" } == true) {
                return false
            }
            if (presentString(json, "isSuccess")?.let { it != "0" } == true) {
                return false
            }
            val message = presentString(json, "message")
            val flag = presentString(json, "flag")
            if (cmd in FLAG_ONE_SUCCESS && flag != null && flag != "1") {
                return false
            }
            // 115's flag=="0" rule is the lease *save* judgement; a
            // lease GET carrying some other flag must not fail the load.
            if (cmd in FLAG_ZERO_SUCCESS && flag != null && flag != "0" &&
                (cmd != 115 || isPost)
            ) {
                return false
            }
            if (cmd == 244 && json.optString("random_ping").isEmpty()) return false
            if (cmd == 228 && isPost && json.optString("sccan_plmn_list").isEmpty()) {
                return false
            }
            // Known-criteria commands must actually carry their field.
            if (cmd in MESSAGE_ZERO_GET && message != "0") return false
            if (cmd == 270 && isPost && json.optString("flag").isEmpty()) return false
            // On POSTs a non-success message is an error code / refusal
            // ("function close", 101..113, ...), never payload.
            if (isPost && message != null &&
                message !in setOf("", "0", "success")
            ) return false
            // On GETs a payload `message` (e.g. "LTE", a USSD reply) is
            // data, but an error string is a failure, not data.
            if (!isPost && isErrorMessage(message)) return false
            if (truthy(json.opt("saveFail")) == true) return false
            // Flag-judged POST pages must actually carry their flag;
            // a missing flag is not an automatic success (an explicit
            // success field still counts).
            if (isPost && (cmd in FLAG_ONE_SUCCESS || cmd in FLAG_ZERO_SUCCESS) &&
                flag == null &&
                !(present(json, "success") &&
                    truthy(json.opt("success")) == true)
            ) return false

            // Positive indicators.
            if (present(json, "success") &&
                truthy(json.opt("success")) == true
            ) return true
            if (present(json, "errorCode") || present(json, "sendInfo") ||
                present(json, "isSuccess")
            ) {
                return true // already verified "0" above
            }
            if ((cmd in FLAG_ONE_SUCCESS || cmd in FLAG_ZERO_SUCCESS) &&
                flag != null
            ) return true // already verified above
            if (cmd == 270 && isPost) return true // flag text verified above
            if (cmd == 244) return true // random_ping verified above
            if (cmd == 228 && isPost) return true // sccan_plmn_list verified
            if (message != null && message in setOf("", "0", "success")) return true

            // Fallback: data GETs succeed on any well-formed answer with
            // no failure indicator. POSTs need a positive indicator,
            // except the panel's documented unchecked pages; an empty {}
            // POST answer is never a success on its own.
            return !isPost || cmd in UNCHECKED_POST
        }

        private fun errorText(json: JSONObject): String {
            val message = presentString(json, "message").orEmpty()
            val errorCode = presentString(json, "errorCode")
            return when {
                message.isNotEmpty() && message !in setOf("0", "success") ->
                    tr("مودم درخواست را رد کرد: %s").format(message)
                errorCode != null && errorCode != "0" ->
                    tr("مودم درخواست را رد کرد (کد %s)").format(errorCode)
                else -> tr("مودم درخواست را رد کرد")
            }
        }

        private val SENSITIVE_KEYS = listOf(
            "imei", "imsi", "iccid", "serial", "passwd", "password", "token",
            "session", "auth", "mac", "phone", "msisdn", "pin", "puk",
            "ssid", "hostname", "host_name", "device_sn", "module_sn",
            "psk", "secret", "community", "mobilnumber", "email",
            "user", "cell", "enodeb", "ecgi", "ncgi", "plmn", "tac", "lac",
            "identifier", "subscriber", "account", "eid", "meid", "esn",
            "uuid", "guid", "barcode"
        )

        private fun isSensitiveKey(key: String): Boolean {
            val lower = key.lowercase()
            return SENSITIVE_KEYS.any { lower.contains(it) } ||
                // loginPsw / wifiPsw / pswd and friends.
                lower.contains("psw") ||
                // authPass / privPass / wifiPass (camelCase suffix),
                // a bare "pass", or a snake_case *_pass suffix. A plain
                // substring check would also mask unrelated keys such
                // as "bypass", "passThrough" or "passage".
                key.endsWith("Pass") || lower == "pass" ||
                lower.endsWith("_pass") || lower.endsWith("-pass") ||
                lower == "key" || lower.endsWith("_key") ||
                (lower.endsWith("key") && lower.contains("wifi")) ||
                lower == "sn" || lower.endsWith("_sn")
        }

        /** Mask identifiers before a diagnostic report leaves the phone. */
        fun maskedCopy(value: Any?): Any? {
            return when (value) {
                is JSONObject -> {
                    val out = JSONObject()
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val lower = key.lowercase()
                        out.put(
                            key,
                            when {
                                isSensitiveKey(key) -> "***"
                                lower.contains("ipv6") || lower.contains("ip6") ->
                                    maskIpv6(value.optString(key))
                                lower.contains("ip") -> maskIp(value.optString(key))
                                else -> maskedCopy(value.opt(key))
                            }
                        )
                    }
                    out
                }
                is JSONArray -> {
                    val out = JSONArray()
                    for (i in 0 until value.length()) out.put(maskedCopy(value.opt(i)))
                    out
                }
                is String -> maskString(value)
                // Numeric identifiers (IMEI/IMSI/ICCID/phone sent as JSON
                // numbers under an innocuous key) must not slip through
                // just because they are not strings.
                is Number -> {
                    val digits = value.toString()
                        .substringBefore('.').substringBefore('E')
                        .substringBefore('e').trimStart('-', '+')
                    if (digits.length >= 10 &&
                        digits.all { it in '0'..'9' }
                    ) "***" else value
                }
                else -> value
            }
        }

        private fun maskIp(value: String): String {
            val parts = value.trim().split(".")
            return if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
                "${parts[0]}.${parts[1]}.x.x"
            } else {
                maskString(value)
            }
        }

        private fun maskIpv6(value: String): String {
            val trimmed = value.trim()
            if (!trimmed.contains(":")) return maskString(value)
            val first = trimmed.substringBefore(":").ifEmpty { "x" }
            return "$first:x:x:x:x:x:x:x"
        }

        private val URL_CREDENTIALS = Regex("""(://)[^/@\s]+@""")
        private val QUERY_SECRET = Regex(
            """(?i)\b(password|passwd|pwd|psw|pass|token|secret|key)=[^&\s]+"""
        )
        private val IPV4_IN_TEXT = Regex("""\b(\d{1,3})\.(\d{1,3})\.\d{1,3}\.\d{1,3}\b""")
        private val IPV6_IN_TEXT = Regex(
            """\b(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{1,4}\b|""" +
                """\b[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{0,4}){2,7}\b"""
        )
        private val MAC_IN_TEXT = Regex(
            """\b(?:[0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}\b"""
        )
        // Phone-length (11+) digit runs, optionally spaced/dashed;
        // clock times (12:34:56) never match.
        private val LONG_DIGITS = Regex("""(?<!\d)(?:\d[ -]?){10,}\d(?!\d)""")
        private val LONG_DIGITS_FA = Regex("[\u06F0-\u06F9\u0660-\u0669]{11,}")

        /** Mask IPs, MACs, URL passwords and long identifiers inside text. */
        private fun maskString(value: String): String {
            var out = URL_CREDENTIALS.replace(value) { "${it.groupValues[1]}***:***@" }
            out = QUERY_SECRET.replace(out) { "${it.groupValues[1]}=***" }
            out = MAC_IN_TEXT.replace(out, "**:**:**:**:**:**")
            out = IPV6_IN_TEXT.replace(out) { match ->
                // Avoid masking plain times like 12:34:56.
                if (match.value.contains("::") ||
                    match.value.any { it in 'a'..'f' || it in 'A'..'F' }
                ) {
                    maskIpv6(match.value)
                } else {
                    match.value
                }
            }
            out = IPV4_IN_TEXT.replace(out) {
                "${it.groupValues[1]}.${it.groupValues[2]}.x.x"
            }
            out = LONG_DIGITS.replace(out) { match ->
                if (match.value.count { it.isDigit() } >= 11) "***" else match.value
            }
            out = LONG_DIGITS_FA.replace(out, "***")
            return out
        }
    }
}
