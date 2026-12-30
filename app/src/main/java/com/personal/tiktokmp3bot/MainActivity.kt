package com.personal.tiktokmp3bot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.personal.tiktokmp3bot.databinding.ActivityMainBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private var pendingApkUrl: String = ""
    private var pendingVersion: String = ""

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            b.saveDirText.text = uri.toString()
            saveConfig()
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BotState.ensureLoaded(applicationContext)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        loadConfigToUi()
        b.versionText.text = "Текущая версия: ${BuildConfig.VERSION_NAME}"
        selectTab(isBasic = true)
        refreshBatteryStatus()

        b.tabBasic.setOnClickListener { selectTab(isBasic = true) }
        b.tabAdvanced.setOnClickListener { selectTab(isBasic = false) }

        b.pickFolderBtn.setOnClickListener { folderPicker.launch(null) }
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
        b.resetStatsBtn.setOnClickListener {
            BotState.resetStats(applicationContext)
            Toast.makeText(this, "Счётчики сброшены", Toast.LENGTH_SHORT).show()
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
                } else {
                    b.heroSubtitle.text = "Локальный сервис • без ограничений"
                    b.openTgBotBtn.visibility = View.GONE
                }
            }
        }
        lifecycleScope.launch {
            BotState.logs.collectLatest { entries ->
                b.logView.text = if (entries.isEmpty()) {
                    "Событий пока нет"
                } else {
                    entries.joinToString("\n") { "[${it.ts}] ${it.msg}" }
                }
            }
        }

        val cfg = BotConfig.load(this)
        if (cfg.autoStart && cfg.botToken.isNotBlank() && !BotState.running.value) {
            ensureNotifAndStart()
        }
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

    private fun updateExtraStats() {
        b.extraStatsText.text =
            "Распознано треков: ${BotState.recognizedCount.value} • В игноре: ${BotState.ignoredCount.value}"
    }

    private fun formatUptime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0) {
            "%dч %02dм".format(hours, mins)
        } else {
            "%02d:%02d".format(mins, secs)
        }
    }

    private fun selectTab(isBasic: Boolean) {
        b.screenBasic.visibility = if (isBasic) View.VISIBLE else View.GONE
        b.screenAdvanced.visibility = if (isBasic) View.GONE else View.VISIBLE
        b.statsGrid.visibility = if (isBasic) View.VISIBLE else View.GONE

        if (isBasic) {
            b.tabBasic.setBackgroundResource(R.drawable.bg_tab_active)
            b.tabBasic.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            b.tabBasic.setTypeface(null, Typeface.BOLD)

            b.tabAdvanced.setBackgroundColor(Color.TRANSPARENT)
            b.tabAdvanced.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            b.tabAdvanced.setTypeface(null, Typeface.NORMAL)
        } else {
            b.tabAdvanced.setBackgroundResource(R.drawable.bg_tab_active)
            b.tabAdvanced.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            b.tabAdvanced.setTypeface(null, Typeface.BOLD)

            b.tabBasic.setBackgroundColor(Color.TRANSPARENT)
            b.tabBasic.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            b.tabBasic.setTypeface(null, Typeface.NORMAL)
        }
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

    private fun loadConfigToUi() {
        val cfg = BotConfig.load(this)
        b.tokenInput.setText(cfg.botToken)
        b.saveDirText.text = cfg.saveTreeUri.ifBlank { "Папка не выбрана" }
        b.autoStartCheck.isChecked = cfg.autoStart
        b.recognizeCheck.isChecked = cfg.recognizeTracks
        b.auddTokenInput.setText(cfg.auddToken)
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
                saveTreeUri = if (uriText == "Папка не выбрана") "" else uriText,
                autoStart = b.autoStartCheck.isChecked,
                accessMode = mode,
                accessList = b.accessListInput.text.toString(),
                recognizeTracks = b.recognizeCheck.isChecked,
                auddToken = b.auddTokenInput.text.toString(),
                replyStatus = true,
                updateRepo = b.updateRepoInput.text.toString(),
            )
        )
    }
}
