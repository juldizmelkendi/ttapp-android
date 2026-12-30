package com.personal.tiktokmp3bot

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.personal.tiktokmp3bot.databinding.ActivityMainBinding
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        loadConfigToUi()
        b.versionText.text = "Текущая версия: ${BuildConfig.VERSION_NAME}"

        b.tabBasic.setOnClickListener {
            b.screenBasic.visibility = View.VISIBLE
            b.screenAdvanced.visibility = View.GONE
        }
        b.tabAdvanced.setOnClickListener {
            b.screenBasic.visibility = View.GONE
            b.screenAdvanced.visibility = View.VISIBLE
        }

        b.pickFolderBtn.setOnClickListener { folderPicker.launch(null) }
        b.saveBtn.setOnClickListener {
            saveConfig()
            Toast.makeText(this, "Настройки сохранены", Toast.LENGTH_SHORT).show()
        }
        b.toggleBotBtn.setOnClickListener {
            saveConfig()
            if (BotState.running.value) {
                val i = Intent(this, BotForegroundService::class.java).setAction(BotForegroundService.ACTION_STOP)
                startService(i)
            } else {
                ContextCompat.startForegroundService(this, Intent(this, BotForegroundService::class.java))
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
            BotState.running.collectLatest { isOn ->
                b.toggleBotBtn.text = if (isOn) "Остановить бота" else "Запустить бота"
                b.statusText.text = if (isOn) "Онлайн" else "Остановлен"
            }
        }
        lifecycleScope.launch {
            BotState.botUsername.collectLatest { uname ->
                if (uname.isNotBlank()) {
                    b.openTgBotBtn.text = "✈️ Открыть @$uname в Telegram"
                    b.openTgBotBtn.visibility = View.VISIBLE
                } else {
                    b.openTgBotBtn.visibility = View.GONE
                }
            }
        }
        lifecycleScope.launch {
            BotState.logs.collectLatest { entries ->
                b.logView.text = entries.joinToString("\n") { "[${it.ts}] ${it.msg}" }
            }
        }

        // Автозапуск при открытии приложения, если галочка включена
        val cfg = BotConfig.load(this)
        if (cfg.autoStart && cfg.botToken.isNotBlank() && !BotState.running.value) {
            ContextCompat.startForegroundService(this, Intent(this, BotForegroundService::class.java))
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
