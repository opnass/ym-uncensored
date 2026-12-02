package com.opnass.ymcompanion

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Экран прототипа: три шага настройки, состояние и журнал событий.
 * Сделан на стандартных виджетах Android, без библиотек — чтобы сборка была простой.
 */
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var btnAccess: Button
    private lateinit var btnBattery: Button
    private lateinit var btnFolder: Button
    private lateinit var btnAll: Button
    private lateinit var switch: Switch
    private lateinit var btnFind: Button
    private lateinit var missingBox: LinearLayout
    private var missingSig = ""

    private val cDark = Color.rgb(20, 21, 26)
    private val cText = Color.rgb(230, 231, 234)
    private val cMuted = Color.rgb(139, 143, 156)
    private val cYellow = Color.rgb(255, 204, 0)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.ensure(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(cDark)
        }
        fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            this.text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            this.text = s
            isAllCaps = false
            setOnClickListener { onClick() }
        }

        col.addView(label("YM Companion", 24f, cYellow, bold = true))
        col.addView(label("Своя explicit-версия вместо цензурной в приложении Яндекс Музыки. Само приложение не меняется.", 14f, cMuted))

        status = label("", 15f, cText)
        col.addView(status)

        btnAccess = button("1. Дать доступ к уведомлениям") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        col.addView(btnAccess)
        col.addView(label(
            "Если переключатель серый и «ограничен»: Настройки → Приложения → YM Companion → ⋮ → " +
                "«Разрешить ограниченные настройки», потом снова этот шаг.", 12f, cMuted))

        btnAll = button("2. Взять всю музыку телефона") { askAllMusic() }
        col.addView(btnAll)
        btnFolder = button("…или выбрать одну папку") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
        }
        col.addView(btnFolder)
        col.addView(button("Пересканировать папку") { rescan() })

        btnBattery = button("3. Разрешить работу в фоне") { askBattery() }
        col.addView(btnBattery)
        col.addView(label(
            "Samsung: ещё Настройки → Приложения → YM Companion → Батарея → «Без ограничений».", 12f, cMuted))

        switch = Switch(this).apply {
            this.text = "Подменять треки"
            setTextColor(cText)
            textSize = 16f
            isChecked = Engine.enabled(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Engine.setEnabled(this@MainActivity, on) }
            setPadding(0, dp(12), 0, dp(12))
        }
        col.addView(switch)

        // ---- автопоиск explicit-версии (как в расширении) ----
        col.addView(label("Поиск explicit-версии", 16f, cYellow, bold = true))
        btnFind = button("Найти текущий трек") {
            if (!Sites.open(this, Engine.yandexArtist, Engine.yandexTitle)) {
                Toast.makeText(this, "Включи хотя бы один сайт в «Где искать»", Toast.LENGTH_SHORT).show()
            }
        }
        col.addView(btnFind)
        col.addView(button("Где искать…") { startActivity(Intent(this, SitesActivity::class.java)) })
        col.addView(Switch(this).apply {
            this.text = "Предлагать поиск в уведомлении, если своей версии нет"
            setTextColor(cText)
            textSize = 14f
            isChecked = Engine.searchNotifEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Engine.setSearchNotif(this@MainActivity, on) }
            setPadding(0, dp(8), 0, dp(8))
        })
        col.addView(label("Скачанные файлы подхватываются сами (режим «вся музыка телефона»).", 12f, cMuted))
        col.addView(label("Треки без файла", 16f, cYellow, bold = true))
        missingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(missingBox)

        col.addView(label("Журнал", 16f, cYellow, bold = true))
        log = label("", 12f, cText).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        col.addView(log)

        setContentView(ScrollView(this).apply { setBackgroundColor(cDark); addView(col) })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        if (Library.hasSource(this)) rescan(quiet = true)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacksAndMessages(null)
    }

    private fun hasListenerAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.contains(packageName)
    }

    private fun batteryFree(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun refresh() {
        val access = hasListenerAccess()
        val folder = Library.sourceName(this)
        val sb = StringBuilder()
        sb.append(if (access) "✓ доступ к уведомлениям\n" else "✗ нет доступа к уведомлениям — шаг 1\n")
        sb.append(if (Engine.connected) "✓ компаньон подключён\n" else "… компаньон ждёт доступа\n")
        sb.append(if (folder != null) "✓ источник: $folder, файлов: ${Library.tracks.size}\n" else "✗ музыка не выбрана — шаг 2\n")
        sb.append(if (batteryFree()) "✓ работа в фоне разрешена\n" else "! фон ограничен — шаг 3\n")
        sb.append("\nЯндекс Музыка: ${Engine.yandexState}\n")
        if (Engine.yandexTitle.isNotBlank()) sb.append("В Яндексе: ${Engine.yandexArtist} — ${Engine.yandexTitle}\n")
        Engine.playing?.let { sb.append("Играет своя версия: ${it.name}\n") }
        status.text = sb.toString()
        btnAccess.visibility = if (access) View.GONE else View.VISIBLE
        btnBattery.visibility = if (batteryFree()) View.GONE else View.VISIBLE
        btnAll.visibility = if (Library.allMusic(this)) View.GONE else View.VISIBLE
        btnFolder.text = if (Library.folderUri(this) != null) "Сменить папку с музыкой" else "…или выбрать одну папку"
        val cur = Engine.yandexTitle
        btnFind.visibility = if (cur.isNotBlank() && Engine.playing == null) View.VISIBLE else View.GONE
        btnFind.text = "Найти «${listOf(Engine.yandexArtist, cur).filter { it.isNotBlank() }.joinToString(" — ")}» на ${Sites.ordered(this).firstOrNull()?.name ?: "—"}"
        renderMissing()
        log.text = Journal.text()
        ui.postDelayed({ refresh() }, 1000)
    }

    /** Список «Треки без файла»: перестраиваем, только когда он изменился. */
    private fun renderMissing() {
        val items = Missing.list(this)
        val sig = items.joinToString("|") { it.key + ":" + it.count }
        if (sig == missingSig) return
        missingSig = sig
        missingBox.removeAllViews()
        if (items.isEmpty()) {
            missingBox.addView(TextView(this).apply {
                text = "Пока пусто: сюда попадают треки из Яндекса, для которых нет своей версии."
                textSize = 12f
                setTextColor(cMuted)
            })
            return
        }
        for (m in items.take(30)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = (if (m.artists.isBlank()) m.title else "${m.artists} — ${m.title}") +
                    (if (m.count > 1) "  ×${m.count}" else "")
                textSize = 13f
                setTextColor(cText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Button(this).apply {
                text = "Найти"
                isAllCaps = false
                setOnClickListener { _ -> Sites.open(this@MainActivity, m.artists, m.title) }
            })
            row.addView(Button(this).apply {
                text = "✕"
                setOnClickListener { _ -> Missing.hide(this@MainActivity, m.key); missingSig = ""; renderMissing() }
            })
            missingBox.addView(row)
        }
        missingBox.addView(Button(this).apply {
            text = "Очистить список"
            isAllCaps = false
            setOnClickListener { Missing.clear(this@MainActivity); missingSig = ""; renderMissing() }
        })
    }

    private fun rescan(quiet: Boolean = false) {
        if (!Library.hasSource(this)) {
            Toast.makeText(this, "Сначала выбери музыку — шаг 2", Toast.LENGTH_SHORT).show()
            return
        }
        if (!quiet) Toast.makeText(this, "Сканирую музыку…", Toast.LENGTH_SHORT).show()
        val ctx = applicationContext
        Thread {
            val n = Library.scan(ctx)
            Journal.add("библиотека: файлов $n")
            runOnUiThread {
                if (!quiet) Toast.makeText(this, "Файлов в библиотеке: $n", Toast.LENGTH_SHORT).show()
                Engine.recheck()
            }
        }.start()
    }

    private val audioPerm: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun askAllMusic() {
        if (checkSelfPermission(audioPerm) == PackageManager.PERMISSION_GRANTED) {
            Library.setAllMusic(this)
            rescan()
        } else {
            requestPermissions(arrayOf(audioPerm), REQ_AUDIO)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                Library.setAllMusic(this)
                rescan()
            } else {
                Toast.makeText(this, "Без доступа к музыке можно выбрать одну папку", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FOLDER && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Journal.add("не удалось сохранить доступ к папке: ${e.message}")
            }
            Library.setFolder(this, uri)
            rescan()
        }
    }

    companion object {
        private const val REQ_FOLDER = 10
        private const val REQ_NOTIF = 11
        private const val REQ_AUDIO = 12
    }
}
