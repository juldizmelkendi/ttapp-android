package com.personal.tiktokmp3bot.ui

import com.personal.tiktokmp3bot.BotEngine
import com.personal.tiktokmp3bot.ShazamNative
import com.personal.tiktokmp3bot.core.AccessMode
import com.personal.tiktokmp3bot.core.BotConfig
import com.personal.tiktokmp3bot.core.BotState
import com.personal.tiktokmp3bot.core.LogEntry
import com.personal.tiktokmp3bot.core.QueueItem
import com.personal.tiktokmp3bot.core.QueueStatus
import com.personal.tiktokmp3bot.core.QueueStore
import com.personal.tiktokmp3bot.core.UiFeedback
import com.personal.tiktokmp3bot.core.UserStore
import com.personal.tiktokmp3bot.network.AppUpdater
import com.personal.tiktokmp3bot.network.UpdateCheckResult
import com.personal.tiktokmp3bot.sync.LanSyncClient
import com.personal.tiktokmp3bot.service.BotForegroundService

import com.personal.tiktokmp3bot.R
import com.personal.tiktokmp3bot.BuildConfig

import android.Manifest
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.content.ClipData
import android.content.ClipboardManager
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.personal.tiktokmp3bot.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

class MainActivity : AppCompatActivity() {
    private enum class Tab { BASIC, QUEUE, ADVANCED }

    private lateinit var b: ActivityMainBinding
    private lateinit var engine: BotEngine
    private lateinit var queueAdapter: QueueAdapter
    private lateinit var userAdapter: UserAdapter
    private var userFilterMode = 0 // 0=ALL, 1=WL, 2=BL
    private var queueFilterMode = 0 // 0=ALL, 1=QUEUED, 2=DONE, 3=ERROR
    private var queueUserFilterId = ""
    private var queueUserFilterLabel = "" 
    private var pendingApkUrl: String = ""
    private var pendingVersion: String = ""
    private var logFilterErrorsOnly: Boolean = false
    private var isBatchDownloading: Boolean = false
    private var lastRecording: File? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            val updated = BotConfig.load(applicationContext).copy(saveTreeUri = uri.toString())
            BotConfig.save(applicationContext, updated)
            b.saveDirText.text = runCatching {
                androidx.documentfile.provider.DocumentFile.fromTreeUri(this, uri)?.name
            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { "📁 $it" } ?: uri.toString()
            Toast.makeText(this, "Папка выбрана", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                this,
                "Без уведомлений Android скроет статус и кнопку «Остановить» в шторке",
                Toast.LENGTH_LONG
            ).show()
        }
        startBotService()
    }

    private val recordPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startRecording()
        } else {
            Toast.makeText(this, "Нужно разрешение на микрофон", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BotState.ensureLoaded(applicationContext)
        QueueStore.ensureLoaded(applicationContext)
        engine = BotEngine(applicationContext)

        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        UiFeedback.attachToButtons(b.root)

        setupQueueRecycler()
        UserStore.ensureLoaded(applicationContext)
        setupUsersUi()
        loadConfigToUi()
        b.versionText.text = "Текущая версия: ${BuildConfig.VERSION_NAME}"
        selectTab(Tab.BASIC)
        refreshBatteryStatus()

        b.tabBasic.setOnClickListener { selectTab(Tab.BASIC) }
        b.tabQueue.setOnClickListener { selectTab(Tab.QUEUE) }
        b.tabAdvanced.setOnClickListener { selectTab(Tab.ADVANCED) }

        b.pickFolderBtn.setOnClickListener { folderPicker.launch(null) }
        b.openFolderBtn.setOnClickListener {
            val uriStr = BotConfig.load(applicationContext).saveTreeUri
            if (uriStr.isBlank()) {
                Toast.makeText(this, "Сначала выбери папку", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            runCatching {
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(uriStr), "vnd.android.document/directory")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(i)
            }.onFailure {
                Toast.makeText(this, "Не удалось открыть папку", Toast.LENGTH_SHORT).show()
            }
        }
        b.copyBotLinkBtn.setOnClickListener {
            val uname = BotState.botUsername.value.trim().removePrefix("@")
            if (uname.isNotEmpty()) {
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Telegram Bot", "https://t.me/$uname"))
                Toast.makeText(this, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
            }
        }
        b.toggleTokenVisBtn.setOnClickListener { togglePassword(b.tokenInput) }
        b.toggleAuddVisBtn.setOnClickListener { togglePassword(b.auddTokenInput) }
        lastRecording = TrackRecorder.latest(this)
        b.stopRecordBtn.isEnabled = false
        b.shareRecordBtn.isEnabled = lastRecording != null
        if (lastRecording != null) {
            b.recordStatusText.text = "Последняя запись: ${lastRecording!!.name}"
        }
        b.recordBtn.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startRecording()
            } else {
                recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        b.stopRecordBtn.setOnClickListener { stopRecording() }
        b.shareRecordBtn.setOnClickListener { shareRecording() }
        b.batteryBtn.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        b.saveBtn.setOnClickListener {
            saveConfig()
            Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show()
        }
        b.logFilterBtn.setOnClickListener {
            logFilterErrorsOnly = !logFilterErrorsOnly
            b.logFilterBtn.text = if (logFilterErrorsOnly) "Фильтр: Ошибки" else "Фильтр: Все"
            renderLogs(BotState.logs.value)
        }
        b.copyLogBtn.setOnClickListener {
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("TikTokMP3BotLog", b.logView.text))
            Toast.makeText(this, "Лог скопирован", Toast.LENGTH_SHORT).show()
        }
        b.resetStatsBtn.setOnClickListener {
            BotState.resetStats(applicationContext)
            Toast.makeText(this, "Счётчики сброшены", Toast.LENGTH_SHORT).show()
        }
        b.clearQueueBtn.setOnClickListener {
            val count = QueueStore.items.value.size
            if (count == 0) {
                Toast.makeText(this, "Очередь уже пуста", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            android.app.AlertDialog.Builder(this)
                .setTitle("Очистить очередь?")
                .setMessage("Будет удалено записей из истории и очереди: $count.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ ->
                    QueueStore.clearAll(applicationContext)
                    b.clearQueueBtn.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    Toast.makeText(this, "Очередь очищена ($count)", Toast.LENGTH_SHORT).show()
                }
                .show()
        }
        b.downloadAllQueueBtn.setOnClickListener {
            if (isBatchDownloading) return@setOnClickListener
            val pending = QueueStore.pendingAll().reversed()
            if (pending.isEmpty()) {
                Toast.makeText(this, "В очереди нет нескачанных треков", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveConfig()
            val cfg = BotConfig.load(applicationContext)
            isBatchDownloading = true
            b.downloadAllQueueBtn.isEnabled = false
            b.downloadAllQueueBtn.text = "Загрузка (${pending.size})..."
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    pending.forEach { item ->
                        engine.processQueueItem(cfg, item, sendToTelegram = cfg.botToken.isNotBlank())
                    }
                }
                isBatchDownloading = false
                b.downloadAllQueueBtn.isEnabled = true
                val left = QueueStore.pendingAll().size
                b.downloadAllQueueBtn.text = if (left > 0) "Скачать все MP3 ($left)" else "Скачать все MP3"
            }
        }

        b.toggleBotBtn.setOnClickListener {
            saveConfig()
            if (BotState.running.value) {
                val i = Intent(this, BotForegroundService::class.java).setAction(BotForegroundService.ACTION_STOP)
                startService(i)
            } else {
                ensureNotifAndStart()
            }
        }
        b.autoStartCheck.setOnCheckedChangeListener { _, _ -> saveConfig() }
        b.queueModeCheck.setOnCheckedChangeListener { _, _ -> saveConfig() }
        b.autoProcessCheck.setOnCheckedChangeListener { _, _ -> saveConfig() }
        // Phase 1 LAN Sync controls
        val savedPeer = LanSyncClient.loadPeer(this)
        if (savedPeer.isConfigured) {
            b.lanStatusText.text = "Подключён: ${savedPeer.name.ifBlank { savedPeer.host }}"
            lifecycleScope.launch { LanSyncClient.ping(this@MainActivity) }
        }
        lifecycleScope.launch {
            LanSyncClient.statusText.collect { text ->
                b.lanStatusText.text = text
            }
        }
        b.lanDiscoverBtn.setOnClickListener {
            b.lanDiscoverBtn.isEnabled = false
            b.lanDiscoverBtn.text = "Поиск в Wi-Fi..."
            lifecycleScope.launch {
                val peers = LanSyncClient.discoverPeers()
                b.lanDiscoverBtn.isEnabled = true
                b.lanDiscoverBtn.text = "🔎 Найти ПК в Wi-Fi"
                if (peers.isEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        "ПК не найден. Проверь, что он в том же Wi-Fi и LAN Sync включён.",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    val first = peers.first()
                    val existing = LanSyncClient.loadPeer(this@MainActivity)
                    // Almanac F10: never send an existing token to an unverified deviceId
                    val samePairedDevice = existing.deviceId.isNotBlank() && first.deviceId == existing.deviceId
                    val safeToken = if (samePairedDevice) existing.token else ""
                    val prefill = "tiktokmp3://pair?host=${first.host}&port=${first.port}&token=${safeToken}&name=${Uri.encode(first.deviceName)}&id=${Uri.encode(first.deviceId)}"
                    b.lanPairInput.setText(prefill)
                    val hint = if (samePairedDevice) {
                        "Найден твой ПК: ${first.deviceName} (${first.host}:${first.port}). Нажми «Подключить»."
                    } else {
                        "Найден новый ПК: ${first.deviceName} (${first.host}:${first.port}). Вставь токен с ПК и нажми «Подключить»."
                    }
                    Toast.makeText(this@MainActivity, hint, Toast.LENGTH_LONG).show()
                }
            }
        }
        b.lanConnectBtn.setOnClickListener {
            val raw = b.lanPairInput.text.toString().trim()
            val peer = LanSyncClient.parsePairingUri(raw)
            if (peer == null) {
                Toast.makeText(this, "Неверный код подключения (tiktokmp3://pair?...)", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            LanSyncClient.savePeer(this, peer)
            b.lanPairInput.text.clear()
            lifecycleScope.launch {
                val ok = LanSyncClient.ping(this@MainActivity)
                if (ok) {
                    LanSyncClient.syncQueue(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Подключено к ${peer.name}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        b.lanSyncBtn.setOnClickListener {
            lifecycleScope.launch {
                val res = LanSyncClient.syncQueue(this@MainActivity)
                res.onSuccess { n ->
                    Toast.makeText(this@MainActivity, "Синхронизировано (обновл.: $n)", Toast.LENGTH_SHORT).show()
                }.onFailure { e ->
                    Toast.makeText(this@MainActivity, "Ошибка: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        b.lanDownloadAllPcBtn.setOnClickListener {
            lifecycleScope.launch {
                val res = LanSyncClient.sendCommand(this@MainActivity, "download_all")
                res.onSuccess {
                    Toast.makeText(this@MainActivity, "Команда отправлена на ПК", Toast.LENGTH_SHORT).show()
                }.onFailure { e ->
                    Toast.makeText(this@MainActivity, "Не удалось: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        lifecycleScope.launch {
            LanSyncClient.peerOnline.collect { online ->
                val cfgPeer = LanSyncClient.loadPeer(this@MainActivity)
                if (cfgPeer.isConfigured && online) {
                    val botNote = if (LanSyncClient.peerBotRunning.value) " • бот на ПК" else ""
                    b.lanHeroBadge.text = "💻 ${cfgPeer.name.ifBlank { "ПК" }} онлайн$botNote"
                    b.lanHeroBadge.visibility = View.VISIBLE
                } else {
                    b.lanHeroBadge.visibility = View.GONE
                }
            }
        }
        b.lanHandoffToPcBtn.setOnClickListener {
            lifecycleScope.launch {
                val res = LanSyncClient.handoffBotToPc(this@MainActivity)
                res.onSuccess {
                    Toast.makeText(this@MainActivity, "Эстафета бота передана на ПК", Toast.LENGTH_SHORT).show()
                }.onFailure { e ->
                    Toast.makeText(this@MainActivity, "Не удалось: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        b.lanTakeBotBtn.setOnClickListener {
            lifecycleScope.launch {
                val res = LanSyncClient.takeBotFromPc(this@MainActivity)
                if (res.isSuccess) {
                    ensureNotifAndStart()
                    Toast.makeText(this@MainActivity, "Возвращаю бота на телефон", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "ПК не подтвердил остановку бота — не запускаю на телефоне (защита от 409)",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        b.lanPushConfigBtn.setOnClickListener {
            saveConfig()
            lifecycleScope.launch {
                val res = LanSyncClient.pushSafeConfig(this@MainActivity)
                res.onSuccess {
                    Toast.makeText(this@MainActivity, "Безопасные настройки отправлены на ПК", Toast.LENGTH_SHORT).show()
                }.onFailure { e ->
                    Toast.makeText(this@MainActivity, "Ошибка: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        b.lanDisconnectBtn.setOnClickListener {
            LanSyncClient.disconnect(this)
            Toast.makeText(this, "ПК отключён", Toast.LENGTH_SHORT).show()
        }

        b.openTgBotBtn.setOnClickListener {
            val uname = BotState.botUsername.value.trim().removePrefix("@")
            if (uname.isNotEmpty()) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/$uname")))
            }
        }

        b.checkUpdateBtn.setOnClickListener {
            saveConfig()
            val repo = b.updateRepoInput.text.toString().trim()
            b.checkUpdateBtn.isEnabled = false
            b.installUpdateBtn.visibility = View.GONE
            b.updateStatusText.text = "Проверяю GitHub Releases..."
            lifecycleScope.launch {
                when (val res = AppUpdater.checkLatest(repo, BuildConfig.VERSION_NAME)) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        pendingApkUrl = res.apkUrl
                        pendingVersion = res.latestVersion
                        b.updateStatusText.text = "Доступна версия ${res.latestVersion} (${res.assetName})"
                        b.installUpdateBtn.text = "Обновить до ${res.latestVersion}"
                        b.installUpdateBtn.visibility = View.VISIBLE
                    }
                    is UpdateCheckResult.UpToDate -> {
                        pendingApkUrl = ""
                        b.updateStatusText.text = "Установлена актуальная версия (${res.currentVersion})"
                    }
                    is UpdateCheckResult.Error -> {
                        pendingApkUrl = ""
                        b.updateStatusText.text = res.message
                    }
                }
                b.checkUpdateBtn.isEnabled = true
            }
        }

        b.installUpdateBtn.setOnClickListener {
            val url = pendingApkUrl
            if (url.isBlank()) return@setOnClickListener
            b.installUpdateBtn.isEnabled = false
            b.checkUpdateBtn.isEnabled = false
            b.updateStatusText.text = "Скачиваю обновление $pendingVersion..."
            lifecycleScope.launch {
                runCatching {
                    val apkFile = AppUpdater.downloadApk(this@MainActivity, url) { pct ->
                        b.updateStatusText.text = "Скачивание: $pct%"
                    }
                    val started = AppUpdater.installApk(this@MainActivity, apkFile)
                    b.updateStatusText.text = if (started) {
                        "Открыл системный установщик Android"
                    } else {
                        "Разреши установку из этого приложения и нажми «Обновить» ещё раз"
                    }
                }.onFailure { e ->
                    b.updateStatusText.text = "Ошибка: ${e.message ?: "не удалось скачать APK"}"
                }
                b.installUpdateBtn.isEnabled = true
                b.checkUpdateBtn.isEnabled = true
            }
        }

        // Queue/History filter controls
        b.queueFilterAllBtn.setOnClickListener { queueFilterMode = 0; renderQueue() }
        b.queueFilterQueuedBtn.setOnClickListener { queueFilterMode = 1; renderQueue() }
        b.queueFilterDoneBtn.setOnClickListener { queueFilterMode = 2; renderQueue() }
        b.queueFilterErrorBtn.setOnClickListener { queueFilterMode = 3; renderQueue() }
        b.queueUserFilterChip.setOnClickListener {
            queueUserFilterId = ""
            queueUserFilterLabel = ""
            b.queueUserFilterChip.visibility = View.GONE
            renderQueue()
        }
        b.queueSearchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderQueue() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        // Observe QueueStore
        lifecycleScope.launch {
            QueueStore.items.collectLatest {
                renderQueue()
            }
        }

        lifecycleScope.launch {
            BotState.running.collectLatest { isOn -> updateRunningUi(isOn) }
        }
        lifecycleScope.launch {
            BotState.lastActivity.collectLatest { text -> b.activityText.text = text }
        }
        lifecycleScope.launch {
            while (true) {
                val started = BotState.startedAtMs.value
                b.uptimeText.text = if (BotState.running.value && started > 0L) {
                    formatUptime(System.currentTimeMillis() - started)
                } else {
                    ""
                }
                updateRecognizerStatus()
                delay(1000)
            }
        }

        lifecycleScope.launch {
            BotState.receivedCount.collectLatest { b.statMessages.text = it.toString() }
        }
        lifecycleScope.launch {
            BotState.uniqueUsers.collectLatest { b.statUsers.text = it.size.toString() }
        }
        lifecycleScope.launch {
            BotState.sentCount.collectLatest { b.statSent.text = it.toString() }
        }
        lifecycleScope.launch {
            BotState.errorCount.collectLatest { cnt ->
                b.statErrors.text = cnt.toString()
                b.statErrors.setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (cnt > 0) R.color.danger_text else R.color.text_primary
                    )
                )
            }
        }
        lifecycleScope.launch {
            BotState.recognizedCount.collectLatest { updateExtraStats() }
        }
        lifecycleScope.launch {
            BotState.ignoredCount.collectLatest { updateExtraStats() }
        }

        lifecycleScope.launch {
            BotState.botUsername.collectLatest { uname ->
                if (uname.isNotBlank()) {
                    b.heroSubtitle.text = "@$uname • локальный сервис"
                    b.openTgBotBtn.text = "✈️ Открыть @$uname"
                    b.openTgBotBtn.visibility = View.VISIBLE
                    b.copyBotLinkBtn.visibility = View.VISIBLE
                } else {
                    b.heroSubtitle.text = "Локальный сервис • без ограничений"
                    b.openTgBotBtn.visibility = View.GONE
                    b.copyBotLinkBtn.visibility = View.GONE
                }
            }
        }
        lifecycleScope.launch {
            BotState.logs.collectLatest { entries ->
                renderLogs(entries)
            }
        }

        val cfg = BotConfig.load(this)
        if (cfg.autoStart && cfg.botToken.isNotBlank() && !BotState.running.value) {
            ensureNotifAndStart()
        }
    }

    private fun setupQueueRecycler() {
        queueAdapter = QueueAdapter(
            scope = lifecycleScope,
            onPreview = { item -> openPreviewDialog(item) },
            onDownload = { item ->
                saveConfig()
                val cfg = BotConfig.load(applicationContext)
                lifecycleScope.launch(Dispatchers.IO) {
                    engine.processQueueItem(cfg, item, sendToTelegram = cfg.botToken.isNotBlank())
                }
            },
            onPullFromPc = { item -> pullItemFromPc(item) },
            onOpenFile = { item -> openAudioFileSafely(item) },
            onOpenTelegram = { item -> openTelegramForItem(item) },
            onRemove = { item -> QueueStore.remove(applicationContext, item.id) },
            onFullRetry = { item -> lifecycleScope.launch(Dispatchers.IO) { engine.retryFullTrack(item) } },
        )
        b.queueRecycler.layoutManager = LinearLayoutManager(this)
        b.queueRecycler.adapter = queueAdapter
    }

    private fun setupUsersUi() {
        fun refreshFilterTabs() {
            val activeBg = R.drawable.bg_tab_active
            val idleBg = R.drawable.bg_btn_secondary
            b.userFilterAllBtn.setBackgroundResource(if (userFilterMode == 0) activeBg else idleBg)
            b.userFilterWlBtn.setBackgroundResource(if (userFilterMode == 1) activeBg else idleBg)
            b.userFilterBlBtn.setBackgroundResource(if (userFilterMode == 2) activeBg else idleBg)
            val accent = ContextCompat.getColor(this, R.color.accent_solid)
            val muted = ContextCompat.getColor(this, R.color.text_secondary)
            b.userFilterAllBtn.setTextColor(if (userFilterMode == 0) accent else muted)
            b.userFilterWlBtn.setTextColor(if (userFilterMode == 1) accent else muted)
            b.userFilterBlBtn.setTextColor(if (userFilterMode == 2) accent else muted)
        }

        fun renderUsers() {
            val q = b.userSearchInput.text.toString().trim().lowercase()
            val mode = when {
                b.radioWhitelist.isChecked -> AccessMode.WHITELIST
                b.radioBlacklist.isChecked -> AccessMode.BLACKLIST
                else -> AccessMode.ALL
            }
            val listRaw = b.accessListInput.text.toString()
            val filtered = UserStore.users.value.filter { u ->
                val matchesText = q.isEmpty() ||
                    u.displayName.lowercase().contains(q) ||
                    u.username.lowercase().contains(q) ||
                    u.userId.contains(q)
                val inList = UserStore.isInList(u, listRaw)
                val matchesMode = when (userFilterMode) {
                    1 -> mode == AccessMode.WHITELIST && inList
                    2 -> mode == AccessMode.BLACKLIST && inList
                    else -> true
                }
                matchesText && matchesMode
            }
            userAdapter.submitList(filtered)
            userAdapter.notifyDataSetChanged()
            b.usersEmptyText.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        }

        userAdapter = UserAdapter(
            accessModeProvider = {
                when {
                    b.radioWhitelist.isChecked -> AccessMode.WHITELIST
                    b.radioBlacklist.isChecked -> AccessMode.BLACKLIST
                    else -> AccessMode.ALL
                }
            },
            accessListProvider = { b.accessListInput.text.toString() },
            onTapUser = { u ->
                queueUserFilterId = u.userId
                queueUserFilterLabel = u.label
                b.queueUserFilterChip.text = "Фильтр: ${u.label} ✕"
                b.queueUserFilterChip.visibility = View.VISIBLE
                selectTab(Tab.QUEUE)
                renderQueue()
            },
            onAddWhitelist = { u ->
                val updated = UserStore.addUserToAccessList(b.accessListInput.text.toString(), u)
                b.accessListInput.setText(updated)
                b.radioWhitelist.isChecked = true
                saveConfig()
                renderUsers()
                Toast.makeText(this, "${u.label} добавлен в белый список", Toast.LENGTH_SHORT).show()
            },
            onAddBlacklist = { u ->
                val updated = UserStore.addUserToAccessList(b.accessListInput.text.toString(), u)
                b.accessListInput.setText(updated)
                b.radioBlacklist.isChecked = true
                saveConfig()
                renderUsers()
                Toast.makeText(this, "${u.label} добавлен в чёрный список", Toast.LENGTH_SHORT).show()
            },
            onRemoveFromList = { u ->
                val updated = UserStore.removeUserFromAccessList(b.accessListInput.text.toString(), u)
                b.accessListInput.setText(updated)
                saveConfig()
                renderUsers()
                Toast.makeText(this, "${u.label} убран из списка", Toast.LENGTH_SHORT).show()
            },
        )
        b.usersRecycler.layoutManager = LinearLayoutManager(this)
        b.usersRecycler.adapter = userAdapter

        b.userFilterAllBtn.setOnClickListener { userFilterMode = 0; refreshFilterTabs(); renderUsers() }
        b.userFilterWlBtn.setOnClickListener { userFilterMode = 1; refreshFilterTabs(); renderUsers() }
        b.userFilterBlBtn.setOnClickListener { userFilterMode = 2; refreshFilterTabs(); renderUsers() }
        b.userSearchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderUsers() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        b.radioAll.setOnCheckedChangeListener { _, _ -> renderUsers() }
        b.radioWhitelist.setOnCheckedChangeListener { _, _ -> renderUsers() }
        b.radioBlacklist.setOnCheckedChangeListener { _, _ -> renderUsers() }

        lifecycleScope.launch {
            UserStore.users.collect { renderUsers() }
        }
    }

    private fun pullItemFromPc(item: QueueItem) {
        if (item.sha256.length != 64) {
            Toast.makeText(this, "На ПК ещё нет готового MP3 для этого трека", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Забираю MP3 с ПК по Wi-Fi...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val safeName = "${item.artist} - ${item.title}"
                .replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1F]"), "_")
                .trim(' ', '.')
                .ifBlank { "tiktok_audio" }
                .take(90) + ".mp3"
            val tmpDir = java.io.File(cacheDir, "tmp").apply { mkdirs() }
            val tmpFile = java.io.File(tmpDir, "lan_${item.jobId.ifBlank { item.id.take(8) }}.mp3")
            val res = LanSyncClient.pullBlobToFile(this@MainActivity, item.sha256, tmpFile)
            res.onSuccess { file ->
                val savedOk = withContext(Dispatchers.IO) {
                    val cfg = BotConfig.load(this@MainActivity)
                    runCatching {
                        if (cfg.saveTreeUri.isNotBlank()) {
                            val tree = androidx.documentfile.provider.DocumentFile.fromTreeUri(
                                this@MainActivity,
                                Uri.parse(cfg.saveTreeUri)
                            )
                            val doc = tree?.createFile("audio/mpeg", safeName)
                            if (doc != null) {
                                contentResolver.openOutputStream(doc.uri)?.use { out ->
                                    file.inputStream().use { it.copyTo(out) }
                                }
                                QueueStore.update(this@MainActivity, item.id) {
                                    it.copy(fileUri = doc.uri.toString(), downloadedAtMs = System.currentTimeMillis())
                                }
                                true
                            } else false
                        } else {
                            val musicDir = getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: filesDir
                            musicDir.mkdirs()
                            val dest = java.io.File(musicDir, safeName)
                            file.copyTo(dest, overwrite = true)
                            QueueStore.update(this@MainActivity, item.id) {
                                it.copy(fileUri = Uri.fromFile(dest).toString(), downloadedAtMs = System.currentTimeMillis())
                            }
                            true
                        }
                    }.getOrDefault(false)
                }
                tmpFile.delete()
                if (savedOk) {
                    BotState.log("LAN Sync: скачано с ПК → $safeName")
                    Toast.makeText(this@MainActivity, "Сохранено: $safeName", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Не удалось сохранить в выбранную папку", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { e ->
                tmpFile.delete()
                Toast.makeText(this@MainActivity, "Сбой передачи с ПК: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun renderQueue() {
        val activeBg = R.drawable.bg_tab_active
        val idleBg = R.drawable.bg_btn_secondary
        val accent = ContextCompat.getColor(this, R.color.accent_solid)
        val muted = ContextCompat.getColor(this, R.color.text_secondary)
        val buttons = listOf(
            b.queueFilterAllBtn,
            b.queueFilterQueuedBtn,
            b.queueFilterDoneBtn,
            b.queueFilterErrorBtn,
        )
        buttons.forEachIndexed { idx, btn ->
            btn.setBackgroundResource(if (queueFilterMode == idx) activeBg else idleBg)
            btn.setTextColor(if (queueFilterMode == idx) accent else muted)
        }

        val all = QueueStore.items.value
        val q = b.queueSearchInput.text.toString().trim().lowercase()
        val filtered = all.filter { item ->
            val okStatus = when (queueFilterMode) {
                1 -> item.status == QueueStatus.QUEUED || item.status == QueueStatus.WORKING
                2 -> item.status == QueueStatus.DONE
                3 -> item.status == QueueStatus.ERROR
                else -> true
            }
            val okUser = queueUserFilterId.isBlank() || item.userId == queueUserFilterId
            val okQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.artist.lowercase().contains(q) ||
                item.album.lowercase().contains(q) ||
                item.jobId.lowercase().contains(q) ||
                item.userId.contains(q)
            okStatus && okUser && okQuery
        }
        queueAdapter.submitList(filtered)
        val pendingCount = all.count { it.status == QueueStatus.QUEUED || it.status == QueueStatus.ERROR }
        b.tabQueue.text = if (pendingCount > 0) "Очередь ($pendingCount)" else "Очередь"
        b.downloadAllQueueBtn.text = if (pendingCount > 0) "Скачать все MP3 ($pendingCount)" else "Скачать все MP3"
        b.queueEmptyText.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        b.queueRecycler.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openTelegramForItem(item: QueueItem) {
        val code = "#${item.jobId}"
        val cb = getSystemService(android.content.ClipboardManager::class.java)
        cb?.setPrimaryClip(android.content.ClipData.newPlainText("TikTok MP3 job", code))
        val targetUrl = when {
            item.chatId.startsWith("-100") && item.sentMessageId > 0L -> {
                val cid = item.chatId.removePrefix("-100")
                "https://t.me/c/$cid/${item.sentMessageId}"
            }
            BotState.botUsername.value.isNotBlank() -> {
                "https://t.me/${BotState.botUsername.value.trim().removePrefix("@")}"
            }
            else -> ""
        }
        if (targetUrl.isBlank()) {
            Toast.makeText(this, "Код $code скопирован (запусти бота, чтобы открыть чат)", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
            val note = if (item.chatId.startsWith("-100")) "Открыл сообщение в Telegram" else "Открыл чат с ботом • код $code скопирован"
            Toast.makeText(this, note, Toast.LENGTH_SHORT).show()
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Telegram не установлен • код $code скопирован", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAudioFileSafely(item: QueueItem) {
        if (item.fileUri.isBlank()) {
            Toast.makeText(this, "Файл не найден — скачай трек снова", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = Uri.parse(item.fileUri)
        val exists = if (uri.scheme == "content") {
            androidx.documentfile.provider.DocumentFile.fromSingleUri(this, uri)?.exists() == true
        } else {
            java.io.File(uri.path ?: "").exists()
        }
        if (!exists) {
            Toast.makeText(this, "Файл был удалён или перемещён", Toast.LENGTH_SHORT).show()
            queueAdapter.invalidateFileCache(item.fileUri)
            return
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "audio/mpeg")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Не найден плеер для открытия MP3", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPreviewDialog(item: QueueItem) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_hero_card)
            setPadding(pad, pad, pad, pad)
        }

        val titleView = TextView(this).apply {
            text = "${item.artist} — ${item.title}"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
        }
        val statusView = TextView(this).apply {
            text = "Загружаю поток для предпросмотра..."
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 12f
            setPadding(0, pad / 3, 0, pad / 2)
        }
        val videoContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (380 * resources.displayMetrics.density).toInt()
            )
        }
        val videoView = VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            val mc = MediaController(this@MainActivity)
            mc.setAnchorView(videoContainer)
            setMediaController(mc)
        }
        videoContainer.addView(videoView)

        var externalUrl = item.videoUrl.ifBlank { item.audioUrl }.ifBlank { item.tiktokUrl }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad / 2 }
        }
        val browserBtn = AppCompatButton(this).apply {
            text = "В браузере"
            isAllCaps = false
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(ContextCompat.getColor(context, R.color.accent_solid))
            layoutParams = LinearLayout.LayoutParams(
                0,
                (44 * resources.displayMetrics.density).toInt(),
                1f
            ).apply { marginEnd = pad / 2 }
            stateListAnimator = null
            setOnClickListener {
                val target = if (externalUrl.startsWith("http")) externalUrl else item.tiktokUrl
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                    .onFailure { Toast.makeText(this@MainActivity, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show() }
            }
        }
        val closeBtn = AppCompatButton(this).apply {
            text = "Закрыть"
            isAllCaps = false
            setBackgroundResource(R.drawable.bg_btn_secondary)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(
                0,
                (44 * resources.displayMetrics.density).toInt(),
                1f
            )
            stateListAnimator = null
            setOnClickListener {
                videoView.stopPlayback()
                dialog.dismiss()
            }
        }
        btnRow.addView(browserBtn)
        btnRow.addView(closeBtn)

        root.addView(titleView)
        root.addView(statusView)
        root.addView(videoContainer)
        root.addView(btnRow)

        dialog.setContentView(root)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.window?.setGravity(Gravity.CENTER)
        dialog.setOnDismissListener { videoView.stopPlayback() }
        dialog.show()

        lifecycleScope.launch {
            val previewClient = OkHttpClient.Builder()
                .cookieJar(BotEngine.sharedCookieJar)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
            // v1.4.2: видео -> (при отказе) принудительное обновление ссылок -> ещё раз видео -> звук
            val local: Pair<File, Boolean>? = withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    var refreshed = false
                    var fresh = item
                    if (item.videoUrl.isBlank() || item.audioUrl.isBlank() || now - maxOf(item.updatedAtMs, item.addedAtMs) > 15 * 60_000L) {
                        // ошибка обновления не должна ломать превью — играем тем, что уже есть
                        fresh = runCatching { engine.refreshStreamUrls(item) }.getOrDefault(item)
                        refreshed = true
                    }
                    val firstVideo = fresh.videoUrl.takeIf { it.isNotBlank() }
                        ?.let { downloadPreviewFile(previewClient, it, item.jobId, true) }
                    if (firstVideo != null) return@runCatching (firstVideo to true)
                    // v1.4.3: одно обновление ссылок (если ещё не делали) + один повтор видео без запрета
                    // «та же ссылка» — повторный запрос может вернуть рабочий URL после кулдауна tikwm
                    if (!refreshed) {
                        fresh = runCatching { engine.refreshStreamUrls(fresh) }.getOrDefault(fresh)
                    }
                    val retryVideo = fresh.videoUrl.takeIf { it.isNotBlank() }
                        ?.let { downloadPreviewFile(previewClient, it, item.jobId, true) }
                    if (retryVideo != null) return@runCatching (retryVideo to true)
                    val audio = fresh.audioUrl.takeIf { it.isNotBlank() }
                        ?.let { downloadPreviewFile(previewClient, it, item.jobId, false) }
                    if (audio != null) return@runCatching (audio to false)
                    null
                }.getOrNull()
            }
            if (local != null) {
                videoView.setVideoURI(Uri.fromFile(local.first))
                videoView.setOnPreparedListener {
                    statusView.text = if (local.second) "Видео из кеша на устройстве"
                    else "Видео недоступно — играет только звук"
                    videoView.start()
                }
            } else {
                // запасной путь: прямой поток без скачивания
                val streamUrl = withContext(Dispatchers.IO) {
                    runCatching {
                        val fresh = runCatching { engine.refreshStreamUrls(item) }.getOrDefault(item)
                        fresh.videoUrl.ifBlank { fresh.audioUrl }
                    }.getOrDefault("")
                }
                if (streamUrl.isBlank()) {
                    statusView.text = "Не удалось получить ссылку на видео"
                    return@launch
                }
                externalUrl = streamUrl
                val streamHeaders = mutableMapOf(
                    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                    "Accept" to "*/*",
                )
                val shost = runCatching { Uri.parse(streamUrl).host?.lowercase() ?: "" }.getOrDefault("")
                if (shost.contains("tiktok") || shost.contains("byteoversea") || shost.contains("ibyteimg")) {
                    streamHeaders["Referer"] = "https://www.tiktok.com/"
                }
                val ck = BotEngine.cookieHeaderFor(streamUrl)
                if (ck.isNotBlank()) streamHeaders["Cookie"] = ck
                videoView.setVideoURI(Uri.parse(streamUrl), streamHeaders)
                videoView.setOnPreparedListener {
                    statusView.text = "Потоковый предпросмотр"
                    videoView.start()
                }
            }
            videoView.setOnErrorListener { _, _, _ ->
                statusView.text = "Не удалось воспроизвести — попробуй нажать ↓ MP3"
                true
            }
        }
    }

    /** v1.4.2: скачать файл предпросмотра в кеш с заголовками. Имя зависит от URL, видео и звук не смешиваются. */
    private fun downloadPreviewFile(client: OkHttpClient, url: String, jobId: String, isVideo: Boolean): File? {
        val dir = File(cacheDir, "preview").apply { mkdirs() }
        val safeJob = jobId.ifBlank { "preview" }
        val kind = if (isVideo) "video" else "audio"
        val ext = if (isVideo) "mp4" else "mp3"
        val key = Integer.toHexString(url.hashCode())
        val out = File(dir, "preview_${safeJob}_${kind}_$key.$ext")
        if (out.exists() && out.length() > 10_000L && (!isVideo || hasMp4Header(out))) return out
        // убрать старые файлы этого job (прошлый формат кеша и старые ссылки)
        runCatching {
            dir.listFiles()?.filter {
                it != out && (it.name.startsWith("preview_${safeJob}_") || it.name == "preview_${safeJob}.bin")
            }?.forEach { it.delete() }
        }
        val limit = 90L * 1024L * 1024L
        // v1.4.3: Referer TikTok только для CDN TikTok; рабочим ссылкам tikwm он мешает (403)
        val host = runCatching { Uri.parse(url).host?.lowercase() ?: "" }.getOrDefault("")
        val needsTikTokReferer = host.contains("tiktok") || host.contains("tiktokcdn") || host.contains("byteoversea") || host.contains("ibyteimg")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .header("Accept", "*/*")
            .apply { if (needsTikTokReferer) header("Referer", "https://www.tiktok.com/") }
            .get()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    BotState.log("[#$safeJob] Превью $kind HTTP ${resp.code} ($host)")
                    return null
                }
                val body = resp.body ?: return null
                if (body.contentLength() > limit) return null
                var total = 0L
                body.byteStream().use { input ->
                    FileOutputStream(out).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > limit) {
                                out.delete()
                                return null
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
                if (total <= 10_000L || (isVideo && !hasMp4Header(out))) {
                    out.delete()
                    return null
                }
                out
            }
        } catch (_: Throwable) {
            out.delete()
            null
        }
    }

    /** v1.4.2: настоящий mp4 начинается с «ftyp» на смещении 4 (а не HTML-страница или звук). */
    private fun hasMp4Header(file: File): Boolean {
        return runCatching {
            if (file.length() < 12L) return false
            java.io.FileInputStream(file).use { input ->
                val head = ByteArray(12)
                if (input.read(head) < 8) return false
                String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
            }
        }.getOrDefault(false)
    }

    override fun onResume() {
        super.onResume()
        refreshBatteryStatus()
    }

    private fun ensureNotifAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startBotService()
        }
    }

    private fun startBotService() {
        ContextCompat.startForegroundService(this, Intent(this, BotForegroundService::class.java))
    }

    private fun refreshBatteryStatus() {
        val pm = getSystemService(PowerManager::class.java)
        val unrestricted = pm?.isIgnoringBatteryOptimizations(packageName) == true
        if (unrestricted) {
            b.batteryStatusText.text = "Без ограничений (фон защищён)"
            b.batteryStatusText.setTextColor(ContextCompat.getColor(this, R.color.status_online))
        } else {
            b.batteryStatusText.text = "Оптимизация включена — система может усыпить бота"
            b.batteryStatusText.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun togglePassword(field: EditText) {
        val sel = field.selectionEnd
        val isHidden = (field.inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD) == InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.inputType = if (isHidden) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        field.typeface = Typeface.DEFAULT
        if (sel >= 0 && sel <= field.text.length) field.setSelection(sel)
    }

    private fun renderLogs(entries: List<LogEntry>) {
        val filtered = if (logFilterErrorsOnly) {
            entries.filter {
                val m = it.msg.lowercase()
                m.contains("ошибк") || m.contains("сбой") || m.contains("лимит") || m.contains("пауз")
            }
        } else {
            entries
        }
        b.logView.text = if (filtered.isEmpty()) {
            if (logFilterErrorsOnly) "Ошибок нет" else "Событий пока нет"
        } else {
            filtered.joinToString("\n") { "[${it.ts}] ${it.msg}" }
        }
    }

    private fun updateRecognizerStatus() {
        val shazamState = if (ShazamNative.isAvailable()) "Shazam JNI: готов" else "Shazam JNI: нет .so → AudD"
        val now = System.currentTimeMillis()
        val cd = BotState.auddCooldownUntilMs.value
        val auddState = if (now < cd) {
            val mins = ((cd - now) / 60000L).coerceAtLeast(1L)
            "AudD: пауза ${mins}м"
        } else {
            "AudD: активен"
        }
        b.recognizerStatusText.text = "$shazamState • $auddState"
    }

    private fun updateExtraStats() {
        b.extraStatsText.text =
            "Распознано треков: ${BotState.recognizedCount.value} • В игноре: ${BotState.ignoredCount.value}"
    }

    private fun formatUptime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0) "%dч %02dм".format(hours, mins) else "%02d:%02d".format(mins, secs)
    }

    private fun selectTab(tab: Tab) {
        b.mainScrollView.visibility = if (tab == Tab.QUEUE) View.GONE else View.VISIBLE
        b.screenBasic.visibility = if (tab == Tab.BASIC) View.VISIBLE else View.GONE
        b.statsGrid.visibility = if (tab == Tab.BASIC) View.VISIBLE else View.GONE
        b.screenQueue.visibility = if (tab == Tab.QUEUE) View.VISIBLE else View.GONE
        b.screenAdvanced.visibility = if (tab == Tab.ADVANCED) View.VISIBLE else View.GONE

        fun styleTab(btn: AppCompatButton, active: Boolean) {
            if (active) {
                btn.setBackgroundResource(R.drawable.bg_tab_active)
                btn.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
                btn.setTypeface(null, Typeface.BOLD)
            } else {
                btn.setBackgroundColor(Color.TRANSPARENT)
                btn.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                btn.setTypeface(null, Typeface.NORMAL)
            }
        }
        styleTab(b.tabBasic, tab == Tab.BASIC)
        styleTab(b.tabQueue, tab == Tab.QUEUE)
        styleTab(b.tabAdvanced, tab == Tab.ADVANCED)
    }

    private fun updateRunningUi(isOn: Boolean) {
        if (isOn) {
            b.toggleBotBtn.text = "Остановить бота"
            b.toggleBotBtn.setBackgroundResource(R.drawable.bg_cta_stop)
            b.toggleBotBtn.setTextColor(ContextCompat.getColor(this, R.color.danger_text))

            b.statusText.text = "Онлайн"
            b.statusText.setTextColor(ContextCompat.getColor(this, R.color.status_online))
            b.statusPill.setBackgroundResource(R.drawable.bg_status_online)
            b.statusDot.setBackgroundResource(R.drawable.dot_online)
        } else {
            b.toggleBotBtn.text = "Запустить бота"
            b.toggleBotBtn.setBackgroundResource(R.drawable.bg_cta_start)
            b.toggleBotBtn.setTextColor(ContextCompat.getColor(this, R.color.accent_ink))

            b.statusText.text = "Остановлен"
            b.statusText.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            b.statusPill.setBackgroundResource(R.drawable.bg_status_offline)
            b.statusDot.setBackgroundResource(R.drawable.dot_offline)
        }
    }

    private fun startRecording() {
        TrackRecorder.start(this).onSuccess { f ->
            lastRecording = null
            b.recordStatusText.text = "● Идёт запись: ${f.name}"
            b.recordBtn.isEnabled = false
            b.stopRecordBtn.isEnabled = true
            b.shareRecordBtn.isEnabled = false
            Toast.makeText(this, "Запись началась", Toast.LENGTH_SHORT).show()
        }.onFailure { e ->
            Toast.makeText(this, "Не удалось начать запись: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopRecording() {
        val f = TrackRecorder.stop()
        b.recordBtn.isEnabled = true
        b.stopRecordBtn.isEnabled = false
        if (f != null) {
            lastRecording = f
            b.shareRecordBtn.isEnabled = true
            b.recordStatusText.text = "✅ Запись сохранена: ${f.name} (${f.length() / 1024} КБ)"
        } else {
            b.recordStatusText.text = "Запись не идёт"
            Toast.makeText(this, "Запись слишком короткая или не удалась", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareRecording() {
        val f = lastRecording?.takeIf { it.exists() } ?: TrackRecorder.latest(this)?.also { lastRecording = it }
        if (f == null) {
            Toast.makeText(this, "Записей пока нет", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "audio/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Поделиться записью"))
        }.onFailure {
            Toast.makeText(this, "Не удалось поделиться: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadConfigToUi() {
        val cfg = BotConfig.load(this)
        b.tokenInput.setText(cfg.botToken)
        b.saveDirText.text = if (cfg.saveTreeUri.isBlank()) {
            "Папка не выбрана"
        } else {
            runCatching {
                androidx.documentfile.provider.DocumentFile.fromTreeUri(this, Uri.parse(cfg.saveTreeUri))?.name
            }.getOrNull()?.takeIf { it.isNotBlank() }?.let { "📁 $it" } ?: cfg.saveTreeUri
        }
        b.autoStartCheck.isChecked = cfg.autoStart
        b.queueModeCheck.isChecked = cfg.queueMode
        b.autoProcessCheck.isChecked = cfg.autoProcess
        b.recognizeCheck.isChecked = cfg.recognizeTracks
        b.fullTrackCheck.isChecked = cfg.findFullTrack
        b.auddTokenInput.setText(cfg.auddToken)
        b.cobaltUrlInput.setText(cfg.cobaltApiUrl)
        b.cobaltKeyInput.setText(cfg.cobaltApiKey)
        b.accessListInput.setText(cfg.accessList)
        b.updateRepoInput.setText(cfg.updateRepo)
        when (cfg.accessMode) {
            AccessMode.ALL -> b.radioAll.isChecked = true
            AccessMode.WHITELIST -> b.radioWhitelist.isChecked = true
            AccessMode.BLACKLIST -> b.radioBlacklist.isChecked = true
        }
    }

    private fun saveConfig() {
        val mode = when {
            b.radioWhitelist.isChecked -> AccessMode.WHITELIST
            b.radioBlacklist.isChecked -> AccessMode.BLACKLIST
            else -> AccessMode.ALL
        }
        val uriText = b.saveDirText.text.toString()
        BotConfig.save(
            this,
            BotConfig(
                botToken = b.tokenInput.text.toString(),
                saveTreeUri = if (uriText == "Папка не выбрана" || uriText.startsWith("📁 ")) BotConfig.load(applicationContext).saveTreeUri else uriText,
                autoStart = b.autoStartCheck.isChecked,
                queueMode = b.queueModeCheck.isChecked,
                autoProcess = b.autoProcessCheck.isChecked,
                accessMode = mode,
                accessList = b.accessListInput.text.toString(),
                recognizeTracks = b.recognizeCheck.isChecked,
                findFullTrack = b.fullTrackCheck.isChecked,
                auddToken = b.auddTokenInput.text.toString(),
                replyStatus = BotConfig.load(applicationContext).replyStatus,
                updateRepo = b.updateRepoInput.text.toString(),
                cobaltApiUrl = b.cobaltUrlInput.text.toString(),
                cobaltApiKey = b.cobaltKeyInput.text.toString(),
            )
        )
    }
}
