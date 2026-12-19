package com.abadanvpn.x28manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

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
            md5Hex(random.nextLong().toString() + System.currentTimeMillis())
    }
}

data class CmdResult(
    val cmd: Int,
    val title: String,
    val ok: Boolean,
    val json: JSONObject? = null,
    val error: String? = null
)

class ModemException(message: String) : Exception(message)

/**
 * Talks to the ZLT X28 Pro vendor panel exactly the way its own web UI does:
 * JSON POSTs with a numeric `cmd` to /cgi-bin/http.cgi on the home LAN.
 * Login flow (from the panel's login.js):
 *   1. cmd 232 GET_NEXT_LOGIN_TIME -> one-time challenge in `token`
 *   2. cmd 100 LOGIN with passwd = sha256(challenge + password)
 *   3. cmd 233 RESET_LOGIN_TIME -> rotating token required on POST commands
 */
class ModemClient(private val context: Context, val ip: String) {

    var language: String = "EN"
        private set
    var sessionId: String = ""
        private set
    var level: String = ""
        private set
    private var postToken: String = ""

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

    private fun rawPost(payload: JSONObject, refererPath: String): JSONObject {
        val url = URL("http://$ip/cgi-bin/http.cgi")
        val connection = (wifiNetwork()?.openConnection(url) ?: url.openConnection())
            as HttpURLConnection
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
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 X28Manager/0.1"
            )
            val body = payload.toString().toByteArray(Charsets.UTF_8)
            connection.setRequestProperty("Content-Length", body.size.toString())
            connection.outputStream.use { it.write(body) }

            val stream = if (connection.responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: connection.inputStream
            }
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                .use { it.readText() }.trim()
            if (text.isEmpty()) {
                throw ModemException(tr("مودم پاسخ خالی داد (HTTP %s)").format(connection.responseCode))
            }
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                throw ModemException(tr("پاسخ مودم قابل خواندن نبود: %s").format(text.take(120)))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun basePayload(cmd: Int, method: String): JSONObject {
        return JSONObject()
            .put("cmd", cmd)
            .put("method", method)
            .put("language", language)
            .put("sessionId", sessionId)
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
        refreshPostToken()
    }

    fun refreshPostToken() {
        try {
            val result = rawPost(basePayload(233, "GET"), "index.html")
            val token = result.optString("token")
            if (token.isNotEmpty()) postToken = token
        } catch (e: Exception) {
            // Read-only GET commands still work without the POST token.
        }
    }

    fun getCmd(cmd: Int, title: String, extra: JSONObject? = null): CmdResult {
        return try {
            val payload = basePayload(cmd, "GET")
            if (extra != null) {
                val keys = extra.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    payload.put(key, extra.get(key))
                }
            }
            val result = rawPost(payload, "index.html")
            val message = result.optString("message")
            if (message == "NO_AUTH" || message == "LOGIN_TIMEOUT") {
                CmdResult(cmd, title, ok = false, json = result, error = tr("نشست منقضی شده؛ دوباره وارد شو"))
            } else if (result.has("success") && !result.optBoolean("success", true) &&
                message.isNotEmpty()
            ) {
                CmdResult(cmd, title, ok = false, json = result, error = message)
            } else {
                CmdResult(cmd, title, ok = true, json = result)
            }
        } catch (e: Exception) {
            CmdResult(cmd, title, ok = false, error = friendlyError(e))
        }
    }

    /** For later phases: POST commands carry the rotating token, then it rotates again. */
    fun postCmd(cmd: Int, title: String, extra: JSONObject): CmdResult {
        return try {
            val payload = basePayload(cmd, "POST").put("token", postToken)
            val keys = extra.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                payload.put(key, extra.get(key))
            }
            val result = rawPost(payload, "index.html")
            refreshPostToken()
            val message = result.optString("message")
            val ok = message == "0" || message == "success" || message.isEmpty() ||
                result.optBoolean("success", false)
            CmdResult(
                cmd, title,
                ok = ok,
                json = result,
                error = if (ok) null else message.ifEmpty { tr("مودم درخواست را رد کرد") }
            )
        } catch (e: Exception) {
            CmdResult(cmd, title, ok = false, error = friendlyError(e))
        }
    }

    /**
     * Ask the modem to export its config (cmd 180), then download the file
     * the panel links to. Returns null on any failure.
     */
    fun downloadConfig(): ByteArray? {
        return try {
            getCmd(180, tr("خروجی تنظیمات"))
            val url = URL("http://$ip/cfg_export_config_file.conf")
            val connection = (wifiNetwork()?.openConnection(url) ?: url.openConnection())
                as HttpURLConnection
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = 8000
                connection.readTimeout = 15000
                connection.setRequestProperty("Referer", "http://$ip/index.html")
                connection.setRequestProperty("Cookie", "sessionId=$sessionId")
                if (connection.responseCode !in 200..299) return null
                connection.inputStream.use { it.readBytes() }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    fun logout() {
        try {
            rawPost(basePayload(101, "GET"), "index.html")
        } catch (e: Exception) {
            // Best effort only.
        }
        sessionId = ""
        postToken = ""
    }

    private fun friendlyError(e: Exception): String {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            msg.contains("failed to connect", true) ||
                msg.contains("Connection refused", true) ||
                msg.contains("Network is unreachable", true) ->
                tr("به مودم (%s) نرسیدم. گوشی باید روی وای‌فای همان مودم باشد و VPN خاموش باشد.").format(ip)
            msg.contains("timeout", true) || msg.contains("timed out", true) ->
                tr("مودم دیر جواب داد؛ اتصال وای‌فای را چک کن و دوباره تلاش کن.")
            else -> msg
        }
    }

    companion object {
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

        private val SENSITIVE_KEYS = listOf(
            "imei", "imsi", "iccid", "serial", "passwd", "password", "token",
            "session", "auth", "mac", "phone", "msisdn", "pin", "puk"
        )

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
                                SENSITIVE_KEYS.any { lower.contains(it) } -> "***"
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
                else -> value
            }
        }

        private fun maskIp(value: String): String {
            val parts = value.split(".")
            return if (parts.size == 4) "${parts[0]}.${parts[1]}.x.x" else value
        }
    }
}
