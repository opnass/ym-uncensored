package com.opnass.ymcompanion

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Где искать explicit-версию трека — порт sites.js из расширения.
 * Встроены только официальные магазины, где трек можно купить файлом. Пользователь сам
 * включает нужные, выбирает основной и может добавить свой сайт по шаблону {q}.
 */
object Sites {
    data class Site(
        val id: String,
        val name: String,
        val url: String,
        val enabled: Boolean,
        val custom: Boolean = false,
    )

    val DEFAULTS = listOf(
        Site("bandcamp", "Bandcamp", "https://bandcamp.com/search?q={q}&item_type=t", true),
        Site("itunes", "Apple / iTunes", "https://music.apple.com/search?term={q}", true),
        Site("qobuz", "Qobuz", "https://www.qobuz.com/us-en/search?q={q}", true),
        Site("7digital", "7digital", "https://us.7digital.com/search?q={q}", false),
        Site("amazon", "Amazon Music", "https://www.amazon.com/s?k={q}&i=digital-music", false),
        Site("beatport", "Beatport", "https://www.beatport.com/search?q={q}", false),
    )

    private const val PREFS = "sites"

    private val SITE_MARK = Regex("\\(\\s*(?:[\\w-]+\\.)+[a-z]{2,6}\\s*\\)", RegexOption.IGNORE_CASE)
    private val CENSOR_MARK = Regex("[(\\[]\\s*(?:clean|censored|radio edit|edited|explicit)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")

    /** Пометки сайтов-источников и цензуры мешают поиску в магазине — убираем их. */
    fun cleanQuery(artists: String, title: String): String {
        fun strip(s: String) = CENSOR_MARK.replace(SITE_MARK.replace(s, " "), " ").replace(SPACES, " ").trim()
        return listOf(strip(artists), strip(title)).filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun buildUrl(site: Site, artists: String, title: String): String =
        site.url.replace("{q}", Uri.encode(cleanQuery(artists, title)))

    /** Ссылка с шаблоном должна быть http(s) и содержать {q}. */
    fun validTemplate(url: String): Boolean =
        Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(url.trim()) && url.contains("{q}")

    /** Сохранённый список + новые встроенные, которых в нём ещё нет. */
    fun load(ctx: Context): List<Site> {
        val raw = ctx.getSharedPreferences(PREFS, 0).getString("list", null)
        val list = mutableListOf<Site>()
        if (raw != null) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list += Site(o.getString("id"), o.getString("name"), o.getString("url"),
                        o.optBoolean("enabled", true), o.optBoolean("custom", false))
                }
            }
        }
        if (list.isEmpty()) list += DEFAULTS
        // встроенные сайты не удаляются, только выключаются — поэтому недостающий значит новый
        for (d in DEFAULTS) if (list.none { it.id == d.id }) list += d
        return list
    }

    fun save(ctx: Context, list: List<Site>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)
                .put("enabled", it.enabled).put("custom", it.custom))
        }
        ctx.getSharedPreferences(PREFS, 0).edit().putString("list", arr.toString()).apply()
    }

    fun defaultId(ctx: Context): String? {
        val list = load(ctx)
        val saved = ctx.getSharedPreferences(PREFS, 0).getString("default", null)
        return if (list.any { it.id == saved && it.enabled }) saved else list.firstOrNull { it.enabled }?.id
    }

    fun setDefault(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREFS, 0).edit().putString("default", id).apply()
    }

    /** Включённые сайты, основной — первым. */
    fun ordered(ctx: Context): List<Site> {
        val def = defaultId(ctx)
        return load(ctx).filter { it.enabled }.sortedBy { if (it.id == def) 0 else 1 }
    }

    fun addCustom(ctx: Context, name: String, url: String): Boolean {
        if (!validTemplate(url)) return false
        val list = load(ctx).toMutableList()
        list += Site("custom-" + System.currentTimeMillis(), name.ifBlank { Uri.parse(url).host ?: "Свой сайт" }, url.trim(), true, true)
        save(ctx, list)
        return true
    }

    /** Открыть поиск трека на сайте (или на основном, если не указан). */
    fun open(ctx: Context, artists: String, title: String, site: Site? = null): Boolean {
        val s = site ?: ordered(ctx).firstOrNull() ?: return false
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(buildUrl(s, artists, title)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }
}
