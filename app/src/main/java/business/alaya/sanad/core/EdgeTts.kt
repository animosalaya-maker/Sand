package business.alaya.sanad.core

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** أصوات مايكروسوفت المجانية (أماني السورية للعربي، أمل للتركي) */
object EdgeTts {
    private const val TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val VER = "1-130.0.2849.68"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0"

    const val AMANY = "Microsoft Server Speech Text to Speech Voice (ar-SY, AmanyNeural)"
    const val EMEL = "Microsoft Server Speech Text to Speech Voice (tr-TR, EmelNeural)"

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun gec(): String {
        var ticks = System.currentTimeMillis() / 1000 + 11644473600L
        ticks -= ticks % 300
        val s = (ticks * 10_000_000L).toString() + TOKEN
        return MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.US_ASCII))
            .joinToString("") { "%02X".format(it) }
    }

    private fun stamp(): String {
        val f = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date())
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    /** بيرجع ملف mp3، أو null إذا ما زبط (وقتها منستعمل صوت الجهاز) */
    suspend fun synth(text: String, voice: String): ByteArray? = withTimeoutOrNull(12000) {
        suspendCancellableCoroutine { cont ->
            val id = UUID.randomUUID().toString().replace("-", "")
            val url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
                "?TrustedClientToken=$TOKEN&Sec-MS-GEC=${gec()}&Sec-MS-GEC-Version=$VER&ConnectionId=$id"
            val req = Request.Builder().url(url)
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("User-Agent", UA)
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .build()
            val audio = ByteArrayOutputStream()
            var finished = false
            fun finish(r: ByteArray?) {
                if (finished) return
                finished = true
                if (cont.isActive) cont.resume(r)
            }
            val ws = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val ts = stamp()
                    webSocket.send(
                        "X-Timestamp:$ts\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"
                    )
                    webSocket.send(
                        "X-RequestId:$id\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${ts}Z\r\nPath:ssml\r\n\r\n" +
                            "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
                            "<voice name='$voice'><prosody pitch='+0Hz' rate='+5%' volume='+0%'>${esc(text)}</prosody></voice></speak>"
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("Path:turn.end")) {
                        webSocket.close(1000, null)
                        finish(audio.toByteArray().takeIf { it.isNotEmpty() })
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val b = bytes.toByteArray()
                    if (b.size < 2) return
                    val hl = ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)
                    if (2 + hl > b.size) return
                    val header = String(b, 2, hl, Charsets.US_ASCII)
                    if (header.contains("Path:audio")) audio.write(b, 2 + hl, b.size - 2 - hl)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Logbook.add("صوت أماني ما اشتغل: ${response?.code ?: t.message}")
                    finish(null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    finish(audio.toByteArray().takeIf { it.isNotEmpty() })
                }
            })
            cont.invokeOnCancellation { ws.cancel() }
        }
    }
}
