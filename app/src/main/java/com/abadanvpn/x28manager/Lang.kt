package com.abadanvpn.x28manager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** App language. Persian is the source language; English via [EN]. */
object Lang {
    var en by mutableStateOf(false)
}

fun tr(fa: String): String = if (Lang.en) EN[fa] ?: EN_EXTRA[fa] ?: fa else fa

private val EN_REVERSE: Map<String, String> by lazy {
    val out = mutableMapOf<String, String>()
    // First (shortest-context) mapping wins on duplicate English text.
    for ((fa, en) in EN) out.putIfAbsent(en, fa)
    for ((fa, en) in EN_EXTRA) out.putIfAbsent(en, fa)
    out
}

/**
 * Re-localize a stored status message after a FA/EN switch. Exact
 * dictionary strings translate in both directions. Formatted
 * statuses (a dictionary template with %s/%d placeholders plus
 * substituted values) are matched against the templates and
 * re-rendered in the other language with the same values, longest
 * template first so a specific template wins over a generic one.
 * Anything unmatched (modem-supplied text) is shown as-is.
 */
fun trStatus(message: String): String = localizeStatus(message, Lang.en)

internal fun localizeStatus(message: String, en: Boolean): String {
    val exact = if (en) EN[message] ?: EN_EXTRA[message]
    else EN_REVERSE[message]
    if (exact != null) return exact
    val templates = if (en) FA_TEMPLATES else EN_TEMPLATES
    for ((regex, target) in templates) {
        val match = regex.matchEntire(message) ?: continue
        var rendered = target
        for (group in match.groupValues.drop(1)) {
            rendered = rendered.replaceFirst(
                Regex("%[sd]"), Regex.escapeReplacement(group)
            )
        }
        return rendered
    }
    return message
}

private fun templateRegex(template: String): Regex? {
    if (!template.contains('%')) return null
    val parts = template.split(Regex("%[sd]"))
    if (parts.size < 2) return null
    // A placeholder at either end would match almost anything.
    if (parts.first().isEmpty() && parts.last().isEmpty()) return null
    val pattern = parts.joinToString("(.+?)") { Regex.escape(it) }
    return Regex(pattern, RegexOption.DOT_MATCHES_ALL)
}

private val FA_TEMPLATES: List<Pair<Regex, String>> by lazy {
    (EN.entries + EN_EXTRA.entries)
        .sortedByDescending { it.key.length }
        .mapNotNull { (fa, en) -> templateRegex(fa)?.let { it to en } }
}

private val EN_TEMPLATES: List<Pair<Regex, String>> by lazy {
    (EN.entries + EN_EXTRA.entries)
        .sortedByDescending { it.value.length }
        .mapNotNull { (fa, en) -> templateRegex(en)?.let { it to fa } }
}

private val EN: Map<String, String> = mapOf(
    " • پیش‌فرض" to " • default",
    "APN اشتباه یعنی قطع اینترنت؛ APN فعلی ایرانسل تو mtnirancell است. " to
        "A wrong APN means no internet; your current Irancell APN is mtnirancell. ",
    "APN اینترنت سیم‌کارت" to "SIM internet APN",
    "APN پیش‌فرض و ویرایش‌ها روی مودم اعمال می‌شود و اتصال " to
        "The default APN and edits are applied on the modem and the connection ",
    "DMZ اعمال شد." to "DMZ applied.",
    "DMZ روشن باشد" to "DMZ enabled",
    "DMZ همه‌ی ترافیک ورودی را به یک دستگاه می‌فرستد؛ با CGNAT " to
        "DMZ sends all incoming traffic to one device; with Irancell CGNAT ",
    "DNS اصلی" to "Primary DNS",
    "DNS دوم" to "Secondary DNS",
    "IP اینترنت (WAN)" to "Internet IP (WAN)",
    "IP ثابت، مثل 192.168.70.50" to "Fixed IP, e.g. 192.168.70.50",
    "IP دستگاه DMZ، مثل IP ثابت PS5" to "DMZ device IP, e.g. the PS5 fixed IP",
    "IP دستگاه داخلی" to "Internal device IP",
    "IP دستگاه" to "Device IP",
    "IP مبدأ یا بازه، مثل 192.168.70.50-192.168.70.60" to
        "Source IP or range, e.g. 192.168.70.50-192.168.70.60",
    "IP مقصد (اختیاری)" to "Destination IP (optional)",
    "MTU (۵۷۶ تا ۱۵۰۰)" to "MTU (576 to 1500)",
    "MTU و نوع IP و NAT روی مودم اعمال می‌شود." to
        "MTU, IP type and NAT are applied on the modem.",
    "NAT روی APN" to "NAT on APN",
    "NAT روی VPN" to "NAT over VPN",
    "PCI شبکه 5G" to "5G PCI",
    "PCIهای 4G با کاما، مثل 123,456" to "4G PCIs, comma separated, e.g. 123,456",
    "PCIهای 5G با کاما" to "5G PCIs, comma separated",
    "RSRP شبکه 5G (dBm)" to "5G RSRP (dBm)",
    "RSRQ شبکه 5G (dB)" to "5G RSRQ (dB)",
    "RSSI شبکه 5G (dBm)" to "5G RSSI (dBm)",
    "SINR شبکه 5G (dB)" to "5G SINR (dB)",
    "UPnP اعمال شد." to "UPnP applied.",
    "UPnP به دستگاه‌ها اجازه می‌دهد خودشان پورت باز کنند؛ برای بازی " to
        "UPnP lets devices open ports themselves; useful for gaming, ",
    "UPnP روشن باشد" to "UPnP enabled",
    "VPN اعمال شد." to "VPN applied.",
    "VPN روشن باشد" to "VPN enabled",
    "VPN روی مودم (L2TP/PPTP)" to "Modem VPN (L2TP/PPTP)",
    "VPN مودم" to "Modem VPN",
    "VPN و سیستم" to "VPN & System",
    "آدرس IP" to "IP address",
    "آدرس خود مودم (LAN)" to "Modem address (LAN)",
    "آدرس خود مودم را در این نسخه عوض نمی‌کنیم تا دسترسی به پنل قطع نشود. " to
        "The modem's own address is not changed in this version, so panel access stays. ",
    "آدرس سرور VPN" to "VPN server address",
    "آدرس پنل مودم" to "Modem panel address",
    "آدرس، نام کاربری و رمز را کامل کن" to "Fill in address, username and password",
    "اتصال IP و مک" to "IP-MAC binding",
    "اتصال اینترنت خانه ممکن است چند لحظه قطع شود." to
        "Home internet may drop for a few moments.",
    "اتصال اینترنت سیم‌کارت برقرار می‌شود." to "The SIM internet connection is re-established.",
    "اتصال دوباره همان IP را می‌گیرد." to "reconnects it gets the same IP.",
    "اجرا" to "Run",
    "ادامه" to "Continue",
    "ارسال USSD ناموفق بود" to "Sending USSD failed",
    "ارسال شد؛ منتظر پاسخ اپراتور…" to "Sent; waiting for the operator…",
    "ارسال پاسخ" to "Send reply",
    "ارسال پیامک ناموفق بود" to "Sending SMS failed",
    "ارسال پیامک" to "Send SMS",
    "ارسال گزارش" to "Send report",
    "ارسال‌شده‌ها" to "Sent",
    "اسکن دکل‌ها" to "Tower scan",
    "اسکن دکل‌های اطراف" to "Scan nearby towers",
    "اسکن ناموفق بود" to "Scan failed",
    "اشتراک‌گذاری" to "Share",
    "اطلاعات WAN" to "WAN info",
    "اطلاعات دستگاه" to "Device info",
    "اطلاعات شبکه" to "Network info",
    "اطلاعات" to "Info",
    "اعمال DMZ" to "Apply DMZ",
    "اعمال DMZ؟" to "Apply DMZ?",
    "اعمال UPnP" to "Apply UPnP",
    "اعمال UPnP؟" to "Apply UPnP?",
    "اعمال VPN" to "Apply VPN",
    "اعمال تنظیمات DHCP؟" to "Apply DHCP settings?",
    "اعمال تنظیمات VPN؟" to "Apply VPN settings?",
    "اعمال تنظیمات فایروال؟" to "Apply firewall settings?",
    "اعمال تنظیمات وای‌فای؟" to "Apply Wi-Fi settings?",
    "اعمال حالت شبکه" to "Apply network mode",
    "اعمال فیلتر" to "Apply filter",
    "اعمال قانون‌ها" to "Apply rules",
    "اعمال قانون‌های پورت‌فوروارد؟" to "Apply port-forward rules?",
    "اعمال قفل PCI" to "Apply PCI lock",
    "اعمال قفل PCI؟" to "Apply PCI lock?",
    "اعمال قفل باند" to "Apply band lock",
    "اعمال قفل باند؟" to "Apply band lock?",
    "اعمال ناموفق بود" to "Apply failed",
    "اعمال کن" to "Apply",
    "افزودن APN" to "Add APN",
    "افزودن رزرو" to "Add reservation",
    "افزودن قانون" to "Add rule",
    "انصراف" to "Cancel",
    "اپراتور" to "Operator",
    "اگر داشبورد خالی است، از تب «تشخیص» گزارش را بفرست تا دقیق درستش کنم." to
        "If the dashboard is empty, send the report from the Diagnostics tab so I can fix it precisely.",
    "ایرانسل اثرش روی NAT تایپ محدود است." to "its effect on NAT type is limited.",
    "این VPN قدیمی L2TP/PPTP است و بیشتر سرویس‌های امروزی پشتیبانی‌اش " to
        "This is legacy L2TP/PPTP VPN and most modern services do not support it; ",
    "این باند با باند دیگر هم‌نام است (حالت یکپارچه مودم)." to
        "This band shares the name with the other band (modem unified mode).",
    "این کار برگشت ندارد. فایل پشتیبان را گرفته‌ای؟" to
        "This cannot be undone. Have you taken a backup file?",
    "این گزارش برای درست‌کردن فازهای بعدی اپ است. IMEI، مک‌آدرس، " to
        "This report helps fix the next app phases. IMEI, MAC address, ",
    "اینترنت سیم‌کارت" to "SIM internet",
    "اینترنت ممکن است چند لحظه قطع و وصل شود." to "Internet may drop and reconnect briefly.",
    "اینترنت همه‌ی دستگاه‌های خانه قطع می‌شود." to "Internet for all home devices will stop.",
    "با ذخیره، دستگاه‌های وصل به این باند ممکن است قطع شوند و " to
        "On save, devices on this band may disconnect and ",
    "بازگشت به تنظیمات کارخانه" to "Factory reset",
    "باند" to "Band",
    "باید با نام/رمز جدید دوباره وصل شوند. گوشی خودت هم اگر روی " to
        "must reconnect with the new name/password. Your phone too, if it is on ",
    "بخش‌هایی که پاسخ ندادند" to "Sections that did not respond",
    "بدون احراز هویت" to "No authentication",
    "برای سیم‌کارت ایرانسل تو که TD-LTE است، «فقط 4G» یا «فقط 4G TDD» " to
        "For your Irancell TD-LTE SIM, \"4G only\" or \"4G TDD only\" ",
    "بعد از بالا آمدن، دوباره در اپ وارد شو." to "After it boots, log in to the app again.",
    "بعد از تغییر رمز، از اپ خارج می‌شوی و باید با رمز جدید وارد شوی. " to
        "After changing the password you are logged out and must sign in with the new one. ",
    "بله، ریست کن" to "Yes, reset",
    "به‌تنهایی NAT تایپ PS5 را عوض نمی‌کند؛ ولی برای شبکه‌ی داخلی " to
        "alone will not change the PS5 NAT type; but it is useful on the home network ",
    "به‌روزرسانی خودکار" to "Auto refresh",
    "تأیید نهایی ریست کارخانه‌ای" to "Final factory-reset confirmation",
    "تازه‌سازی" to "Refresh",
    "تشخیص" to "Diagnostics",
    "تغییر حالت شبکه؟" to "Change network mode?",
    "تغییر دیتا ناموفق بود" to "Changing data failed",
    "تغییر رمز ناموفق بود" to "Changing password failed",
    "تغییر رمز پنل مودم" to "Change modem panel password",
    "تغییر رمز پنل؟" to "Change panel password?",
    "تغییر رمز" to "Change password",
    "تغییر ناموفق بود" to "Change failed",
    "تنظیم DMZ روی مودم اعمال می‌شود." to "The DMZ setting is applied on the modem.",
    "تنظیم UPnP روی مودم اعمال می‌شود." to "The UPnP setting is applied on the modem.",
    "تنظیمات APN (MTU و نوع IP)" to "APN settings (MTU and IP type)",
    "تنظیمات APN ذخیره شد." to "APN settings saved.",
    "تنظیمات APN" to "APN settings",
    "تنظیمات DHCP ذخیره شد." to "DHCP settings saved.",
    "تنظیمات DHCP" to "DHCP settings",
    "توضیح" to "Note",
    "تکرار رمز جدید" to "Repeat new password",
    "ثبت در لیست" to "Save to list",
    "جای امنی نگهش دار و برای کسی نفرست. برگرداندن فایل (Restore) " to
        "Keep it somewhere safe and do not send it to anyone. Restoring the file ",
    "جلسه USSD بسته شد." to "USSD session closed.",
    "حالت شبکه (4G/5G)" to "Network mode (4G/5G)",
    "حالت شبکه اعمال شد." to "Network mode applied.",
    "حالت شبکه" to "Network mode",
    "حالت پرواز" to "Flight mode",
    "حداکثر سرعت (کیلوبیت بر ثانیه)" to "Max speed (kbps)",
    "حذف ناموفق بود" to "Delete failed",
    "حذف پیامک" to "Delete SMS",
    "حذف پیامک؟" to "Delete SMS?",
    "حذف کن" to "Delete",
    "حذف" to "Delete",
    "خاموش" to "Off",
    "خاموش‌کردن DHCP یعنی دستگاه‌های خانه دیگر IP خودکار نمی‌گیرند." to
        "Turning DHCP off means home devices no longer get an IP automatically.",
    "خاموش‌کردن دیتا اینترنت همه‌ی دستگاه‌های خانه را قطع می‌کند؛ " to
        "Turning data off cuts internet for all home devices; ",
    "خاموش‌کردن دیتا؟" to "Turn data off?",
    "خانه و DHCP" to "Home & DHCP",
    "خروج" to "Log out",
    "خروجی تنظیمات" to "Config export",
    "خطا" to "Error",
    "خطای USSD از طرف اپراتور." to "USSD error from the operator.",
    "خواندن APN ناموفق بود" to "Reading APN failed",
    "خواندن DHCP ناموفق بود" to "Reading DHCP failed",
    "خواندن DMZ ناموفق بود" to "Reading DMZ failed",
    "خواندن UPnP ناموفق بود" to "Reading UPnP failed",
    "خواندن VPN ناموفق بود" to "Reading VPN failed",
    "خواندن تنظیمات وای‌فای ناموفق بود" to "Reading Wi-Fi settings failed",
    "خواندن حالت شبکه ناموفق بود" to "Reading network mode failed",
    "خواندن رزروها ناموفق بود" to "Reading reservations failed",
    "خواندن فایروال ناموفق بود" to "Reading firewall failed",
    "خواندن قفل PCI ناموفق بود" to "Reading PCI lock failed",
    "خواندن قفل باند ناموفق بود" to "Reading band lock failed",
    "خواندن پورت‌فوروارد ناموفق بود" to "Reading port forwarding failed",
    "خواندن پیامک‌ها ناموفق بود" to "Reading SMS failed",
    "خواندن کنترل والدین ناموفق بود" to "Reading parental control failed",
    "خوانده شد" to "Read",
    "خوانده‌شده" to "Read",
    "داخل بازه‌ی DHCP و غیر از آدرس خود مودم باشد." to
        "inside the DHCP range and different from the modem's own address.",
    "داشبورد ببین و همان را انتخاب کن." to "check the dashboard and select that one.",
    "داشبورد" to "Dashboard",
    "دامنه، مثل example.com" to "Domain, e.g. example.com",
    "دامنه‌های این لیست برای دستگاه‌های خانه مسدود می‌شوند." to
        "Domains in this list are blocked for home devices.",
    "در این بازه‌ی زمانی اینترنت آن دستگاه قطع می‌شود." to
        "That device's internet is cut during this time window.",
    "در حال خواندن از مودم…" to "Reading from the modem…",
    "در حال دریافت…" to "Receiving…",
    "در پاسخ مودم این مقادیر نبود." to "These values were not in the modem response.",
    "دسترسی به خود مودم از وای‌فای سر جایش می‌ماند." to
        "Access to the modem itself over Wi-Fi stays.",
    "دستگاه با این مک‌آدرس از اینترنت محروم می‌شود؛ مک گوشی خودت را وارد نکن." to
        "The device with this MAC loses internet; do not enter your own phone's MAC.",
    "دستگاه‌ها" to "Devices",
    "دستگاه‌های DHCP" to "DHCP devices",
    "دستگاه‌های خانه ممکن است IP جدید بگیرند و چند لحظه از شبکه بیفتند." to
        "Home devices may get new IPs and drop off the network briefly.",
    "دکل‌های دیده‌شده (4G):" to "Towers seen (4G):",
    "دیتا خاموش شد." to "Data turned off.",
    "دیتا روشن شد." to "Data turned on.",
    "دیتای موبایل روشن باشد" to "Mobile data enabled",
    "دیتای موبایل" to "Mobile data",
    "ذخیره شد؛ در حال خواندن دوباره از مودم…" to "Saved; reading back from the modem…",
    "ذخیره فایل تنظیمات" to "Save config file",
    "ذخیره ناموفق بود" to "Save failed",
    "ذخیره‌ی APN ناموفق بود" to "Saving APN failed",
    "ذخیره‌ی تنظیمات APN" to "Save APN settings",
    "ذخیره‌ی تنظیمات APN؟" to "Save APN settings?",
    "ذخیره‌ی تنظیمات DHCP" to "Save DHCP settings",
    "ذخیره‌ی رزرو ناموفق بود" to "Saving reservation failed",
    "ذخیره‌ی رزروها" to "Save reservations",
    "ذخیره‌ی رزروهای IP؟" to "Save IP reservations?",
    "ذخیره‌ی فایروال" to "Save firewall",
    "ذخیره‌ی لیست APN" to "Save APN list",
    "ذخیره‌ی لیست APN؟" to "Save APN list?",
    "رابط اتصال" to "Interface",
    "رزرو IP ثابت (مثلاً برای PS5)" to "Fixed IP reservation (e.g. for PS5)",
    "رزرو IP" to "IP reservation",
    "رزروها ذخیره شد؛ چند ثانیه طول می‌کشد تا مودم اعمال کند." to
        "Reservations saved; the modem needs a few seconds to apply them.",
    "رزروها روی مودم اعمال می‌شود؛ دستگاه موردنظر بعد از " to
        "Reservations are applied on the modem; the device, after it ",
    "رزروی ثبت نشده است." to "No reservation saved.",
    "رمز APN" to "APN password",
    "رمز VPN" to "VPN password",
    "رمز admin عوض می‌شود و نشست فعلی بسته می‌شود." to
        "The admin password changes and the current session closes.",
    "رمز جدید با رمز فعلی یکی است" to "New password equals the current one",
    "رمز جدید را جایی یادداشت کن؛ بازیابی‌اش فقط با ریست کارخانه‌ای است." to
        "Write the new password down; recovery is only via factory reset.",
    "رمز جدید و تکرارش یکی نیست" to "New password and its repeat do not match",
    "رمز جدید" to "New password",
    "رمز را روی همین گوشی ذخیره کن (رمزنگاری‌شده)" to
        "Save the password on this phone (encrypted)",
    "رمز را عوض کن" to "Change it",
    "رمز فعلی اشتباه است" to "Current password is wrong",
    "رمز فعلی و جدید را کامل کن" to "Fill in current and new password",
    "رمز فعلی" to "Current password",
    "رمز فقط به خود مودم فرستاده می‌شود و از گوشی خارج نمی‌شود." to
        "The password is sent only to the modem itself and never leaves the phone.",
    "رمز نباید با نام کاربری یکی باشد" to "Password must differ from the username",
    "رمز و شناسه نشست داخلش پنهان شده‌اند." to "password and session ID are hidden in it.",
    "رمز وای‌فای" to "Wi-Fi password",
    "رمز پنل به حالت اول برمی‌گردد و مودم ری‌استارت می‌شود. " to
        "panel password returns to default and the modem restarts. ",
    "رمز پنل" to "Panel password",
    "روزها با کاما (۰=یکشنبه تا ۶=شنبه)" to "Days, comma separated (0=Sun to 6=Sat)",
    "روشن" to "On",
    "روشن‌کردن دیتا؟" to "Turn data on?",
    "ریست کارخانه‌ای مودم" to "Factory reset the modem",
    "ریست کارخانه‌ای" to "Factory reset",
    "ری‌استارت مودم حدود دو دقیقه طول می‌کشد و اینترنت خانه در این مدت قطع است." to
        "Modem restart takes about two minutes and home internet is down meanwhile.",
    "ری‌استارت مودم" to "Restart modem",
    "ری‌استارت مودم؟" to "Restart the modem?",
    "ری‌استارت کن" to "Restart",
    "ری‌استارت" to "Restart",
    "زیاد" to "High",
    "سایت‌های ممنوع برای دستگاه" to "Blocked sites per device",
    "سرور DHCP روشن باشد" to "DHCP server enabled",
    "سرور DHCP و شبکه خانه" to "DHCP server & home network",
    "سطح سیگنال" to "Signal level",
    "سوپرادمین" to "Super admin",
    "سیستم" to "System",
    "شبکه موبایل" to "Mobile network",
    "شبکه و سیستم" to "Network & System",
    "شروع بازه IP" to "IP range start",
    "شروع، مثل 22:00" to "Start, e.g. 22:00",
    "شماره و متن پیامک را کامل کن" to "Fill in the number and SMS text",
    "شماره گیرنده" to "Recipient number",
    "شود، اتصال هم ضعیف می‌ماند. PCI فعلی در داشبورد دیده می‌شود." to
        "weakens, the connection stays weak. Current PCI is on the dashboard.",
    "صفحه‌ی پنل بعد از این تغییر تازه‌سازی می‌شود و ممکن است " to
        "The panel page refreshes after this change and you may ",
    "صندوق ورودی" to "Inbox",
    "فایروال ذخیره شد." to "Firewall saved.",
    "فایروال روشن باشد" to "Firewall enabled",
    "فایروال مودم" to "Modem firewall",
    "فایروال" to "Firewall",
    "فایل تنظیمات ممکن است رمزهای وای‌فای و VPN را داخل خودش داشته باشد؛ " to
        "The config file may contain Wi-Fi and VPN passwords; ",
    "فایل گرفته شد ولی ذخیره‌اش روی گوشی ناموفق بود" to
        "File received but saving it on the phone failed",
    "فرکانس (EARFCN/ARFCN)" to "Frequency (EARFCN/ARFCN)",
    "فرکانس 5G" to "5G frequency",
    "فعلاً از پنل وب انجام می‌شود." to "is done from the web panel for now.",
    "فقط 2G" to "2G only",
    "فقط 3G" to "3G only",
    "فقط 4G FDD" to "4G FDD only",
    "فقط 4G TDD" to "4G TDD only",
    "فقط 4G" to "4G only",
    "فقط 5G NSA" to "5G NSA only",
    "فقط 5G SA" to "5G SA only",
    "فیلتر IP و پورت" to "IP & port filter",
    "فیلتر سایت (URL)" to "Site filter (URL)",
    "فیلتر مک‌آدرس" to "MAC filter",
    "فیلترها" to "Filters",
    "قانون فعال یعنی ترافیک منطبق مسدود می‌شود؛ مراقب باش IP خودت را نبندی." to
        "An active rule blocks matching traffic; be careful not to block your own IP.",
    "قانون پورت‌فوروارد" to "Port-forward rule",
    "قانونی ثبت نشده است." to "No rule saved.",
    "قانون‌ها اعمال شد." to "Rules applied.",
    "قانون‌ها روی مودم ذخیره و فیلتر دوباره اعمال می‌شود." to
        "Rules are saved on the modem and the filter is re-applied.",
    "قانون‌ها روی مودم ذخیره و فیلتر فایروال دوباره اعمال می‌شود." to
        "Rules are saved on the modem and the firewall filter is re-applied.",
    "قانون‌های پایین فقط وقتی این گزینه روشن است اعمال می‌شوند." to
        "The rules below apply only while this is on.",
    "قبل از تغییر، مقدار فعلی را یادداشت کن." to "Note the current value before changing.",
    "قبلش حتماً فایل پشتیبان بگیر." to "Take a backup file first.",
    "قطع" to "Disconnected",
    "قفل PCI اعمال شد." to "PCI lock applied.",
    "قفل PCI روشن باشد" to "PCI lock enabled",
    "قفل PCI مودم را به دکل‌های مشخصی محدود می‌کند؛ اگر آن دکل ضعیف " to
        "PCI lock limits the modem to specific towers; if that tower ",
    "قفل باند 4G" to "4G band lock",
    "قفل باند 5G" to "5G band lock",
    "قفل باند اعمال شد." to "Band lock applied.",
    "قفل باند فرکانسی" to "Band lock",
    "قفل باند" to "Band lock",
    "قفل دکل (PCI)" to "Tower lock (PCI)",
    "لازم باشد دوباره وارد اپ شوی." to "need to log in to the app again.",
    "لغو USSD" to "Cancel USSD",
    "لغو جلسه" to "Cancel session",
    "لیست APN خالی برگشت." to "The APN list came back empty.",
    "لیست APN ذخیره شد." to "APN list saved.",
    "لیست APN" to "APN list",
    "ماسک شبکه" to "Netmask",
    "ماژول" to "Module",
    "متصل" to "Connected",
    "متصل‌های وای‌فای ۲٫۴" to "Wi-Fi 2.4 clients",
    "متصل‌های وای‌فای ۵" to "Wi-Fi 5 clients",
    "متن پیامک" to "SMS text",
    "متوسط" to "Medium",
    "محدودیت زمانی" to "Time limit",
    "محدودیت سرعت دستگاه" to "Device speed limit",
    "مدت اتصال" to "Connection time",
    "مدت اجاره IP (ساعت)" to "IP lease time (hours)",
    "مدت اجاره IP" to "IP lease time",
    "مدت روشن بودن (ثانیه)" to "Uptime (seconds)",
    "مدت روشن بودن" to "Uptime",
    "مدل" to "Model",
    "مدیر مودم X28" to "X28 Modem Manager",
    "مسیر پیش‌فرض از VPN" to "Default route via VPN",
    "مطمئنی؟" to "Are you sure?",
    "معمولاً پایدارتر است؛ ولی اگر آنتن آن حالت ضعیف باشد اینترنت قطع می‌شود " to
        "is usually more stable; but if that mode's signal is weak, internet drops ",
    "مفید است ولی پشت CGNAT ایرانسل محدودیت خودش را دارد." to
        "but behind Irancell CGNAT it has its limits.",
    "مهلت پاسخ USSD تمام شد." to "USSD reply timed out.",
    "مودم X28 Pro" to "X28 Pro Modem",
    "مودم خاموش و روشن می‌شود و حدود دو دقیقه اینترنت قطع است. " to
        "The modem reboots and internet is down for about two minutes. ",
    "مودم در حال ری‌استارت است؛ حدود دو دقیقه صبر کن و دوباره وارد شو." to
        "The modem is restarting; wait about two minutes and log in again.",
    "مودم درخواست را رد کرد" to "The modem rejected the request",
    "مودم دوباره به شبکه وصل می‌شود و اینترنت چند لحظه قطع است." to
        "The modem reconnects to the network and internet drops briefly.",
    "مودم دوباره به شبکه وصل می‌شود." to "The modem reconnects to the network.",
    "مودم دوباره جست‌وجوی شبکه می‌کند و اینترنت چند لحظه قطع است." to
        "The modem searches the network again and internet drops briefly.",
    "مودم دوباره فرستاده می‌شود؛ تغییرش در فاز بعدی اضافه می‌شود." to
        "sent back to the modem; changing it comes in a later phase.",
    "مودم دیر جواب داد؛ اتصال وای‌فای را چک کن و دوباره تلاش کن." to
        "The modem answered late; check the Wi-Fi connection and retry.",
    "مودم می‌گوید وای‌فای آماده‌ی تغییر نیست؛ کمی صبر کن." to
        "The modem says Wi-Fi is not ready to change; wait a bit.",
    "مودم کد ورود موقت نداد؛ چند ثانیه صبر کن و دوباره تلاش کن" to
        "The modem gave no login challenge; wait a few seconds and retry",
    "مک‌آدرس PS5 را از تنظیمات شبکه‌ی خودش بردار. IP رزروشده باید " to
        "Take the PS5 MAC from its own network settings. The reserved IP must be ",
    "مک‌آدرس دستگاه" to "Device MAC",
    "مک‌آدرس" to "MAC address",
    "مک‌آدرس، مثل AA:BB:CC:DD:EE:FF" to "MAC address, e.g. AA:BB:CC:DD:EE:FF",
    "می‌شود؛ برگرداندنش از پنل وب ممکن است ولی از اپ، وقتی گوشی روی " to
        "; undoing it from the web panel is possible, and from the app while the phone is on ",
    "نام دستگاه" to "Device name",
    "نام شبکه (SSID)" to "Network name (SSID)",
    "نام شبکه دیده شود (Broadcast)" to "Broadcast SSID",
    "نام نمایشی" to "Display name",
    "نام وای‌فای" to "Wi-Fi name",
    "نام کاربری APN" to "APN username",
    "نام کاربری VPN" to "VPN username",
    "نام کاربری" to "Username",
    "نام" to "Name",
    "نامشخص" to "Unknown",
    "نسخه دستگاه" to "Device version",
    "نسخه فریمور" to "Firmware version",
    "نسخه ماژول" to "Module version",
    "نسخه واقعی فریمور" to "Real firmware version",
    "نسخه" to "Version",
    "نشست بسته شد؛ دوباره وارد شو." to "Session closed; log in again.",
    "نشست منقضی شده؛ دوباره وارد شو" to "Session expired; log in again",
    "نمایش" to "Show",
    "نمی‌کنند؛ اگر سرور اشتباه باشد اینترنت خانه قطع می‌شود تا VPN را خاموش کنی." to
        "if the server is wrong, home internet stays down until you turn the VPN off.",
    "نوع امنیت (WPA2/WPA3 و…) در این نسخه دست نمی‌خورد و همان مقدار فعلی " to
        "Security type (WPA2/WPA3…) is untouched in this version and the current value is ",
    "نوع سیم‌کارت" to "SIM type",
    "نوع شبکه" to "Network type",
    "هشدار: اگر باند اشتباه قفل شود، مودم آنتن نمی‌گیرد و اینترنت قطع " to
        "Warning: locking a wrong band leaves the modem with no signal and internet down",
    "همه (خودکار)" to "All (auto)",
    "همه‌ی تنظیمات مودم پاک می‌شود: وای‌فای، APN، رزروها، قفل باند و " to
        "All modem settings are erased: Wi-Fi, APN, reservations, band lock and ",
    "همه‌ی تنظیمات پاک می‌شود و اینترنت خانه تا تنظیم دوباره قطع است." to
        "All settings are erased and home internet is down until reconfigured.",
    "همین باند است قطع می‌شود." to "this band, it disconnects.",
    "هنوز داده‌ای از مودم نیامده است." to "No data from the modem yet.",
    "و باید از پنل برگردانی. اول حالت فعلی را یادداشت کن." to
        "and you must undo it from the panel. Note the current mode first.",
    "و وقتی IP عمومی داشته باشی کاربرد دارد." to "and when you have a public IP.",
    "والدین" to "Parental",
    "وای‌فای روشن باشد" to "Wi-Fi enabled",
    "وای‌فای مودم است، هنوز می‌شود قفل را برداشت. باند فعلی را از " to
        "the modem Wi-Fi, the lock can still be removed. Current band: ",
    "وای‌فای ۲٫۴ گیگاهرتز" to "Wi-Fi 2.4 GHz",
    "وای‌فای ۵ گیگاهرتز" to "Wi-Fi 5 GHz",
    "وای‌فای" to "Wi-Fi",
    "ورود به مودم" to "Log in to modem",
    "ورود ناموفق بود" to "Login failed",
    "ورود ناموفق بود؛ پاسخ مودم نشست معتبر نداد" to
        "Login failed; the modem response gave no valid session",
    "وضعیت اتصال VPN" to "VPN connection status",
    "وضعیت دستگاه" to "Device status",
    "وضعیت سیستم" to "System status",
    "وضعیت سیم‌کارت" to "SIM status",
    "وضعیت وای‌فای" to "Wi-Fi status",
    "ویرایش APN" to "Edit APN",
    "ویرایش" to "Edit",
    "پاسخ USSD" to "USSD reply",
    "پاسخ اپراتور:" to "Operator reply:",
    "پاسخ تو" to "Your reply",
    "پاسخ خالی است." to "The reply is empty.",
    "پاسخ" to "Reply",
    "پاسخی از اپراتور نیامد." to "No reply from the operator.",
    "پاسخی نیست." to "No reply.",
    "پایان بازه IP" to "IP range end",
    "پایان، مثل 07:00" to "End, e.g. 07:00",
    "پروتکل: TCP یا UDP یا All" to "Protocol: TCP, UDP or All",
    "پشتیبان‌گیری از تنظیمات مودم" to "Back up modem settings",
    "پنل بعد از چند خطا ورود را موقت قفل می‌کند." to
        "The panel temporarily locks login after several failures.",
    "پنل در capture قبلی جا مانده و ابزار گرفتنشان را هم آماده کرده‌ام." to
        "panel files were missed in the previous capture; the capture tool is ready.",
    "پنهان" to "Hide",
    "پورت بیرونی" to "External port",
    "پورت داخلی" to "Internal port",
    "پورت مبدأ (اختیاری)" to "Source port (optional)",
    "پورت مقصد (اختیاری)" to "Destination port (optional)",
    "پورت‌فوروارد" to "Port forwarding",
    "پورت‌فوروارد، DMZ و UPnP در نسخه بعدی می‌آید؛ فایل‌های آن بخش " to
        "Port forwarding, DMZ and UPnP come in the next version; those ",
    "پیام مودم" to "Modem message",
    "پیامک ارسال شد." to "SMS sent.",
    "پیامک حذف شد." to "SMS deleted.",
    "پیامک و USSD" to "SMS & USSD",
    "پیامکی نیست." to "No SMS.",
    "پیامک‌ها" to "SMS",
    "پیامک‌های سیم‌کارت مودم" to "Modem SIM SMS",
    "پیشرفته" to "Advanced",
    "کد USSD" to "USSD code",
    "کد USSD، مثل *555#" to "USSD code, e.g. *555#",
    "کد حالت شبکه فعلی" to "Current network mode code",
    "کد نوع امنیت فعلی" to "Current security type code",
    "کم" to "Low",
    "کنترل مودم ZLT X28 Pro از روی شبکه‌ی خانه" to
        "Control your ZLT X28 Pro modem from your home network",
    "کنترل والدین خاموش شد." to "Parental control turned off.",
    "کنترل والدین روشن باشد" to "Parental control enabled",
    "کنترل والدین روشن شد." to "Parental control turned on.",
    "کنترل والدین" to "Parental control",
    "کپی گزارش" to "Copy report",
    "کیفیت سیگنال" to "Signal quality",
    "گرفتن فایل تنظیمات از مودم ناموفق بود" to "Getting the config file from the modem failed",
    "گرفتن فایل پشتیبان تنظیمات" to "Get config backup file",
    "گزارش تشخیصی" to "Diagnostic report",
    "گوشی باید روی وای‌فای همین مودم باشد و VPN خاموش باشد. " to
        "The phone must be on this modem's Wi-Fi with VPN off. ",
    "یادآوری مهم: چون اینترنت تو پشت CGNAT ایرانسل است، پورت‌فوروارد " to
        "Important: because your internet is behind Irancell CGNAT, port forwarding ",
    "در حال خواندن…" to "Reading…",
    "زبان" to "Language",
    "مودم پاسخ خالی داد (HTTP %s)" to "The modem returned an empty response (HTTP %s)",
    "پاسخ مودم قابل خواندن نبود: %s" to "Unreadable modem response: %s",
    " (تلاش‌های ثبت‌شده: %s)" to " (recorded attempts: %s)",
    "نام کاربری یا رمز اشتباه است%s. چند بار پشت سر هم تلاش نکن؛ " to
        "Wrong username or password%s. Do not retry repeatedly; ",
    "ورود ناموفق: %s" to "Login failed: %s",
    "به مودم (%s) نرسیدم. گوشی باید روی وای‌فای همان مودم باشد و VPN خاموش باشد." to
        "Could not reach the modem (%s). The phone must be on that modem's Wi-Fi with VPN off.",
    "ذخیره‌ی %s" to "Save %s",
    "تنظیمات %s اعمال و تأیید شد." to "%s settings applied and verified.",
    "APN: %s • احراز هویت: %s" to "APN: %s • Auth: %s",
    "تعداد کل: %s" to "Total: %s",
    "پیامک %s از روی سیم‌کارت مودم حذف می‌شود." to
        "SMS %s will be deleted from the modem SIM.",
    "%s • سطح دسترسی: %s" to "%s • Access level: %s",
    " • به‌روزرسانی %s" to " • Updated %s",
    "سطح %s" to "%s level",
    "خواندن %s ناموفق بود" to "Reading %s failed",
    "اعمال قانون‌های %s؟" to "Apply %s rules?",
    "فایل تنظیمات گرفته شد (%s بایت) و آماده‌ی اشتراک است." to
        "Config file received (%s bytes) and ready to share.",
    " تا " to " to ",
    " • حداکثر " to " • max ",
)
