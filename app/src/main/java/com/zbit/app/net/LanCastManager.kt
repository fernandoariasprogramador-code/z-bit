package com.zbit.app.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

data class CastDevice(
    val name: String,
    val manufacturer: String,
    val appUrl: String,
    val location: String
)

/**
 * Descubre Smart TVs (LG webOS, etc.) y Chromecast en la misma LAN usando SSDP / DIAL
 * y permite lanzar la app de YouTube directamente con un videoId.
 */
class LanCastManager(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun discoverDialDevices(timeoutMs: Int = 2500): List<CastDevice> =
        withContext(Dispatchers.IO) {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val multicastLock = wifiManager?.createMulticastLock("zbit_dial_ssdp")?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }

            val locations = LinkedHashSet<String>()
            var socket: DatagramSocket? = null

            try {
                socket = DatagramSocket().apply {
                    soTimeout = 700
                    reuseAddress = true
                }

                val group = InetAddress.getByName(SSDP_ADDR)
                val probe = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $DIAL_SERVICE_TYPE\r\n")
                    append("\r\n")
                }.toByteArray(Charsets.UTF_8)

                // Enviar dos veces por confiabilidad en Wi-Fi
                repeat(2) {
                    runCatching {
                        socket.send(DatagramPacket(probe, probe.size, group, SSDP_PORT))
                    }
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                val recvBuf = ByteArray(2048)

                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        socket.receive(packet)
                        val response = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        extractHeader(response, "LOCATION")?.let { loc ->
                            if (loc.startsWith("http://", ignoreCase = true) ||
                                loc.startsWith("https://", ignoreCase = true)
                            ) {
                                locations.add(loc.trim())
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Continuar hasta agotar el deadline
                    }
                }
            } catch (_: Exception) {
                // Devolver lo encontrado hasta el momento
            } finally {
                runCatching { socket?.close() }
                runCatching {
                    if (multicastLock?.isHeld == true) multicastLock.release()
                }
            }

            locations.mapNotNull { loc -> fetchDeviceDescriptor(loc) }
                .distinctBy { it.appUrl }
        }

    fun selectTarget(devices: List<CastDevice>, targetHint: String?): CastDevice? {
        if (devices.isEmpty()) return null
        val hint = targetHint?.lowercase().orEmpty()
        return when {
            hint.contains("chromecast") || hint.contains("cast") || hint.contains("google") -> {
                devices.firstOrNull {
                    it.name.contains("chromecast", ignoreCase = true) ||
                        it.manufacturer.contains("google", ignoreCase = true) ||
                        it.appUrl.contains(":8008")
                } ?: devices.first()
            }
            hint.contains("lg") -> {
                devices.firstOrNull {
                    it.name.contains("lg", ignoreCase = true) ||
                        it.manufacturer.contains("lg", ignoreCase = true)
                } ?: devices.first()
            }
            else -> {
                // Priorizar LG como TV principal si existe; si no, el primero disponible
                devices.firstOrNull {
                    it.name.contains("lg", ignoreCase = true) ||
                        it.manufacturer.contains("lg", ignoreCase = true)
                } ?: devices.first()
            }
        }
    }

    suspend fun launchYouTube(device: CastDevice, videoId: String): Boolean =
        withContext(Dispatchers.IO) {
            val baseUrl = if (device.appUrl.endsWith("/")) device.appUrl else "${device.appUrl}/"
            val targetUrl = "${baseUrl}YouTube"
            val body = "v=$videoId".toRequestBody("text/plain; charset=utf-8".toMediaType())

            val request = Request.Builder()
                .url(targetUrl)
                .post(body)
                .build()

            runCatching {
                httpClient.newCall(request).execute().use { response ->
                    response.code in 200..299
                }
            }.getOrDefault(false)
        }

    private fun fetchDeviceDescriptor(location: String): CastDevice? {
        val request = Request.Builder().url(location).get().build()
        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val appUrl = response.header("Application-URL")?.trim() ?: return null
                val xml = response.body?.string().orEmpty()
                val friendlyName = extractXmlTag(xml, "friendlyName")
                    ?: extractXmlTag(xml, "modelName")
                    ?: "TV"
                val manufacturer = extractXmlTag(xml, "manufacturer").orEmpty()
                CastDevice(
                    name = friendlyName.trim(),
                    manufacturer = manufacturer.trim(),
                    appUrl = appUrl,
                    location = location
                )
            }
        }.getOrNull()
    }

    private fun extractHeader(raw: String, headerName: String): String? {
        val prefix = "$headerName:"
        return raw.lineSequence()
            .firstOrNull { it.trimStart().startsWith(prefix, ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        val regex = Regex("<$tag>(.*?)</$tag>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
    }

    companion object {
        private const val SSDP_ADDR = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val DIAL_SERVICE_TYPE = "urn:dial-multiscreen-org:service:dial:1"
    }
}
