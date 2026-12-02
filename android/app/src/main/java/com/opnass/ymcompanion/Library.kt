package com.opnass.ymcompanion

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject

/** Файл библиотеки. id — content:// адрес файла в выбранной папке. */
data class Track(
    val uri: String,
    val name: String,
    val title: String,
    val artists: String,
    val durationMs: Long,
) {
    fun candidate() = Matcher.Candidate(uri, title, artists, durationMs)
}

/**
 * Библиотека — аудиофайлы из папки, которую выбрал пользователь (Storage Access Framework).
 * Исполнитель и название берутся из тегов файла, иначе из имени. Список кэшируется в настройках,
 * чтобы сопоставление работало мгновенно, без чтения диска на каждой смене трека.
 */
object Library {
    private const val PREFS = "library"
    private const val MAX_DEPTH = 3

    @Volatile var tracks: List<Track> = emptyList()
        private set

    fun folderUri(ctx: Context): Uri? =
        ctx.getSharedPreferences(PREFS, 0).getString("folder", null)?.let(Uri::parse)

    /** Режим «вся музыка телефона» — файлы берутся из системной медиатеки (MediaStore). */
    fun allMusic(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, 0).getBoolean("all", false)

    fun setAllMusic(ctx: Context) {
        ctx.getSharedPreferences(PREFS, 0).edit().putBoolean("all", true).remove("folder").apply()
    }

    fun hasSource(ctx: Context): Boolean = allMusic(ctx) || folderUri(ctx) != null

    fun sourceName(ctx: Context): String? = if (allMusic(ctx)) "вся музыка телефона" else folderName(ctx)

    fun folderName(ctx: Context): String? = folderUri(ctx)?.let { uri ->
        runCatching { DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').ifEmpty { "корень" } }.getOrNull()
    }

    fun setFolder(ctx: Context, uri: Uri) {
        ctx.getSharedPreferences(PREFS, 0).edit().putString("folder", uri.toString()).putBoolean("all", false).apply()
    }

    fun load(ctx: Context) {
        val raw = ctx.getSharedPreferences(PREFS, 0).getString("tracks", null) ?: return
        tracks = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Track(o.getString("uri"), o.getString("name"), o.getString("title"), o.getString("artists"), o.optLong("durationMs"))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, list: List<Track>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("uri", it.uri).put("name", it.name).put("title", it.title)
                .put("artists", it.artists).put("durationMs", it.durationMs))
        }
        ctx.getSharedPreferences(PREFS, 0).edit().putString("tracks", arr.toString()).apply()
    }

    /** Пересканировать папку. Долго на больших папках — вызывать не из главного потока. */
    fun scan(ctx: Context): Int {
        if (allMusic(ctx)) return scanMediaStore(ctx)
        val tree = folderUri(ctx) ?: return 0
        val known = tracks.associateBy { it.uri }
        val out = mutableListOf<Track>()
        fun walk(docId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: ""
                    val mime = c.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth > 0) walk(id, depth - 1)
                    } else if (Matcher.isAudio(name, mime)) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                        // уже прочитанный файл заново не открываем
                        out += known[uri] ?: readTrack(ctx, Uri.parse(uri), name)
                    }
                }
            }
        }
        runCatching { walk(DocumentsContract.getTreeDocumentId(tree), MAX_DEPTH) }
            .onFailure { Journal.add("не удалось прочитать папку: ${it.message}") }
        tracks = out
        save(ctx, out)
        return out.size
    }

    /** Все аудиофайлы, которые видит система (Download, Music и т. д.). Нужен доступ к аудио. */
    private fun scanMediaStore(ctx: Context): Int {
        val out = mutableListOf<Track>()
        val cols = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
        )
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        runCatching {
            ctx.contentResolver.query(base, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: continue
                    if (!Matcher.isAudio(name, "audio/")) continue
                    val (nameArtist, nameTitle) = Matcher.parseName(name)
                    // MediaStore подставляет имя файла в TITLE и «<unknown>» в ARTIST, если тегов нет
                    val tagTitle = Matcher.cleanTag(c.getString(2))
                    val tagArtist = Matcher.cleanTag(c.getString(3)).takeUnless { it == "<unknown>" } ?: ""
                    val noTags = tagTitle.isEmpty() || tagTitle == name.substringBeforeLast('.')
                    val title = if (noTags) nameTitle else tagTitle
                    val artist = if (tagArtist.isNotEmpty()) tagArtist else nameArtist
                    val uri = android.content.ContentUris.withAppendedId(base, id).toString()
                    out += Track(uri, name, title, artist, c.getLong(4))
                }
            }
        }.onFailure { Journal.add("не удалось прочитать медиатеку: ${it.message}") }
        tracks = out
        save(ctx, out)
        return out.size
    }

    private fun readTrack(ctx: Context, uri: Uri, name: String): Track {
        val (nameArtist, nameTitle) = Matcher.parseName(name)
        var title = nameTitle
        var artist = nameArtist
        var duration = 0L
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            Matcher.cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)).takeIf { it.isNotEmpty() }?.let { title = it }
            Matcher.cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)).takeIf { it.isNotEmpty() }?.let { artist = it }
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            // битый файл или без тегов — остаются данные из имени
        } finally {
            runCatching { mmr.release() }
        }
        return Track(uri.toString(), name, title, artist, duration)
    }

    fun match(title: String, artists: String, durationMs: Long): Pair<Track?, String> {
        val target = Matcher.Target(title, artists, durationMs)
        // Сравниваем дважды: по тегам файла и по его имени — теги бывают кривыми
        // (другая кодировка, «Track 01», лишние приписки), а имя файла часто вернее.
        val byTags = Matcher.findMatch(tracks.map { it.candidate() }, target)
        val byName = Matcher.findMatch(tracks.map { t ->
            val (a, n) = Matcher.parseName(t.name)
            Matcher.Candidate(t.uri, n, a, t.durationMs)
        }, target)
        val res = when {
            byTags.candidate != null && byName.candidate != null -> if (byName.score > byTags.score) byName else byTags
            byTags.candidate != null -> byTags
            byName.candidate != null -> byName
            else -> if (byName.score > byTags.score) byName else byTags
        }
        val track = res.candidate?.let { c -> tracks.firstOrNull { it.uri == c.id } }
        if (track != null) return track to res.reason
        val near = (res.nearest)?.let { c -> tracks.firstOrNull { it.uri == c.id }?.name }
        return null to (if (near != null) "${res.reason}, ближе всего: $near" else res.reason)
    }
}
