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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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

    /**
     * Session fields as one immutable snapshot behind a @Volatile
     * reference: readers on any thread (dashboard refresh, forms,
     * download) always see a consistent language/sessionId/level/
     * generation set, never a half-cleared mix from a concurrent
     * logout or re-login. [generation] stamps each successful login
     * (per panel IP, across client instances) so a superseded client
     * can neither log out nor report expiry for the newer session.
     */
    private data class SessionState(
        val language: String = "EN",
        val sessionId: String = "",
        val level: String = "",
        val generation: Long = 0
    )

    @Volatile
    private var sessionState = SessionState()
    private val sessionLock = Any()

    private fun updateSession(transform: (SessionState) -> SessionState) {
        synchronized(sessionLock) { sessionState = transform(sessionState) }
    }

    var language: String
        get() = sessionState.language
        private set(value) = updateSession { it.copy(language = value) }
    var sessionId: String
        get() = sessionState.sessionId
        private set(value) = updateSession { it.copy(sessionId = value) }
    var level: String
        get() = sessionState.level
        private set(value) = updateSession { it.copy(level = value) }

    @Volatile
    private var postToken: String = ""

    /**
     * Invoked (once per session, on the calling IO thread, never while
     * [postMutex] is held) when the modem reports NO_AUTH/LOGIN_TIMEOUT.
     * The UI should drop back to the login screen.
     */
    @Volatile
    var onSessionExpired: (() -> Unit)? = null
    private val expiryNotified = AtomicBoolean(false)

    // Shared per panel IP across client instances: two clients for
    // the same modem must never POST (and rotate the single-use
    // token) in parallel.
    private val postMutex = postLockFor(ip)

    /**
     * Network to reach the panel on. Wi-Fi is preferred and bound
     * explicitly, so panel traffic (plain HTTP, password hash) never
     * enters a VPN tunnel. With no Wi-Fi, the default route is only
     * acceptable when no VPN is active (Ethernet/USB tethering to the
     * modem is a legitimate LAN path); if a VPN transport is up and
     * there is no Wi-Fi to bind to, fail clearly instead of silently
     * sending cleartext panel traffic into the tunnel.
     */
    private fun scanNetworks(): Pair<Network?, Boolean>? {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                as ConnectivityManager
            var wifiNetwork: Network? = null
            var vpn = false
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                if (isVpn) vpn = true
                if (wifiNetwork == null && !isVpn &&
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                ) {
                    wifiNetwork = network
                }
            }
            wifiNetwork to vpn
        } catch (e: Exception) {
            null
        }
    }

    private fun modemNetwork(): Network? {
        var scan = scanNetworks() ?: return null
        // Wi-Fi briefly disappears while the modem restarts a radio
        // (e.g. saving WPS): re-scan once after a short wait instead
        // of falsely reporting "VPN on, modem Wi-Fi not connected".
        if (networkChoice(scan.first != null, scan.second) ==
            NetworkChoice.BLOCKED_VPN
        ) {
            try { Thread.sleep(1500) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            scan = scanNetworks() ?: return null
        }
        return when (networkChoice(scan.first != null, scan.second)) {
            NetworkChoice.WIFI -> scan.first
            NetworkChoice.DEFAULT -> null
            NetworkChoice.BLOCKED_VPN -> throw ModemException(
                tr(
                    "VPN روشن است و وای‌فای مودم وصل نیست؛ برای وصل شدن به پنل، " +
                        "VPN را خاموش کن یا به وای‌فای همان مودم وصل شو."
                )
            )
        }
    }

    private fun openConnection(url: URL): HttpURLConnection =
        (modemNetwork()?.openConnection(url) ?: url.openConnection())
            as HttpURLConnection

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
            // Never follow redirects: the private-IP guard checked the
            // panel address, and a 307/308 from a LAN impostor must not
            // replay the body (session/token/password hash) elsewhere.
            connection.instanceFollowRedirects = false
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
            // Connect first: a connect/refused/unreachable failure here
            // means nothing was sent, so it must never be reported as
            // sent-but-unconfirmed. From the first body byte on, the
            // modem may apply the action even if the write then fails
            // midway or the answer is lost.
            connection.connect()
            sent = true
            connection.outputStream.use { it.write(body) }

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
            if (lostResponseIsUncertain(sent, uncertainOnLostResponse) &&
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

    private fun basePayload(
        cmd: Int,
        method: String,
        state: SessionState = sessionState
    ): JSONObject {
        return JSONObject()
            .put("cmd", cmd)
            .put("method", method)
            .put("language", state.language)
            .put("sessionId", state.sessionId)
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
            // Stamp the new generation as soon as the modem issued a
            // session: from here on, any older client's delayed logout
            // or expiry report for this panel is superseded and must
            // not touch this session.
            val generation = nextLoginGeneration(ip)
            updateSession {
                it.copy(
                    sessionId = newSession,
                    level = result.optString("user_level"),
                    generation = generation
                )
            }
            expiryNotified.set(false)
            postToken = ""
            when (refreshPostTokenInternal()) {
                TOKEN_EXPIRED -> {
                    updateSession { it.copy(sessionId = "", level = "") }
                    postToken = ""
                    throw ModemException(tr("نشست منقضی شده؛ دوباره وارد شو"))
                }
                TOKEN_FAILED -> {
                    // Logged in but no POST token: writes would all fail,
                    // so do not enter the app in a half-working state.
                    updateSession { it.copy(sessionId = "", level = "") }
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
        val state = sessionState
        // No session, no token request: an unauthenticated cmd 233
        // would only earn a NO_AUTH that looks like an expiry.
        if (state.sessionId.isEmpty()) {
            postToken = ""
            return TOKEN_FAILED
        }
        return try {
            val result = rawPost(basePayload(233, "GET", state), "index.html")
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

    /**
     * Refresh with retries: saving WPS (and similar radio changes)
     * restarts Wi-Fi, so the first token request after the POST can
     * fail while the radio comes back. Caller holds [postMutex].
     */
    private fun refreshPostTokenWithRetry(attempts: Int = 5): Int {
        var result = refreshPostTokenInternal()
        var left = attempts - 1
        while (result == TOKEN_FAILED && left > 0) {
            try { Thread.sleep(2000) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            result = refreshPostTokenInternal()
            left--
        }
        return result
    }

    fun refreshPostToken() {
        val state = postMutex.withLock { refreshPostTokenInternal() }
        if (state == TOKEN_EXPIRED) notifySessionExpired()
    }

    private fun notifySessionExpired() {
        val state = sessionState
        // A superseded client (a newer login for this panel exists)
        // or an already logged-out one must not bounce the UI out of
        // the current session.
        if (state.sessionId.isEmpty() ||
            state.generation != latestLoginGeneration(ip)
        ) {
            return
        }
        if (expiryNotified.compareAndSet(false, true)) {
            try {
                onSessionExpired?.invoke()
            } catch (e: Exception) {
                // UI callback must never break the IO caller.
            }
        }
    }

    private fun expiredResult(
        cmd: Int,
        title: String,
        json: JSONObject?,
        notify: Boolean = true
    ): CmdResult {
        // actionCmd passes notify=false while postMutex is held and
        // notifies after releasing it (UI may call logout()).
        if (notify) notifySessionExpired()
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
    fun actionCmd(cmd: Int, title: String, extra: JSONObject? = null): CmdResult {
        val result = postMutex.withLock {
            getCmdImpl(cmd, title, extra, writeLike = true, notifyExpired = false)
        }
        // Notify only after releasing postMutex, like postCmd.
        if (result.sessionExpired) notifySessionExpired()
        return result
    }

    private fun getCmdImpl(
        cmd: Int,
        title: String,
        extra: JSONObject?,
        writeLike: Boolean,
        notifyExpired: Boolean = true
    ): CmdResult {
        // One consistent session snapshot for the whole request; with
        // no session there is nothing to send (an empty sessionId
        // would only earn a spurious NO_AUTH).
        val state = sessionState
        if (state.sessionId.isEmpty()) {
            return expiredResult(cmd, title, null, notifyExpired)
        }
        // Calibration / ENDC / system-log reads answer plain text, not JSON.
        if (cmd in RAW_TEXT_COMMANDS) {
            return getRawCmd(cmd, title, extra, state, notifyExpired)
        }
        return try {
            val payload = basePayload(cmd, "GET", state)
            mergeExtra(payload, extra)
            val result = rawPost(payload, "index.html", writeLike)
            if (isSessionExpired(result)) {
                expiredResult(cmd, title, result, notifyExpired)
            } else if (
                // Write-like actions are judged by their own strict
                // per-command criteria, never by the data-GET fallback
                // (an empty {} answer is not a successful action).
                if (writeLike) actionSuccessCheck(cmd, result, extra)
                else successCheck(cmd, result, isPost = false, request = extra)
            ) {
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
    fun getRawCmd(cmd: Int, title: String, extra: JSONObject? = null): CmdResult =
        getRawCmd(cmd, title, extra, sessionState)

    private fun getRawCmd(
        cmd: Int,
        title: String,
        extra: JSONObject?,
        state: SessionState,
        notifyExpired: Boolean = true
    ): CmdResult {
        if (state.sessionId.isEmpty()) {
            return expiredResult(cmd, title, null, notifyExpired)
        }
        return try {
            val payload = basePayload(cmd, "GET", state)
            mergeExtra(payload, extra)
            val (code, text) = rawRequest(payload, "index.html")
            when {
                text == "NO_AUTH" || text == "LOGIN_TIMEOUT" ->
                    expiredResult(cmd, title, null, notifyExpired)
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
                            expiredResult(cmd, title, json, notifyExpired)
                        json != null && !successCheck(
                            cmd, json, isPost = false, request = extra
                        ) ->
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
                val state = sessionState
                if (state.sessionId.isEmpty()) {
                    expired = true
                    return@withLock CmdResult(
                        cmd, title, ok = false,
                        error = tr("نشست منقضی شده؛ دوباره وارد شو"),
                        sessionExpired = true
                    )
                }
                // Refresh the rotating token immediately before the
                // POST, under the per-modem lock: a token fetched at
                // login (or after the previous POST) may have been
                // rotated away by the web panel or another client,
                // and a stale/empty token would be rejected (or
                // worse, half-applied). No fresh token, no POST.
                run {
                    when (refreshPostTokenWithRetry(3)) {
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
                val payload = basePayload(cmd, "POST", state)
                    .put("token", postToken)
                mergeExtra(payload, extra)
                val json = try {
                    rawPost(payload, "index.html", uncertainOnLostResponse = true)
                } catch (e: Exception) {
                    // Only a sent-but-unanswered request is uncertain:
                    // a connect failure / VPN block means nothing was
                    // sent, the token was not consumed, and the plain
                    // failure must reach the caller untouched (never
                    // upgraded to "maybe applied" by a token refresh
                    // that happens to find the session expired).
                    if (e !is UncertainResponseException) throw e
                    // Rotate: the panel may have consumed the
                    // single-use token even though the answer was lost.
                    val refresh = refreshPostTokenWithRetry()
                    if (refresh == TOKEN_OK && cmd == 132) {
                        // WPS save restarts the radio and the answer is
                        // routinely lost; once the token is back, verify
                        // by re-reading the switch instead of reporting
                        // an uncertain failure for an applied change.
                        val sub = extra.optInt("subcmd", 0)
                        val key = if (sub == 0) "wlan2g_wps_switch"
                            else "wlan5g_wps_switch"
                        val want = extra.optString(key)
                        val check = try {
                            rawPost(
                                basePayload(132, "GET", state)
                                    .put("subcmd", sub),
                                "index.html"
                            )
                        } catch (e2: Exception) { null }
                        if (check != null && !isSessionExpired(check) &&
                            present(check, key) &&
                            check.optString(key) == want
                        ) {
                            return@withLock CmdResult(
                                cmd, title, ok = true, json = check
                            )
                        }
                    }
                    if (refresh == TOKEN_EXPIRED) {
                        // Modem reachable and session gone: the action was
                        // most likely applied but its answer was lost.
                        // Report it as sent (not a plain failure) so a
                        // non-repeatable action is not blindly retried.
                        expired = true
                        val notice = tr(
                            "ارسال شد ولی پاسخ کامل نیامد و نشست منقضی شده؛ دوباره وارد شو و قبل از تکرار، نتیجه را بررسی کن"
                        )
                        return@withLock CmdResult(
                            cmd, title, ok = false, error = notice,
                            sessionExpired = true, notice = notice,
                            uncertain = true
                        )
                    }
                    // Sent but the answer was lost (timeout/EOF/empty or
                    // unreadable body): not a plain failure and never an
                    // invitation to retry a non-idempotent action.
                    return@withLock CmdResult(
                        cmd, title, ok = false, error = e.message,
                        notice = e.message, uncertain = true
                    )
                }
                // Rotate even on failure: the panel may have consumed the token.
                val tokenExpired = refreshPostTokenWithRetry() == TOKEN_EXPIRED
                when {
                    isSessionExpired(json) -> {
                        expired = true
                        CmdResult(
                            cmd, title, ok = false, json = json,
                            error = tr("نشست منقضی شده؛ دوباره وارد شو"),
                            sessionExpired = true
                        )
                    }
                    successCheck(cmd, json, isPost = true, request = extra) -> {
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
    fun logout() {
        postMutex.withLock {
            val state = sessionState
            // Generation check: if a newer login for this panel has
            // superseded this client, sending cmd 101 could kill the
            // fresh session on the modem — clear locally only.
            if (shouldSendLogout(
                    state.sessionId.isNotEmpty(),
                    state.generation,
                    latestLoginGeneration(ip)
                )
            ) {
                try {
                    rawPost(basePayload(101, "GET", state), "index.html")
                } catch (e: Exception) {
                    // Best effort only.
                }
            }
            updateSession { it.copy(sessionId = "", level = "") }
            postToken = ""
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

        private const val TOKEN_OK = 0
        private const val TOKEN_EXPIRED = 1
        private const val TOKEN_FAILED = 2

        /** Commands whose GET answer is plain text, not JSON (PANEL-API-MAP). */
        val RAW_TEXT_COMMANDS = setOf(266, 267, 273, 421, 17)

        /** How panel traffic may leave the phone; see modemNetwork(). */
        enum class NetworkChoice { WIFI, DEFAULT, BLOCKED_VPN }

        internal fun networkChoice(
            wifiAvailable: Boolean,
            vpnActive: Boolean
        ): NetworkChoice = when {
            wifiAvailable -> NetworkChoice.WIFI
            vpnActive -> NetworkChoice.BLOCKED_VPN
            // No Wi-Fi and no VPN: Ethernet/USB tethering to the modem
            // is a legitimate LAN path via the default route.
            else -> NetworkChoice.DEFAULT
        }

        // Latest login generation per panel IP, across client
        // instances: a delayed logout/expiry from a superseded client
        // must never kill or bounce the newer session.
        private val loginGenerations = ConcurrentHashMap<String, AtomicLong>()

        private fun nextLoginGeneration(ip: String): Long =
            loginGenerations.computeIfAbsent(ip) { AtomicLong(0) }
                .incrementAndGet()

        private fun latestLoginGeneration(ip: String): Long =
            loginGenerations[ip]?.get() ?: 0L

        private val postLocks = ConcurrentHashMap<String, ReentrantLock>()

        internal fun postLockFor(ip: String): ReentrantLock =
            postLocks.computeIfAbsent(ip) { ReentrantLock() }

        internal fun shouldSendLogout(
            hasSession: Boolean,
            generation: Long,
            latestGeneration: Long
        ): Boolean = hasSession && generation != 0L &&
            generation == latestGeneration

        /**
         * A lost response is only "sent but unconfirmed" when the
         * request bytes actually went out ([sent]) on a write-like
         * command; a connect failure is a plain failure.
         */
        internal fun lostResponseIsUncertain(
            sent: Boolean,
            uncertainOnLostResponse: Boolean
        ): Boolean = sent && uncertainOnLostResponse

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
        // 272 = VPN (L2TP/PPTP) save: panel fails only on flag=="0"
        // (vpn.js); judged here as flag=="1" so {flag:0,success:true}
        // is a failure and a missing flag needs a success field.
        private val FLAG_ONE_SUCCESS = setOf(246, 260, 249, 250, 281)
        // 115 = IP-reservation lease save: panel judges it flag=="0".
        private val FLAG_ZERO_SUCCESS = setOf(290, 251, 458, 363, 255, 115, 289)
        // GET-shaped commands the panel still judges by message=="0".
        private val MESSAGE_ZERO_GET = setOf(288)
        // POST pages with no field check at all in the panel (any success
        // callback counts): 332 VXLAN, 17 log clear, 337 traffic reset,
        // 336 WAN link detect, 30 default filter, 168 network tools
        // (PANEL-API-MAP.md). Only these may succeed on an empty {} answer.
        private val UNCHECKED_POST = setOf(332, 17, 337, 336, 30, 168)
        // POST pages whose own panel check accepts an empty message
        // (PANEL-API-MAP): 226 flight/CA (message "0" or ""), 340 NCK
        // unlock ("0" or ""), 372 temperature (""==message), and
        // 251/458 IP passthrough (flag=="0", else "" shown as
        // success). Every other command: an empty message alone is
        // NOT success — it is a missing success field.
        private val EMPTY_MESSAGE_SUCCESS = setOf(226, 340, 372, 251, 458)

        /**
         * Rule-list `datas` as the panel treats it: missing/null means
         * an empty list (real modem, 2026-12-23: empty filter/parental/
         * route lists answer without `datas`). Returns null only for a
         * malformed answer: non-array `datas`, or a non-object entry
         * (dropping it would delete it on the next save).
         */
        fun datasList(json: JSONObject?): JSONArray? {
            // Missing datas is an empty list ONLY with no error
            // indicators: {"message":"500"} (numeric non-zero error
            // code) or success:false etc. must block saving, never
            // read as an empty list a save would write back.
            if (json == null || hasErrorIndicators(json)) return null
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
            if (!first.has("acceptAll") || first.isNull("acceptAll")) {
                return null
            }
            val on = parseAcceptAll(first.opt("acceptAll")) ?: return null
            return !on
        }

        /**
         * Phonebook `data`: missing/null = empty phonebook (modem omits
         * it when no contacts, like rule-list `datas`). Null only when
         * malformed (non-array or non-object entry).
         */
        fun phonebookData(json: JSONObject?): JSONArray? {
            if (json == null || hasErrorIndicators(json)) return null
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
            val message = presentString(json, "message")
            // Numeric non-zero message is an error code (101..113,
            // 500, ...), never payload/success on a load gate.
            val numeric = message?.toIntOrNull()
            if (numeric != null && numeric != 0) return true
            return isErrorMessage(message)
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

        /** Panel `1==success`: int 1, bool true or string "1" only. */
        /**
         * A positive success indicator actually present in the answer
         * (truthy `success`, `message` "0"/"success" — "" only for
         * the commands whose panel check allows it — or a zero
         * errorCode/sendInfo/isSuccess). An empty {} has none.
         */
        /** Panel `1==success`: int 1, bool true or string "1" only. */
        private fun successIsOne(json: JSONObject): Boolean {
            if (!present(json, "success")) return false
            val v = json.opt("success")
            return v == 1 || v == true || v?.toString()?.trim() == "1"
        }

        private fun hasPositiveIndicator(
            cmd: Int,
            json: JSONObject
        ): Boolean {
            if (present(json, "success") &&
                truthy(json.opt("success")) == true
            ) return true
            val message = presentString(json, "message")
            if (message in setOf("0", "success")) return true
            if (message == "" && cmd in EMPTY_MESSAGE_SUCCESS) return true
            return listOf("errorCode", "sendInfo", "isSuccess").any {
                presentString(json, it) == "0"
            }
        }

        /**
         * Strict success for write-like GET actions (actionCmd),
         * judged by each page's own panel criteria (PANEL-API-MAP):
         * 243 WPS `1==success`; 249/250 eSIM `flag=="1"` and
         * `isSuccess=="0"`; 288 rescan `message=="0"`; 239 upgrade
         * start needs a positive indicator and a non-failed
         * `upgrade_from_web` state when present. An empty {} answer
         * is never a successful action.
         */
        fun actionSuccessCheck(
            cmd: Int,
            json: JSONObject,
            request: JSONObject? = null
        ): Boolean {
            if (hasErrorIndicators(json)) return false
            val message = presentString(json, "message")
            // A numeric non-zero message is an error code, never a
            // successful action, whatever else the answer carries.
            val numeric = message?.toIntOrNull()
            if (numeric != null && numeric != 0) return false
            if (message != null && isErrorMessage(message)) return false
            return when (cmd) {
                243 -> successIsOne(json)
                249, 250 -> presentString(json, "flag") == "1" &&
                    presentString(json, "isSuccess") == "0"
                288 -> message == "0"
                239 -> {
                    val state = presentString(json, "upgrade_from_web")
                    when {
                        // 2 downloading, 3 upgrading, 5 rebooting,
                        // 7 auto-loading; 4/other is failed per panel.
                        state != null -> state in setOf("2", "3", "5", "7")
                        else -> hasPositiveIndicator(cmd, json)
                    }
                }
                else -> {
                    val flag = presentString(json, "flag")
                    hasPositiveIndicator(cmd, json) ||
                        (cmd in FLAG_ONE_SUCCESS && flag == "1") ||
                        (cmd in FLAG_ZERO_SUCCESS && flag == "0")
                }
            }
        }

        /**
         * Panel success conditions vary per page (PANEL-API-MAP.md):
         * `success` bool/1/"1", `flag`, `errorCode=="0"`, `sendInfo=="0"`,
         * `message` "0"/"success"/"" and a few unchecked pages.
         * Any explicit failure indicator fails, even beside a success one.
         * For plain data GETs an unrelated `message` value is not a failure.
         * [request] is the payload that was sent, needed where one cmd
         * has two operations with different criteria (228 scan vs
         * select, 290 VLAN bridge vs normal mode).
         */
        fun successCheck(
            cmd: Int,
            json: JSONObject,
            isPost: Boolean = false,
            request: JSONObject? = null
        ): Boolean {
            if (isSessionExpired(json)) return false
            if (json.optString("login_fail") == "fail" ||
                json.optString("login_fail2") == "fail"
            ) return false

            // 245 REMOTE_PACKET_CAPTURE: the panel judges the POST by
            // `saveFail` alone — but an explicit error indicator
            // (success:false, a non-zero errorCode/sendInfo/
            // isSuccess, an error/numeric message) is a failure
            // even when saveFail is absent; only then does the
            // saveFail-only rule apply.
            if (cmd == 245 && isPost) {
                if (present(json, "success") &&
                    truthy(json.opt("success")) == false
                ) return false
                if (listOf("errorCode", "sendInfo", "isSuccess").any {
                        presentString(json, it)?.let { v -> v != "0" } == true
                    }
                ) return false
                val msg245 = presentString(json, "message")
                if (msg245 != null && msg245 !in setOf("", "0", "success") &&
                    (isErrorMessage(msg245) ||
                        (msg245.toIntOrNull()?.let { it != 0 } == true))
                ) return false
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
            if (truthy(json.opt("saveFail")) == true) return false
            // 315 NETWORK_TOPOLOPY (MESH map): panel message "0"=ok,
            // "1"=normalError (MESH off), anything else=noSupport.
            // All are a normal off/unsupported state the card renders
            // neutrally, never a read error (real modem 2026-12-27).
            if (cmd == 315 && !isPost) return true
            // On POSTs a non-success message is an error code / refusal
            // ("function close", 101..113, ...), never payload. The
            // panel's unchecked pages still fail on an explicit
            // error string / numeric code; only an absent/empty/
            // benign message may succeed unchecked there.
            if (isPost && message != null &&
                message !in setOf("", "0", "success") &&
                (cmd !in UNCHECKED_POST || isErrorMessage(message) ||
                    (message.toIntOrNull()?.let { it != 0 } == true))
            ) return false
            // On GETs a payload `message` (e.g. "LTE", a USSD reply) is
            // data, but an error string is a failure, not data. A
            // numeric non-zero message is an error code on GETs too:
            // a rule-list load answering {"message":"500"} without
            // datas must fail, not read as an empty list.
            if (!isPost && isErrorMessage(message)) return false
            if (!isPost && cmd != 350) {
                // cmd 350 USSD poll: message "506"/"507" is the
                // operator status the caller renders specifically,
                // not a generic read failure.
                val numeric = message?.toIntOrNull()
                if (numeric != null && numeric != 0) return false
            }

            // 228 SCCAN_PLMN has two POST operations with different
            // panel criteria (PANEL-API-MAP): scan (sccan_plmn:"1")
            // succeeds on a truthy sccan_plmn_list, select/register
            // (plmn_select_cmd:"4") succeeds on message=="0" and
            // returns no list requirement. The sent payload decides.
            if (cmd == 228 && isPost) {
                val list = json.optString("sccan_plmn_list")
                return when {
                    request != null && present(request, "plmn_select_cmd") ->
                        message == "0"
                    request != null && present(request, "sccan_plmn") ->
                        list.isNotEmpty()
                    // Operation unknown (no request recorded): either
                    // panel criterion counts; {} still fails.
                    else -> message == "0" || list.isNotEmpty()
                }
            }
            // 290 MUTIL_VLAN_CONFIG is mode-dependent (PANEL-API-MAP):
            // bridge mode (networkMode 7, sent with isRebootFlag:1)
            // is judged by truthy `success`, other modes by
            // flag=="0". With no request recorded the mode is
            // unknown, so either criterion counts — but only on this
            // strict base (error indicators already failed above).
            if (cmd == 290 && isPost) {
                val successTruthy = present(json, "success") &&
                    truthy(json.opt("success")) == true
                return when {
                    request == null -> successTruthy || flag == "0"
                    truthy(request.opt("isRebootFlag")) == true ->
                        successTruthy
                    else -> flag == "0"
                }
            }

            if (cmd in FLAG_ONE_SUCCESS && flag != null && flag != "1") {
                return false
            }
            // 272 VPN: panel fails only on flag=="0" (vpn.js).
            if (cmd == 272 && isPost && flag == "0") return false
            // 115's flag=="0" rule is the lease *save* judgement and
            // 290's is the VLAN save judgement (handled above); a GET
            // load carrying some other flag must not fail.
            if (cmd in FLAG_ZERO_SUCCESS && flag != null && flag != "0" &&
                (cmd !in setOf(115, 290) || isPost)
            ) {
                return false
            }
            if (cmd == 244 && json.optString("random_ping").isEmpty()) return false
            // Known-criteria commands must actually carry their field.
            if (cmd in MESSAGE_ZERO_GET && message != "0") return false
            if (cmd == 270 && isPost && json.optString("flag").isEmpty()) return false
            // Flag-judged POST pages must actually carry their flag;
            // a missing flag is not an automatic success (an explicit
            // success field still counts).
            if (isPost && (cmd in FLAG_ONE_SUCCESS || cmd in FLAG_ZERO_SUCCESS) &&
                flag == null &&
                !(present(json, "success") &&
                    truthy(json.opt("success")) == true) &&
                // 251/458: panel shows "" message as success when
                // no flag comes back.
                !(cmd in EMPTY_MESSAGE_SUCCESS && message == "")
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
            if (cmd == 272 && isPost && flag == "1") return true
            if (cmd == 270 && isPost) return true // flag text verified above
            if (cmd == 244) return true // random_ping verified above
            if (message != null && message in setOf("0", "success")) return true
            if (message == "" && cmd in EMPTY_MESSAGE_SUCCESS) return true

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
            "psk", "secret", "community", "mobilnumber", "email", "preshare",
            "user", "cell", "enodeb", "ecgi", "ncgi", "plmn", "tac", "lac",
            "identifier", "subscriber", "account", "eid", "meid", "esn",
            "uuid", "guid", "barcode"
        )

        private fun isSensitiveKey(key: String): Boolean {
            val lower = key.lowercase()
            return SENSITIVE_KEYS.any { lower.contains(it) } ||
                // loginName / login_name and any name-bearing key
                // (name, deviceName, operator_name, name_5g, ...):
                // personal/device/operator names never belong in a
                // diagnostic report.
                lower.contains("login") ||
                lower == "name" || lower.endsWith("name") ||
                lower.startsWith("name_") || lower.startsWith("name-") ||
                // loginPsw / wifiPsw / pswd and friends.
                lower.contains("psw") ||
                // authPass / privPass / wifiPass (camelCase suffix),
                // a bare "pass", or a snake_case *_pass suffix. A plain
                // substring check would also mask unrelated keys such
                // as "bypass", "passThrough" or "passage".
                key.endsWith("Pass") || lower == "pass" ||
                lower.endsWith("_pass") || lower.endsWith("-pass") ||
                lower == "key" || lower.endsWith("_key") ||
                // presharedKey / wifiKey / any camelCase *Key secret.
                key.endsWith("Key") || lower.contains("preshared") ||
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
            """(?i)\b(password|passwd|pwd|psw|pass|token|secret|key|""" +
                """loginName|username)=[^&\s]+"""
        )
        // sessionId also appears as a Cookie pair, where ';' ends the
        // value and the following pairs must stay readable.
        private val SESSION_IN_TEXT = Regex(
            """(?i)\b(sessionId|session_id|session)=[^&\s;]+"""
        )
        private val EMAIL_IN_TEXT = Regex(
            """[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}"""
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
            out = SESSION_IN_TEXT.replace(out) { "${it.groupValues[1]}=***" }
            out = EMAIL_IN_TEXT.replace(out, "***@***")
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
