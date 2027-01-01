package com.storiq.app.data

import android.content.Context

/**
 * An optional 4-digit PIN for StorIQ's Wi-Fi links (send, receive, open on a laptop). The QR code
 * carries the PIN, so scanning it in person just works; a link that was copied, sent or typed
 * asks for the PIN shown on your screen. A new PIN is made every time a link starts.
 */
object LinkPin {
  private const val PREFS = "storiq_linkpin"
  private const val COOKIE = "sq_pin"

  fun isOn(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)
  fun setOn(context: Context, on: Boolean) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()

  /** A fresh PIN when PINs are on, else "". */
  fun newPin(context: Context): String = if (isOn(context)) "%04d".format(java.security.SecureRandom().nextInt(10_000)) else ""

  /** The address the QR code shows: the link plus the PIN. */
  fun qrUrl(url: String, pin: String) = if (pin.isEmpty()) url else "$url&pin=$pin"

  internal fun cookiePin(cookieHeader: String?): String? =
    cookieHeader?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$COOKIE=") }?.substringAfter('=')

  /**
   * Null when the request may go on; otherwise the answer to send: (status, type, body).
   * [key] is the link's secret (already checked).
   */
  internal fun gate(path: String, query: Map<String, String>, headers: Map<String, String>, key: String, pin: String): Triple<String, String, String>? {
    if (pin.isEmpty() || cookiePin(headers["cookie"]) == pin) return null
    if (query["pin"] == pin) {
      // From the QR code: remember the PIN in this browser and open the link without it.
      return if (path == "/") Triple("200 OK", "text/html; charset=utf-8", rememberPage(key, pin)) else null
    }
    return if (path == "/") Triple("200 OK", "text/html; charset=utf-8", askPage(key))
    else Triple("401 Unauthorized", "text/plain", "Enter the PIN first.")
  }

  private fun rememberPage(key: String, pin: String) = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body><script>document.cookie='$COOKIE=$pin;path=/;SameSite=Strict';location.replace('/?k=$key')</script></body></html>"""

  private fun askPage(key: String) = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>PIN</title><style>body{font-family:system-ui,sans-serif;background:#111;color:#eee;display:flex;align-items:center;justify-content:center;min-height:90vh;margin:0}
.b{text-align:center;padding:24px}input{font-size:28px;letter-spacing:10px;width:150px;text-align:center;padding:8px;border-radius:10px;border:1px solid #444;background:#1d1d1d;color:#fff}
button{margin-top:14px;font-size:16px;padding:10px 24px;border:0;border-radius:10px;background:#3a7bd5;color:#fff}p{color:#aaa;font-size:14px}</style></head>
<body><div class="b"><h2>Enter the PIN</h2><p>It's shown on the phone that made this link.</p>
<input id="p" inputmode="numeric" maxlength="4" autofocus><br><button id="go">Open</button><p id="e"></p></div>
<script>const go=()=>{const v=document.getElementById('p').value.trim();if(!/^\d{4}$/.test(v)){document.getElementById('e').textContent='Four numbers';return}
document.cookie='$COOKIE='+v+';path=/;SameSite=Strict';location.replace('/?k=$key')};document.getElementById('go').onclick=go;
document.getElementById('p').onkeyup=e=>{if(e.key==='Enter')go()}</script></body></html>"""
}
