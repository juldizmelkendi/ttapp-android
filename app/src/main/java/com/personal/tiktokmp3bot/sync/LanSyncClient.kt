package com.personal.tiktokmp3bot.sync

import com.personal.tiktokmp3bot.*
import com.personal.tiktokmp3bot.core.*
import com.personal.tiktokmp3bot.network.*
import com.personal.tiktokmp3bot.sync.*
import com.personal.tiktokmp3bot.service.*
import com.personal.tiktokmp3bot.ui.*
import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class DiscoveredPeer(
    val host: String,
    val port: Int,
    val deviceId: String,
    val deviceName: String,
)

data class LanPeer(
    val host: String = "",
    val port: Int = 17845,
    val token: String = "",
    val name: String = "",
    val deviceId: String = "",
) {
    val isConfigured: Boolean
        get() = host.isNotBlank() && token.isNotBlank() && port in 1..65535
}

data class RemoteBlobInfo(val sha256: String, val size: Long, val fileName: String)

object LanSyncClient {
    private const val PREFS = "tiktok_mp3_lan_sync"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    val peerOnline = MutableStateFlow(false)
    val peerBotRunning = MutableStateFlow(false)
    val statusText = MutableStateFlow("Не подключён")

    fun isPrivateLanHost(host: String): Boolean {
        val h = host.trim()
        if (h == "127.0.0.1" || h == "localhost") return true
        val parts = h.split(".")
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        val (a, b) = nums[0] to nums[1]
        return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }

    fun loadPeer(ctx: Context): LanPeer {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sec = SecurePrefs.get(ctx)
        return LanPeer(
            host = sp.getString("host", "") ?: "",
            port = sp.getInt("port", 17845),
            token = sec.getString("lanToken", "") ?: "",
            name = sp.getString("name", "") ?: "",
            deviceId = sp.getString("deviceId", "") ?: "",
        )
    }

    fun savePeer(ctx: Context, peer: LanPeer) {
        SecurePrefs.get(ctx).edit().putString("lanToken", peer.token.trim()).apply()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("host", peer.host.trim())
            .putInt("port", peer.port)
            .putString("name", peer.name.trim())
            .putString("deviceId", peer.deviceId.trim())
            .apply()
        if (!peer.isConfigured) {
            peerOnline.value = false
            peerBotRunning.value = false
            statusText.value = "Не подключён"
        }
    }

    fun disconnect(ctx: Context) {
        savePeer(ctx, LanPeer())
        BotState.log("LAN Sync: ПК отключён")
    }

    fun parsePairingUri(raw: String): LanPeer? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("tiktokmp3://pair")) return null
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val host = uri.getQueryParameter("host")?.trim().orEmpty()
        val port = uri.getQueryParameter("port")?.toIntOrNull() ?: 17845
        val token = uri.getQueryParameter("token")?.trim().orEmpty()
        val name = uri.getQueryParameter("name")?.trim().orEmpty().ifBlank { "Windows PC" }
        val deviceId = uri.getQueryParameter("id")?.trim().orEmpty()
        if (host.isBlank() || token.isBlank() || port !in 1..65535 || !isPrivateLanHost(host)) return null
        return LanPeer(host = host, port = port, token = token, name = name, deviceId = deviceId)
    }

    private fun baseUrl(peer: LanPeer): String = "http://${peer.host}:${peer.port}"

    suspend fun ping(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val peer = loadPeer(ctx)
        if (!peer.isConfigured) {
            peerOnline.value = false
            peerBotRunning.value = false
            statusText.value = "Не подключён"
            return@withContext false
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl(peer)}/api/v1/ping")
                .header("X-Sync-Token", peer.token)
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    peerOnline.value = false
                    statusText.value = if (resp.code == 401) "Неверный токен ПК" else "Ошибка ПК: HTTP ${resp.code}"
                    return@withContext false
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val name = json.optString("deviceName", peer.name.ifBlank { "ПК" })
                val pending = json.optInt("pendingCount", 0)
                val botOn = json.optBoolean("running", false)
                peerOnline.value = true
                peerBotRunning.value = botOn
                val botNote = if (botOn) " • бот на ПК" else ""
                statusText.value = "$name онлайн • в очереди: $pending$botNote"
                true
            }
        }.getOrElse { e ->
            peerOnline.value = false
            statusText.value = "ПК недоступен: ${e.message?.take(40) ?: "нет связи"}"
            false
        }
    }

    suspend fun syncQueue(ctx: Context): Result<Int> = withContext(Dispatchers.IO) {
        val peer = loadPeer(ctx)
        if (!peer.isConfigured) {
            return@withContext Result.failure(IllegalStateException("ПК не подключён"))
        }
        runCatching {
            val arr = JSONArray()
            QueueStore.snapshotAll(ctx).forEach { arr.put(it.toJson()) }
            val bodyJson = JSONObject()
                .put("deviceId", "android-${Build.MODEL}")
                .put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                .put("items", arr)
                .toString()

            val req = Request.Builder()
                .url("${baseUrl(peer)}/api/v1/queue/sync")
                .header("X-Sync-Token", peer.token)
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    peerOnline.value = false
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                val remoteArr = obj.optJSONArray("items") ?: JSONArray()
                val remoteList = mutableListOf<QueueItem>()
                for (i in 0 until remoteArr.length()) {
                    remoteList.add(QueueItem.fromJson(remoteArr.getJSONObject(i)))
                }
                val changed = QueueStore.mergeFromRemote(ctx, remoteList)
                pushLocalFullTracks(ctx)
                val name = obj.optString("deviceName", peer.name.ifBlank { "ПК" })
                peerOnline.value = true
                statusText.value = "Синхр. с $name (обновл.: $changed)"
                BotState.log("LAN Sync: синхронизировано с $name, обновлено: $changed")
                changed
            }
        }.onFailure { e ->
            peerOnline.value = false
            statusText.value = "Сбой синхр.: ${e.message?.take(40) ?: "ошибка"}"
            BotState.log("LAN Sync ошибка: ${e.message}")
        }
    }

    /** Phase 3: Push safe non-secret settings to PC (botToken & auddToken stay local). */
    suspend fun pushSafeConfig(ctx: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val peer = loadPeer(ctx)
        if (!peer.isConfigured) return@withContext Result.failure(IllegalStateException("ПК не подключён"))
        runCatching {
            val cfg = BotConfig.load(ctx)
            val payload = JSONObject()
                .put("queueMode", cfg.queueMode)
                .put("recognizeTracks", cfg.recognizeTracks)
                .put("findFullTrack", cfg.findFullTrack)
                .put("replyStatus", cfg.replyStatus)
                .put("accessMode", cfg.accessMode.name)
                .put("accessList", cfg.accessList)
                .toString()
            val req = Request.Builder()
                .url("${baseUrl(peer)}/api/v1/config")
                .header("X-Sync-Token", peer.token)
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                BotState.log("LAN Sync: безопасные настройки отправлены на ПК")
            }
        }
    }

    /** Phase 2: List MP3 files available on PC by SHA-256. */
    suspend fun listRemoteBlobs(ctx: Context): Result<List<RemoteBlobInfo>> = withContext(Dispatchers.IO) {
        val peer = loadPeer(ctx)
        if (!peer.isConfigured) return@withContext Result.failure(IllegalStateException("ПК не подключён"))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl(peer)}/api/v1/blobs")
                .header("X-Sync-Token", peer.token)
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val arr = obj.optJSONArray("blobs") ?: JSONArray()
                val out = mutableListOf<RemoteBlobInfo>()
                for (i in 0 until arr.length()) {
                    val b = arr.getJSONObject(i)
                    out.add(
                        RemoteBlobInfo(
                            sha256 = b.optString("sha256"),
                            size = b.optLong("size", 0L),
                            fileName = b.optString("fileName"),
                        )
                    )
                }
                out
            }
        }
    }

    /** Phase 2: Stream MP3 from PC with HTTP Range resume + SHA-256 verification. */
    suspend fun pullBlobToFile(ctx: Context, sha256: String, destFile: File): Result<File> =
        withContext(Dispatchers.IO) {
            val peer = loadPeer(ctx)
            if (!peer.isConfigured) return@withContext Result.failure(IllegalStateException("ПК не подключён"))
            runCatching {
                val partFile = File(destFile.parentFile, "${destFile.name}.part")
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val rb = Request.Builder()
                    .url("${baseUrl(peer)}/api/v1/blobs/${sha256.lowercase()}")
                    .header("X-Sync-Token", peer.token)
                if (existingBytes > 0L) {
                    rb.header("Range", "bytes=$existingBytes-")
                }
                http.newCall(rb.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val append = resp.code == 206 && existingBytes > 0L
                    val bodyStream = resp.body?.byteStream() ?: throw IllegalStateException("empty body")
                    FileOutputStream(partFile, append).use { out ->
                        bodyStream.copyTo(out, 64 * 1024)
                    }
                }
                val actualHash = sha256Hex(partFile)
                if (!actualHash.equals(sha256, ignoreCase = true)) {
                    partFile.delete()
                    throw IllegalStateException("SHA-256 не совпал")
                }
                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                destFile
            }
        }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** v1.1: Upload a local MP3 blob to the PC (POST /api/v1/blobs, SHA-256 verified server-side). */
    suspend fun pushBlob(ctx: Context, file: File, sha256: String): Result<Unit> = withContext(Dispatchers.IO) {
        val peer = loadPeer(ctx)
        if (!peer.isConfigured) return@withContext Result.failure(IllegalStateException("ПК не подключён"))
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl(peer)}/api/v1/blobs")
                .header("X-Sync-Token", peer.token)
                .header("X-Blob-Sha256", sha256.lowercase())
                .header("X-Blob-Name", file.name)
                .post(file.asRequestBody("audio/mpeg".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
            BotState.log("LAN Sync: MP3 отправлен на ПК (${file.name})")
        }
    }

    /** After queue sync: push up to 2 locally-downloaded full tracks that the PC does not have yet. */
    private suspend fun pushLocalFullTracks(ctx: Context) {
        runCatching {
            val localFull = QueueStore.snapshotAll(ctx).filter {
                it.deletedAtMs == 0L && it.fullTrackStatus == "done" &&
                    it.fullTrackSha256.length == 64 && it.fullTrackPath.isNotBlank()
            }
            if (localFull.isEmpty()) return
            val remoteHashes = listRemoteBlobs(ctx).getOrDefault(emptyList())
                .map { it.sha256.lowercase() }.toSet()
            var pushed = 0
            for (item in localFull) {
                if (pushed >= 2) break
                if (item.fullTrackSha256.lowercase() in remoteHashes) continue
                val file = resolveLocalFile(ctx, item.fullTrackPath) ?: continue
                val ok = pushBlob(ctx, file, item.fullTrackSha256).isSuccess
                if (file.name.startsWith("push_")) file.delete()
                if (ok) pushed++
            }
        }.onFailure {
            BotState.log("LAN Sync: отправка MP3 на ПК не удалась: ${it.message?.take(60)}")
        }
    }

    private fun resolveLocalFile(ctx: Context, path: String): File? {
        return runCatching {
            if (path.startsWith("content://")) {
                val uri = Uri.parse(path)
                val tmp = File(ctx.cacheDir, "push_${System.currentTimeMillis()}.mp3")
                val opened = ctx.contentResolver.openInputStream(uri) ?: return null
                opened.use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                }
                tmp
            } else {
                val raw = if (path.startsWith("file://")) Uri.parse(path).path ?: path else path
                val f = File(raw)
                if (f.exists()) f else null
            }
        }.getOrNull()
    }

    suspend fun sendCommand(ctx: Context, action: String, itemId: String = ""): Result<Unit> =
        withContext(Dispatchers.IO) {
            val peer = loadPeer(ctx)
            if (!peer.isConfigured) {
                return@withContext Result.failure(IllegalStateException("ПК не подключён"))
            }
            runCatching {
                val payload = JSONObject().put("action", action)
                if (itemId.isNotBlank()) payload.put("itemId", itemId)
                val req = Request.Builder()
                    .url("${baseUrl(peer)}/api/v1/command")
                    .header("X-Sync-Token", peer.token)
                    .post(payload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    peerOnline.value = true
                    BotState.log("LAN Sync: команда «$action» отправлена на ПК")
                }
            }.onFailure { e ->
                peerOnline.value = false
                BotState.log("LAN Sync команда не прошла: ${e.message}")
            }
        }

    /** UDP broadcast auto-discovery for Windows peers on local Wi-Fi (no tokens sent over UDP). */
    suspend fun discoverPeers(timeoutMs: Int = 1800): List<DiscoveredPeer> =
        withContext(Dispatchers.IO) {
            val found = linkedMapOf<String, DiscoveredPeer>()
            val probe = "TIKTOK_MP3_DISCOVER_V1".toByteArray(Charsets.UTF_8)
            runCatching {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    sock.soTimeout = 350
                    val bcast = InetAddress.getByName("255.255.255.255")
                    sock.send(DatagramPacket(probe, probe.size, bcast, 17846))
                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buf = ByteArray(1024)
                    while (System.currentTimeMillis() < deadline) {
                        val pkt = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(pkt)
                            val ip = pkt.address?.hostAddress ?: continue
                            if (!isPrivateLanHost(ip)) continue
                            val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                            val obj = JSONObject(text)
                            if (obj.optString("app") != "tiktok-mp3-bot") continue
                            val port = obj.optInt("port", 17845).coerceIn(1, 65535)
                            val id = obj.optString("deviceId", ip)
                            val name = obj.optString("deviceName", "Windows PC")
                            found["$ip:$port"] = DiscoveredPeer(ip, port, id, name)
                        } catch (_: SocketTimeoutException) {
                            // keep listening until deadline
                        }
                    }
                }
            }
            found.values.toList()
        }

    /** Phase 3: Active Poller Handoff — stop phone polling first to avoid Telegram 409 Conflict. */
    suspend fun handoffBotToPc(ctx: Context): Result<Unit> {
        if (BotState.running.value) {
            val stopIntent = Intent(ctx, BotForegroundService::class.java)
                .setAction(BotForegroundService.ACTION_STOP)
            ctx.startService(stopIntent)
            delay(850L)
        }
        val res = sendCommand(ctx, "bot_start")
        if (res.isSuccess) {
            peerBotRunning.value = true
            statusText.value = "Эстафета передана: бот работает на ПК"
            BotState.log("Эстафета бота передана на ПК (защита от 409 Conflict)")
        }
        return res
    }

    /** Phase 3: Stop PC bot first before starting Android foreground service. */
    suspend fun takeBotFromPc(ctx: Context): Result<Unit> {
        val res = sendCommand(ctx, "bot_stop")
        if (res.isSuccess) {
            delay(500L)
            peerBotRunning.value = false
            BotState.log("ПК остановил бота, возвращаю на телефон")
        } else {
            BotState.log("Не удалось остановить бота на ПК (защита от 409 Conflict)")
        }
        return res
    }
}
