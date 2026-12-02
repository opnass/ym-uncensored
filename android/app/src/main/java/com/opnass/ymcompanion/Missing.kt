package com.opnass.ymcompanion

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * «Треки без файла» — что звучало в Яндексе, а своей версии нет. Как в расширении:
 * отсюда ищут explicit-версию, ненужное скрывают. Найденный файл убирает трек из списка сам.
 */
object Missing {
    data class Item(val key: String, val artists: String, val title: String, val count: Int, val last: Long)

    private const val PREFS = "missing"
    private const val LIMIT = 100

    @Synchronized
    fun list(ctx: Context): List<Item> {
        val raw = ctx.getSharedPreferences(PREFS, 0).getString("list", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Item(o.getString("key"), o.getString("artists"), o.getString("title"), o.optInt("count", 1), o.optLong("last"))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, items: List<Item>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("key", it.key).put("artists", it.artists).put("title", it.title)
                .put("count", it.count).put("last", it.last))
        }
        ctx.getSharedPreferences(PREFS, 0).edit().putString("list", arr.toString()).apply()
    }

    private fun hidden(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS, 0).getStringSet("hidden", emptySet()) ?: emptySet()

    /** Трек прозвучал, своей версии нет. */
    @Synchronized
    fun note(ctx: Context, artists: String, title: String) {
        val key = Matcher.key(title, artists)
        if (key in hidden(ctx)) return
        val items = list(ctx).toMutableList()
        val old = items.firstOrNull { it.key == key }
        items.removeAll { it.key == key }
        items.add(0, Item(key, artists, title, (old?.count ?: 0) + 1, System.currentTimeMillis()))
        save(ctx, items.take(LIMIT))
    }

    /** Своя версия нашлась — из списка убрать. */
    @Synchronized
    fun found(ctx: Context, artists: String, title: String) {
        val key = Matcher.key(title, artists)
        val items = list(ctx)
        if (items.any { it.key == key }) save(ctx, items.filter { it.key != key })
    }

    /** Убрать из списка насовсем («не интересно»). */
    @Synchronized
    fun hide(ctx: Context, key: String) {
        val prefs = ctx.getSharedPreferences(PREFS, 0)
        prefs.edit().putStringSet("hidden", hidden(ctx) + key).apply()
        save(ctx, list(ctx).filter { it.key != key })
    }

    @Synchronized
    fun clear(ctx: Context) = save(ctx, emptyList())

    /** После пересканирования библиотеки — убрать треки, для которых теперь есть файл. */
    @Synchronized
    fun prune(ctx: Context) {
        val items = list(ctx)
        val left = items.filter { Library.match(it.title, it.artists, 0).first == null }
        if (left.size != items.size) save(ctx, left)
    }
}
