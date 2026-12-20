package com.israel.quickrecord

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The evidence record of one recording session: when, where, with what, and
 * the SHA-256 fingerprint of every piece, each chained to the one before.
 *
 * Two copies are kept: a private one inside the app (the one the app trusts)
 * and a public copy as Documents/<folder>/REC_<session>.json, so the record
 * can be found and handed over without the app.
 */
class SessionRecord private constructor(val id: String, private val j: JSONObject) {

    @Synchronized
    fun edit(block: (JSONObject) -> Unit) = block(j)

    @Synchronized
    fun <T> read(block: (JSONObject) -> T): T = block(j)

    /** The record as handed over: without the app's own bookkeeping. */
    @Synchronized
    fun publicJson(): JSONObject = JSONObject(j.toString()).apply { remove(INTERNAL) }

    val title: String? get() = read { it.optString("title").takeIf { t -> t.isNotBlank() } }
    val status: String get() = read { it.optString("status") }
    val startedMs: Long get() = read { it.optJSONObject("started")?.optLong("epoch_ms") ?: 0L }

    fun addEvent(ms: Long, what: String) = edit {
        it.getJSONArray("events").put(JSONObject().put("utc", Times.utc(ms)).put("local", Times.local(ms)).put("event", what))
    }

    fun addNote(text: String) = edit { it.getJSONArray("notes").put(text) }

    /** SHA-256 of the last piece written so far, or null. */
    fun lastHash(): String? = recordedPieces().lastOrNull()?.sha256

    /** The pieces as this record lists them, in the order they were recorded. */
    fun recordedPieces(): List<PieceCheck.Recorded> = read {
        fun text(o: JSONObject, key: String): String? {
            if (o.isNull(key)) return null
            return o.optString(key).takeIf { s -> s.isNotEmpty() && s != "null" }
        }
        val arr = it.getJSONArray("pieces")
        List(arr.length()) { i ->
            val p = arr.getJSONObject(i)
            val file = p.optString("file")
            PieceCheck.Recorded(p.optInt("index"), file, text(p, "original_file") ?: file, text(p, "sha256"), text(p, "previous_sha256"))
        }
    }

    fun pieceHashes(): Map<String, String> {
        val out = HashMap<String, String>()
        for (p in recordedPieces()) {
            val hash = p.sha256 ?: continue
            out[p.file] = hash
            out[p.originalFile] = hash
        }
        return out
    }

    internal var publicUri: Uri?
        get() = internalUri("public_uri")
        set(v) = setInternalUri("public_uri", v)

    private var signatureUri: Uri?
        get() = internalUri("signature_uri")
        set(v) = setInternalUri("signature_uri", v)

    private fun internalUri(key: String): Uri? =
        read { it.optJSONObject(INTERNAL)?.optString(key)?.takeIf { s -> s.isNotEmpty() }?.let(Uri::parse) }

    private fun setInternalUri(key: String, v: Uri?) = edit {
        val o = it.optJSONObject(INTERNAL) ?: JSONObject().also { n -> it.put(INTERNAL, n) }
        o.put(key, v?.toString() ?: "")
    }

    companion object {
        private const val INTERNAL = "_app"

        private fun dir(context: Context) = File(context.filesDir, "records").apply { mkdirs() }
        private fun file(context: Context, id: String) = File(dir(context), "$id.json")

        fun exists(context: Context, id: String) = file(context, id).exists()

        fun load(context: Context, id: String): SessionRecord? = try {
            val f = file(context, id)
            if (f.exists()) SessionRecord(id, JSONObject(f.readText())) else null
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_read_record, id, e.message), e)
            null
        }

        fun allIds(context: Context): List<String> =
            dir(context).listFiles()?.filter { it.name.endsWith(".json") }?.map { it.name.removeSuffix(".json") } ?: emptyList()

        fun deleteLocal(context: Context, id: String) {
            file(context, id).delete()
        }

        fun create(context: Context, id: String, startedMs: Long, source: String): SessionRecord {
            val zoneNow = ZonedDateTime.now(Times.zone())
            val cr = context.contentResolver
            val j = JSONObject()
                .put("format", "QuickRecord evidence record")
                .put("format_version", 1)
                .put("session", id)
                .put("title", "")
                .put("status", "recording")
                .put("started", moment(startedMs).put("elapsed_realtime_ms", SystemClock.elapsedRealtime()))
                .put("start_source", source)
                .put("timezone", JSONObject()
                    .put("id", Times.zone().id)
                    .put("utc_offset", zoneNow.offset.id))
                .put("clock", JSONObject()
                    .put("automatic_time", Settings.Global.getInt(cr, Settings.Global.AUTO_TIME, 0) == 1)
                    .put("automatic_timezone", Settings.Global.getInt(cr, Settings.Global.AUTO_TIME_ZONE, 0) == 1))
                .put("device", JSONObject()
                    .put("manufacturer", Build.MANUFACTURER)
                    .put("model", Build.MODEL)
                    .put("device", Build.DEVICE)
                    .put("os_build", Build.DISPLAY)
                    .put("os_fingerprint", Build.FINGERPRINT)
                    .put("android_version", Build.VERSION.RELEASE)
                    .put("security_patch", Build.VERSION.SECURITY_PATCH))
                .put("app", appInfo(context))
                .put("events", JSONArray())
                .put("pieces", JSONArray())
                .put("notes", JSONArray()
                    .put("All times are in ISO 8601 format and given twice: in UTC (ending in Z) and in the phone's local time with its offset from UTC. epoch_ms is milliseconds since 1970-01-01 UTC.")
                    .put("Each SHA-256 value was computed on the phone by QuickRecord right after the piece was closed and before any other app could see it. If a file still has the same SHA-256 today, it has not been changed by even one byte.")
                    .put("previous_sha256 links each piece to the one before it, so a missing, swapped or reordered piece can be noticed.")
                    .put("container_creation_time_utc is the creation time inside the file: the moment the piece began, in UTC, to the second, as the MP4 format (ISO/IEC 14496-12) requires. QuickRecord set it when the piece was closed, before computing its SHA-256. Some players show it without converting to local time."))
            return SessionRecord(id, j)
        }

        fun moment(ms: Long): JSONObject =
            JSONObject().put("utc", Times.utc(ms)).put("local", Times.local(ms)).put("epoch_ms", ms)

        fun appInfo(context: Context): JSONObject = try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            JSONObject().put("name", "QuickRecord").put("package", context.packageName)
                .put("version", pi.versionName).put("version_code", pi.longVersionCode)
        } catch (_: Exception) {
            JSONObject().put("name", "QuickRecord")
        }
    }

    // ---- Saving ----

    /** Writes both copies. Call from a background thread. */
    fun save(context: Context) {
        val certificate = Signer.certificateSha256()
        if (certificate != null) edit {
            it.put("signature", JSONObject()
                .put("file", "REC_$id.json.sig")
                .put("algorithm", Signer.ALGORITHM)
                .put("certificate_sha256", certificate)
                .put("note", "A separate file signs this whole file with a key kept in the phone's secure hardware. The certificate is in every evidence export."))
        }
        savePrivate(context)
        writePublic(context)
    }

    private fun savePrivate(context: Context) {
        val text: String = read { it.toString(2) }
        try {
            val f = file(context, id)
            val tmp = File(f.parentFile, "$id.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.writeText(text)
                tmp.delete()
            }
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_save_record, id, e.message), e)
        }
    }

    /** The record exactly as it is handed over. */
    fun publicBytes(): ByteArray = publicJson().toString(2).toByteArray()

    private fun writePublic(context: Context) {
        val cr = context.contentResolver
        val body = publicBytes()
        try {
            val uri = writeOrCreate(cr, publicUri, "REC_$id.json", "application/json", body) ?: return
            val signature = Signer.sign(body)
            val sigUri = if (signature == null) signatureUri
                else writeOrCreate(cr, signatureUri, "REC_$id.json.sig", "application/octet-stream", signature)
            if (uri != publicUri || sigUri != signatureUri) {
                // Remember where they went (private copy only).
                publicUri = uri
                signatureUri = sigUri
                savePrivate(context)
            }
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_public_record, id, e.message), e)
        }
    }

    /** Writes into [existing], or into a new file if there is none yet or the user deleted it. */
    private fun writeOrCreate(cr: ContentResolver, existing: Uri?, name: String, mime: String, body: ByteArray): Uri? {
        if (existing != null && writeTo(cr, existing, body)) return existing
        val created = insertPublic(cr, name, mime) ?: return null
        return created.takeIf { writeTo(cr, it, body) }
    }

    /**
     * Whether the copy in Documents still says the same as the app's own:
     * null when there is no readable copy to compare.
     */
    fun publicCopyUnchanged(context: Context): Boolean? {
        val uri = publicUri ?: return null
        return try {
            val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: return null
            text == publicBytes().decodeToString() || sameJson(text)
        } catch (_: Exception) {
            null
        }
    }

    private fun sameJson(text: String): Boolean = try {
        // Both through the same reader, so only real differences count.
        JSONObject(text).toString() == JSONObject(publicJson().toString()).toString()
    } catch (_: Exception) {
        false
    }

    private fun writeTo(cr: ContentResolver, uri: Uri, body: ByteArray): Boolean = try {
        val os = cr.openOutputStream(uri, "wt")
        if (os == null) false else {
            os.use { it.write(body) }
            true
        }
    } catch (_: Exception) {
        false
    }

    private fun insertPublic(cr: ContentResolver, name: String, mime: String): Uri? {
        val folder = Prefs.folder
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/" + folder)
        }
        return try {
            cr.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        } catch (_: Exception) {
            // Fall back to Download/, which every app may write to.
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + folder)
            try {
                cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } catch (e: Exception) {
                ErrorLog.problem(english(R.string.log_no_place, e.message), e)
                null
            }
        }
    }

    /** Removes the public copy (used when the recording is deleted). */
    fun deletePublic(context: Context) {
        for (uri in listOfNotNull(publicUri, signatureUri)) {
            try {
                context.contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
        }
    }
}

object Evidence {

    fun sha256(cr: ContentResolver, uri: Uri, onBytes: ((Long) -> Unit)? = null): String =
        cr.openInputStream(uri)?.use { sha256(it, onBytes) } ?: throw IllegalStateException("Cannot open $uri")

    fun sha256(input: InputStream, onBytes: ((Long) -> Unit)? = null): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
            onBytes?.invoke(n.toLong())
        }
        return hex(md.digest())
    }

    fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    /** The creation time inside an MP4 file, in epoch milliseconds, or null if it can't be read. */
    fun mp4CreationTimeMs(cr: ContentResolver, uri: Uri): Long? = try {
        cr.openFileDescriptor(uri, "r")?.let { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { Mp4Dates.read(it.channel) }
        }
    } catch (_: Exception) {
        null
    }

    /** Dates a just closed piece by the moment it began. Only ever called before it's fingerprinted. */
    fun dateFromStart(cr: ContentResolver, uri: Uri, startedMs: Long) {
        try {
            cr.openFileDescriptor(uri, "rw")?.use { pfd ->
                // Two views of the same open file; closing pfd closes both.
                Mp4Dates.write(FileInputStream(pfd.fileDescriptor).channel, startedMs, FileOutputStream(pfd.fileDescriptor).channel)
            }
        } catch (e: Exception) {
            android.util.Log.w(ErrorLog.TAG, "Kept the recorder's own date", e) // still a valid date: the end
        }
    }

    // ---- Verify ----

    class Check(val file: Msg, val result: Msg, val ok: Boolean) {
        constructor(file: String, result: Msg, ok: Boolean) : this(Msg.raw(file), result, ok)
    }

    private fun match(session: Library.Session): PieceCheck.Match = PieceCheck.match(
        session.pieces.map { PieceCheck.Present(it.name, it.index) },
        session.record?.recordedPieces() ?: emptyList(),
    )

    /** What only the record can tell: pieces that are gone, and a broken chain. */
    private fun recordChecks(session: Library.Session, missing: List<PieceCheck.Recorded>, dir: String = ""): List<Check> {
        val recorded = session.record?.recordedPieces() ?: return emptyList()
        val out = missing.map { Check(dir + it.file, Msg(R.string.check_missing, it.index), false) }
            .toMutableList()
        if (recorded.size > 1) {
            val chain = Msg(R.string.check_chain, dir)
            val broken = PieceCheck.brokenChainAt(recorded)
            out += if (broken == null) Check(chain, Msg(R.string.check_chain_ok), true)
                else Check(chain, Msg(R.string.check_chain_broken, broken), false)
        }
        return out
    }

    /**
     * Re-fingerprints every piece and compares with the record, and checks
     * that no piece is missing. Slow for big files.
     */
    fun verify(context: Context, session: Library.Session, progress: (Float) -> Unit): List<Check> {
        val cr = context.contentResolver
        val match = match(session)
        val total = session.pieces.sumOf { it.size }.coerceAtLeast(1)
        var done = 0L
        val checks = session.pieces.map { p ->
            try {
                val actual = sha256(cr, p.uri) { n -> done += n; progress(done.toFloat() / total) }
                val want = match.entries[p.name]?.sha256
                when {
                    want.isNullOrEmpty() -> Check(p.name, Msg(R.string.check_no_hash_today, actual), false)
                    want == actual -> Check(p.name, Msg(R.string.check_ok), true)
                    else -> Check(p.name, Msg(R.string.check_changed), false)
                }
            } catch (e: Exception) {
                Check(p.name, Msg(R.string.check_unreadable, e.message), false)
            }
        }
        val copy = when (session.record?.publicCopyUnchanged(context)) {
            true -> listOf(Check("REC_${session.id}.json", Msg(R.string.check_copy_ok), true))
            false -> listOf(Check("REC_${session.id}.json", Msg(R.string.check_copy_changed), false))
            null -> emptyList()
        }
        return checks + recordChecks(session, match.missing) + copy
    }

    // ---- Export ----

    data class ExportResult(val name: String, val allVerified: Boolean, val checks: List<Check>)

    fun exportPackage(context: Context, session: Library.Session, progress: (Float) -> Unit): ExportResult =
        exportPackage(context, listOf(session), progress)

    /**
     * Writes one zip to Download/<folder>/ with every piece of every chosen
     * recording, their evidence records, a SHA256SUMS.txt and a short
     * how-to-verify text. One recording: its files at the top of the zip.
     * Several: one folder per recording. Every piece is fingerprinted again
     * while it is copied and compared with its record.
     */
    fun exportPackage(context: Context, sessions: List<Library.Session>, progress: (Float) -> Unit): ExportResult {
        require(sessions.isNotEmpty())
        val cr = context.contentResolver
        val single = sessions.size == 1
        val zipName = if (single) "Evidence_${sessions[0].id}.zip"
            else "Evidence_${sessions.size}-recordings_${Times.fileStamp(System.currentTimeMillis())}.zip"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, zipName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + Prefs.folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val out = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create the export file in Download/")
        val total = sessions.sumOf { s -> s.pieces.sumOf { it.size } }.coerceAtLeast(1)
        var done = 0L
        val checks = ArrayList<Check>()
        val sums = StringBuilder()
        var signed = false
        try {
            cr.openOutputStream(out, "w")!!.use { os ->
                ZipOutputStream(os.buffered(1 shl 20)).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION) // video is already compressed
                    for (session in sessions) {
                        val dir = if (single) "" else "${session.id}/"
                        val match = match(session)
                        for (p in session.pieces) {
                            val path = dir + p.name
                            zip.putNextEntry(ZipEntry(path).apply {
                                // In UTC, so it stays right when unzipped in another time zone.
                                if (p.modifiedMs > 0) lastModifiedTime = FileTime.fromMillis(p.modifiedMs)
                            })
                            val md = MessageDigest.getInstance("SHA-256")
                            cr.openInputStream(p.uri)!!.use { input ->
                                val buf = ByteArray(1 shl 20)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    md.update(buf, 0, n)
                                    zip.write(buf, 0, n)
                                    done += n
                                    progress(done.toFloat() / total)
                                }
                            }
                            zip.closeEntry()
                            val actual = hex(md.digest())
                            sums.append(actual).append("  ").append(path).append('\n')
                            val want = match.entries[p.name]?.sha256
                            checks += when {
                                want.isNullOrEmpty() -> Check(path, Msg(R.string.check_no_hash), false)
                                want == actual -> Check(path, Msg(R.string.check_match), true)
                                else -> Check(path, Msg(R.string.check_no_match), false)
                            }
                        }
                        checks += recordChecks(session, match.missing, dir)
                        session.record?.let { record ->
                            val body = record.publicBytes()
                            zip.putNextEntry(ZipEntry("${dir}REC_${session.id}.json"))
                            zip.write(body)
                            zip.closeEntry()
                            Signer.sign(body)?.let { signature ->
                                signed = true
                                zip.putNextEntry(ZipEntry("${dir}REC_${session.id}.json.sig"))
                                zip.write(signature)
                                zip.closeEntry()
                            }
                        }
                    }
                    val certificates = if (signed) Signer.certificatesPem() else null
                    if (certificates != null) {
                        zip.putNextEntry(ZipEntry("SIGNING_CERTIFICATE.pem"))
                        zip.write(certificates.toByteArray())
                        zip.closeEntry()
                    }
                    zip.putNextEntry(ZipEntry("SHA256SUMS.txt"))
                    zip.write(sums.toString().toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("HOW_TO_VERIFY.txt"))
                    zip.write(howToVerify(sessions, checks, certificates != null).toByteArray())
                    zip.closeEntry()
                }
            }
            cr.update(out, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            try { cr.delete(out, null, null) } catch (_: Exception) {}
            throw e
        }
        val where = "Download/${Prefs.folder}/$zipName"
        for (session in sessions) {
            session.record?.let { r ->
                r.addEvent(System.currentTimeMillis(), "Evidence package exported as $where")
                r.save(context)
            }
        }
        return ExportResult(where, checks.all { it.ok }, checks)
    }

    private fun howToVerify(sessions: List<Library.Session>, checks: List<Check>, signed: Boolean): String {
        val now = System.currentTimeMillis()
        val single = sessions.size == 1
        return buildString {
            appendLine("QuickRecord evidence package")
            appendLine(if (single) "Recording: ${sessions[0].id}" else "Recordings: ${sessions.joinToString(", ") { it.id }}")
            appendLine("Packed: ${Times.local(now)} (${Times.utc(now)})")
            appendLine()
            appendLine("What is inside")
            if (!single) appendLine("- One folder per recording, named by the date and time it started.")
            appendLine("- The video or audio pieces of each recording, unchanged.")
            appendLine("- REC_<recording>.json: the evidence record written while recording (times, device, location, fingerprints), where one exists.")
            appendLine("- SHA256SUMS.txt: the SHA-256 fingerprint of every piece, computed while this package was made.")
            if (signed) {
                appendLine("- REC_<recording>.json.sig: the signature of that record, made with a key kept in the phone's secure hardware.")
                appendLine("- SIGNING_CERTIFICATE.pem: the certificate that belongs to that key, then the ones that vouch for it.")
            }
            appendLine()
            appendLine("Check when packing")
            for (c in checks) appendLine("- ${c.file.english()}: ${c.result.english()}")
            appendLine()
            appendLine("How to check the files yourself")
            appendLine("A SHA-256 fingerprint changes completely if even one byte of a file changes.")
            appendLine("Linux / macOS:  sha256sum -c SHA256SUMS.txt   (macOS: shasum -a 256 -c SHA256SUMS.txt)")
            appendLine("Windows (PowerShell):  Get-FileHash <file> -Algorithm SHA256")
            appendLine("Then compare each value with \"sha256\" for the same file in its REC_<recording>.json.")
            if (signed) {
                appendLine()
                appendLine("How to check the signature of a record (with OpenSSL)")
                appendLine("openssl x509 -in SIGNING_CERTIFICATE.pem -pubkey -noout > key.pem")
                appendLine("openssl dgst -sha256 -verify key.pem -signature REC_<recording>.json.sig REC_<recording>.json")
                appendLine("\"Verified OK\" means the record, with every fingerprint in it, is exactly what was signed by the phone that holds this key.")
                appendLine("To be sure which phone that is, compare the certificate with one exported directly from the phone.")
            }
        }
    }
}
