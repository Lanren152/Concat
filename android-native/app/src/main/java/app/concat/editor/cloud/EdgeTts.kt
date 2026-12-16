// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.cloud

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Microsoft's read-aloud voices, the ones Edge reads pages with: free, no
 * key, and far more natural than any model small enough to carry in the
 * APK. It is the same informal interface Edge itself uses - network is
 * required, and Microsoft may change or close it at any time.
 *
 * One line goes in, one mp3 comes back: a WebSocket message carries the
 * settings, another the SSML, and the answer arrives as binary frames
 * whose first two bytes give the length of a text header.
 */
object EdgeTts {
    data class Voice(val id: String, val label: String)

    val VOICES = listOf(
        Voice("zh-CN-XiaoxiaoNeural", "晓晓（女）"),
        Voice("zh-CN-XiaoyiNeural", "晓伊（女）"),
        Voice("zh-CN-YunxiNeural", "云希（男）"),
        Voice("zh-CN-YunjianNeural", "云健（男）"),
        Voice("zh-CN-YunyangNeural", "云扬（男）"),
        Voice("zh-CN-XiaohanNeural", "晓涵（女）"),
        Voice("zh-CN-XiaoshuangNeural", "晓双（女）"),
        Voice("zh-CN-YunxiaNeural", "云夏（男）"),
        Voice("zh-CN-liaoning-XiaobeiNeural", "晓北（东北女）"),
        Voice("zh-CN-shaanxi-XiaoniNeural", "晓妮（陕西女）"),
    )

    val DEFAULT = VOICES.first()

    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val SEC_MS_GEC_VERSION = "2-143.0.3650.75"
    private const val BASE_URL =
        "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
            "?TrustedClientToken=$TRUSTED_CLIENT_TOKEN"
    private const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Reads [text] in [voice] at [rate] (1 is the voice's own), and answers the mp3. */
    suspend fun synthesize(text: String, voice: String, rate: Float = 1f): ByteArray =
        withContext(Dispatchers.IO) {
            val audio = ByteArrayOutputStream()
            val done = CompletableDeferred<ByteArray>()
            val requestId = UUID.randomUUID().toString().replace("-", "")
            val ratePercent = (((rate.coerceIn(0.5f, 2f) - 1f) * 100).toInt())

            val request = Request.Builder()
                .url(
                    "$BASE_URL&ConnectionId=${UUID.randomUUID().toString().replace("-", "")}" +
                        "&Sec-MS-GEC=${EdgeDrm.secMsGec()}&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION",
                )
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0",
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "muid=${UUID.randomUUID().toString().replace("-", "").uppercase()};")
                .build()

            val socket = client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(
                            "X-Timestamp:${timestamp()}\r\n" +
                                "Content-Type:application/json; charset=utf-8\r\n" +
                                "Path:speech.config\r\n\r\n" +
                                """{"context":{"synthesis":{"audio":{"metadataoptions":""" +
                                """{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},""" +
                                """"outputFormat":"$OUTPUT_FORMAT"}}}}""" + "\r\n",
                        )
                        val sign = if (ratePercent >= 0) "+" else ""
                        val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>" +
                            "<voice name='$voice'>" +
                            "<prosody pitch='+0Hz' rate='$sign$ratePercent%' volume='+0%'>" +
                            escape(text) +
                            "</prosody></voice></speak>"
                        webSocket.send(
                            "X-RequestId:$requestId\r\n" +
                                "Content-Type:application/ssml+xml\r\n" +
                                "X-Timestamp:${timestamp()}Z\r\n" +
                                "Path:ssml\r\n\r\n" +
                                ssml,
                        )
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                        val data = bytes.toByteArray()
                        if (data.size < 2) return
                        val headerLength = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                        if (data.size < 2 + headerLength) return
                        val header = String(data, 2, headerLength, Charsets.UTF_8)
                        if (header.contains("Path:audio")) {
                            audio.write(data, 2 + headerLength, data.size - 2 - headerLength)
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("Path:turn.end")) {
                            webSocket.close(1000, null)
                            done.complete(audio.toByteArray())
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        done.completeExceptionally(
                            IOException(
                                if (response != null) "微软语音连接失败（HTTP ${response.code}）。" else "微软语音连接失败，检查网络。",
                                t,
                            ),
                        )
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (!done.isCompleted) {
                            done.completeExceptionally(IOException("微软语音提前断开（$code）。"))
                        }
                    }
                },
            )

            try {
                val mp3 = withTimeout(90_000) { done.await() }
                if (mp3.isEmpty()) error("微软语音没有返回声音。")
                mp3
            } finally {
                socket.cancel()
            }
        }

    private fun timestamp(): String {
        val format = SimpleDateFormat(
            "EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'",
            Locale.US,
        )
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("'", "&apos;")
        .replace("\"", "&quot;")
}
