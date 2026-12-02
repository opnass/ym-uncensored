package com.opnass.ymcompanion

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** «Где искать»: включить сайты, выбрать основной, добавить свой по шаблону {q}. Как в настройках расширения. */
class SitesActivity : Activity() {
    private val cDark = Color.rgb(20, 21, 26)
    private val cText = Color.rgb(230, 231, 234)
    private val cMuted = Color.rgb(139, 143, 156)
    private val cYellow = Color.rgb(255, 204, 0)

    private lateinit var listBox: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = s
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Где искать"
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(cDark)
        }
        col.addView(label("Где искать explicit-версию", 22f, cYellow, bold = true))
        col.addView(label("Включи сайты, на которых ищешь треки. Основной открывается кнопкой «Найти». " +
            "Можно добавить свой сайт: ссылка поиска, где вместо названия трека стоит {q}.", 13f, cMuted))

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listBox)

        col.addView(label("Свой сайт", 16f, cYellow, bold = true))
        val name = EditText(this).apply {
            hint = "Название (необязательно)"
            setTextColor(cText); setHintTextColor(cMuted)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val url = EditText(this).apply {
            hint = "https://example.com/search?q={q}"
            setTextColor(cText); setHintTextColor(cMuted)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        col.addView(name)
        col.addView(url)
        col.addView(Button(this).apply {
            text = "Добавить"
            isAllCaps = false
            setOnClickListener {
                if (Sites.addCustom(this@SitesActivity, name.text.toString(), url.text.toString())) {
                    name.setText(""); url.setText("")
                    render()
                } else {
                    Toast.makeText(this@SitesActivity, "Нужна ссылка http(s) с {q} на месте названия трека", Toast.LENGTH_LONG).show()
                }
            }
        })

        setContentView(ScrollView(this).apply { setBackgroundColor(cDark); addView(col) })
        render()
    }

    private fun render() {
        listBox.removeAllViews()
        val list = Sites.load(this)
        val def = Sites.defaultId(this)
        for (site in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val check = CheckBox(this).apply {
                text = site.name
                setTextColor(cText)
                isChecked = site.enabled
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, on ->
                    Sites.save(this@SitesActivity, Sites.load(this@SitesActivity).map { if (it.id == site.id) it.copy(enabled = on) else it })
                    render()
                }
            }
            row.addView(check)
            row.addView(RadioButton(this).apply {
                text = "основной"
                setTextColor(cMuted)
                isChecked = site.id == def
                isEnabled = site.enabled
                setOnClickListener { Sites.setDefault(this@SitesActivity, site.id); render() }
            })
            if (site.custom) {
                row.addView(Button(this).apply {
                    text = "✕"
                    setOnClickListener {
                        Sites.save(this@SitesActivity, Sites.load(this@SitesActivity).filter { it.id != site.id })
                        render()
                    }
                })
            }
            listBox.addView(row)
            listBox.addView(label(site.url, 11f, cMuted).apply { setPadding(dp(32), 0, 0, dp(4)) })
        }
    }
}
