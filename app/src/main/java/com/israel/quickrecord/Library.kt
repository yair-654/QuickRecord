package com.israel.quickrecord

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import org.json.JSONObject

/**
 * The recordings on the phone, grouped into sessions (one session = one
 * press of record, possibly saved as several pieces).
 *
 * File names: VID_<yyyyMMdd_HHmmss>[_<title>]_p<NN>.mp4, AUD_... .m4a.
 * Recordings from QuickRecord 1.x (VID_<stamp>.mp4) are shown too.
 */
object Library {

    data class Piece(
        val id: Long,
        val uri: Uri,
        val name: String,
        val sessionId: String,
        val index: Int,
        val isVideo: Boolean,
        val size: Long,
        val durationMs: Long,
        val dateTakenMs: Long,
        val modifiedMs: Long,
        val width: Int,
        val height: Int,
        val folder: String,
        /** Android counts the file as ours, so deleting it needs no question. */
        val isOurs: Boolean,
    )

    data class Session(
        val id: String,
        val pieces: List<Piece>,
        val record: SessionRecord?,
    ) {
        val isAudio get() = pieces.none { it.isVideo }
        val totalBytes get() = pieces.sumOf { it.size }
        val totalDurationMs get() = pieces.sumOf { it.durationMs }
        val title get() = record?.title
        val startedMs: Long
            get() = record?.startedMs?.takeIf { it > 0 }
                ?: pieces.minOfOrNull { it.dateTakenMs }?.takeIf { it > 0 }
                ?: parseStamp(id)
        val hasFingerprints get() = record != null && record.pieceHashes().isNotEmpty()
        val wasInterrupted get() = record?.status == "interrupted"
        /** Still being recorded or fingerprinted when the list was loaded: it can't be changed yet. */
        val isLive = RecordService.isLive(id)
    }

    private val NEW_NAME = Regex("^(VID|AUD)_(\\d{8}_\\d{6})(?:_[^.]*?)?_p(\\d+)\\.(mp4|m4a)$")
    private val OLD_NAME = Regex("^(VID|AUD)_(\\d{8}_\\d{6})(?:_F)?\\.(mp4|m4a)$")

    fun parseName(name: String): Pair<String, Int>? {
        NEW_NAME.matchEntire(name)?.let { return Pair(it.groupValues[2], it.groupValues[3].toInt()) }
        OLD_NAME.matchEntire(name)?.let { return Pair(it.groupValues[2], 1) }
        return null
    }

    fun pieceName(isVideo: Boolean, sessionId: String, index: Int, title: String?): String {
        val prefix = if (isVideo) "VID" else "AUD"
        val ext = if (isVideo) "mp4" else "m4a"
        val slug = slug(title)
        val mid = if (slug.isEmpty()) "" else "_$slug"
        return String.format(java.util.Locale.US, "%s_%s%s_p%02d.%s", prefix, sessionId, mid, index, ext)
    }

    /** Letters (any language), digits and dashes; safe in every file system. */
    fun slug(title: String?): String {
        if (title.isNullOrBlank()) return ""
        val sb = StringBuilder()
        for (ch in title.trim()) {
            when {
                ch.isLetterOrDigit() -> sb.append(ch)
                ch == ' ' || ch == '-' || ch == '_' -> if (sb.isNotEmpty() && sb.last() != '-') sb.append('-')
            }
        }
        return sb.toString().trim('-').take(40)
    }

    private fun parseStamp(id: String): Long = try {
        java.time.LocalDateTime.parse(id, java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
            .atZone(Times.zone()).toInstant().toEpochMilli()
    } catch (_: Exception) {
        0L
    }

    // ---- Loading ----

    fun loadSessions(context: Context): List<Session> {
        val pieces = (query(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true) ?: emptyList()) +
            (query(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false) ?: emptyList())
        return pieces.groupBy { it.sessionId }
            .map { (id, list) -> Session(id, list.sortedBy { it.index }, SessionRecord.load(context, id)) }
            .sortedByDescending { it.startedMs }
    }

    /** Every finished piece on the phone, or null if Android couldn't list them. */
    private fun listPieces(context: Context): List<Piece>? {
        val video = query(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true) ?: return null
        val audio = query(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false) ?: return null
        return video + audio
    }

    private fun query(context: Context, collection: Uri, video: Boolean): List<Piece>? {
        val cr = context.contentResolver
        val out = ArrayList<Piece>()
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        if (video) {
            projection += MediaStore.MediaColumns.WIDTH
            projection += MediaStore.MediaColumns.HEIGHT
        }
        val pattern = if (video) "VID\\_%" else "AUD\\_%"
        try {
            cr.query(
                collection, projection.toTypedArray(),
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\'", arrayOf(pattern), null
            ).use { c ->
                if (c == null) return null
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val parsed = parseName(name) ?: continue
                    val id = c.getLong(0)
                    out += Piece(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        name = name,
                        sessionId = parsed.first,
                        index = parsed.second,
                        isVideo = video,
                        size = c.getLong(2),
                        durationMs = c.getLong(3),
                        dateTakenMs = c.getLong(4),
                        modifiedMs = c.getLong(7) * 1000,
                        width = if (video) c.getInt(8) else 0,
                        height = if (video) c.getInt(9) else 0,
                        folder = c.getString(5) ?: "",
                        isOurs = c.getString(6) == context.packageName,
                    )
                }
            }
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_list_failed, e.message), e)
            return null
        }
        return out
    }

    // ---- Rename ----

    /**
     * Gives the session a title. The title is shown in the app, written into
     * the evidence record, and added to the file names (the fingerprints do
     * not change: they cover the content, not the name).
     */
    fun rename(context: Context, session: Session, title: String) {
        if (RecordService.isLive(session.id)) return // the recorder is still writing its record
        val cr = context.contentResolver
        val clean = title.trim().take(80)
        val record = session.record
        for (p in session.pieces) {
            if (!NEW_NAME.matches(p.name)) continue // leave 1.x names alone
            val newName = pieceName(p.isVideo, session.id, p.index, clean)
            if (newName == p.name) continue
            try {
                cr.update(p.uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }, null, null)
                record?.edit { j ->
                    val arr = j.getJSONArray("pieces")
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.optString("file") == p.name) o.put("file", newName)
                    }
                }
            } catch (e: Exception) {
                ErrorLog.problem(english(R.string.log_rename_failed, p.name, e.message), e)
            }
        }
        if (record != null) {
            record.edit { it.put("title", clean) }
            record.addEvent(System.currentTimeMillis(), if (clean.isEmpty()) "Title removed" else "Title set to \"$clean\"")
            record.save(context)
        }
    }

    // ---- Delete ----

    /**
     * Deletes the sessions' files, and the record of every session whose
     * files are all gone. Returns one system confirmation for any files
     * Android no longer counts as ours (for example after a reinstall), or
     * null. After the confirmation, call [deleteRecordsWithoutFiles].
     */
    fun delete(context: Context, sessions: List<Session>): PendingIntent? {
        val cr = context.contentResolver
        val needConfirm = ArrayList<Uri>()
        for (session in sessions) {
            if (RecordService.isLive(session.id)) continue
            for (p in session.pieces) {
                try {
                    cr.delete(p.uri, null, null)
                } catch (_: SecurityException) {
                    needConfirm += p.uri
                } catch (e: Exception) {
                    ErrorLog.problem(english(R.string.log_delete_failed, p.name, e.message), e)
                }
            }
        }
        deleteRecordsWithoutFiles(context, sessions.map { it.id })
        return if (needConfirm.isEmpty()) null else MediaStore.createDeleteRequest(cr, needConfirm)
    }

    /**
     * Deletes the records of these sessions, but only of those that have no
     * files left. A session that still has a file keeps its record, for
     * example because the user said no to Android's question.
     */
    fun deleteRecordsWithoutFiles(context: Context, ids: List<String>) {
        // A list that could not be read proves nothing: then keep every record.
        val remaining = listPieces(context) ?: return
        val withFiles = remaining.mapTo(HashSet()) { it.sessionId }
        for (id in ids) {
            if (id in withFiles || RecordService.isLive(id)) continue
            SessionRecord.load(context, id)?.deletePublic(context)
            SessionRecord.deleteLocal(context, id)
        }
    }

    // ---- Old recordings ----

    /** What "Delete old recordings" may delete: never unfinished or foreign ones. */
    fun oldRecordings(context: Context, days: Int, nowMs: Long = System.currentTimeMillis()): List<Session> =
        loadSessions(context).filter { s ->
            AutoDelete.isOld(s.startedMs, nowMs, days) && !s.isLive && s.pieces.all { it.isOurs }
        }

    /** Deletes old recordings if the user turned that on. Cheap to call often: it acts at most once a day. */
    fun autoDelete(context: Context) {
        val days = Prefs.autoDeleteDays
        if (days <= 0) return
        val now = System.currentTimeMillis()
        when (AutoDelete.step(AppState.autoDeleteCheckedMs, AppState.autoDeleteSkipped, now)) {
            AutoDelete.Step.WAIT -> return
            AutoDelete.Step.SKIP -> AppState.autoDeleteChecked(now, skipped = true)
            AutoDelete.Step.RUN -> {
                AppState.autoDeleteChecked(now, skipped = false)
                try {
                    val old = oldRecordings(context, days, now)
                    if (old.isEmpty()) return
                    delete(context, old)
                    ErrorLog.notice(english(R.string.log_old_deleted, Msg.englishCount(R.plurals.recordings, old.size), days))
                } catch (e: Exception) {
                    ErrorLog.problem(english(R.string.log_old_failed, e.message), e)
                }
            }
        }
    }

    // ---- Recovery after a crash ----

    fun storageReady(context: Context): Boolean = try {
        MediaStore.VOLUME_EXTERNAL_PRIMARY in MediaStore.getExternalVolumeNames(context)
    } catch (_: Exception) {
        false
    }

    /**
     * Finds pieces still marked "pending" from an earlier run (the app was
     * killed while recording), fingerprints and publishes them, and marks
     * their records as interrupted.
     */
    fun recoverInterrupted(context: Context) {
        val cr = context.contentResolver
        val cutoffSec = (App.processStartWallMs - 5_000) / 1000
        val touched = HashMap<String, SessionRecord>()
        for ((collection, pattern) in listOf(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "VID\\_%",
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "AUD\\_%",
        )) {
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\'")
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(pattern))
            }
            val found = ArrayList<Pair<Uri, String>>()
            try {
                cr.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
                    args, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getLong(2) >= cutoffSec) continue // belongs to a recording running now
                        found += Pair(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1) ?: "")
                    }
                }
            } catch (e: Exception) {
                ErrorLog.problem(english(R.string.log_look_failed, e.message), e)
            }
            for ((uri, name) in found) {
                val parsed = parseName(name) ?: continue // not one of ours
                try {
                    // Ask the file itself. Android's own list often still says
                    // 0 bytes here: it only looks at the size when a file is
                    // closed, which never happened if the phone died.
                    val size = cr.openFileDescriptor(uri, "r")?.use { it.statSize }
                        ?: throw IllegalStateException("the file can't be opened")
                    if (size == 0L) {
                        cr.delete(uri, null, null) // created, but nothing was ever written
                        continue
                    }
                    val hash = Evidence.sha256(cr, uri)
                    cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    val record = touched.getOrPut(parsed.first) {
                        SessionRecord.load(context, parsed.first) ?: SessionRecord.create(context, parsed.first, parseStamp(parsed.first), "unknown")
                    }
                    val prev = record.lastHash()
                    record.edit { j ->
                        j.getJSONArray("pieces").put(JSONObject()
                            .put("index", parsed.second)
                            .put("file", name)
                            .put("original_file", name)
                            .put("bytes", size)
                            .put("sha256", hash)
                            .put("previous_sha256", prev ?: JSONObject.NULL)
                            .put("sha256_computed", SessionRecord.moment(System.currentTimeMillis()))
                            .put("closed_cleanly", false)
                            .put("note", "QuickRecord was stopped by Android or crashed while this piece was being written. It was fingerprinted when the app next opened. It may not play, or may play only partly."))
                    }
                    ErrorLog.problem(english(R.string.log_cut_off, name))
                } catch (e: Exception) {
                    ErrorLog.problem(english(R.string.log_recover_one_failed, name, e.message), e)
                }
            }
        }
        // Records still "recording" from an earlier run.
        for (id in SessionRecord.allIds(context)) {
            if (touched.containsKey(id)) continue
            val r = SessionRecord.load(context, id) ?: continue
            if (r.status == "recording" && r.startedMs < App.processStartWallMs - 5_000) touched[id] = r
        }
        for (r in touched.values) {
            r.edit { it.put("status", "interrupted").put("end_reason", Msg(R.string.why_interrupted).english()) }
            r.save(context)
        }
    }

    fun thumbnail(context: Context, piece: Piece, w: Int, h: Int): android.graphics.Bitmap? = try {
        context.contentResolver.loadThumbnail(piece.uri, android.util.Size(w, h), null)
    } catch (_: Exception) {
        null
    }
}
