package com.israel.quickrecord

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.location.Location
import android.media.MediaRecorder
import android.net.Uri
import android.os.BatteryManager
import android.os.CancellationSignal
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import com.israel.quickrecord.ui.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Owns the camera and the recorder while a recording runs.
 *
 * Threads:
 *  - every camera and recorder step runs on one thread ([rec]), in order;
 *  - closing, fingerprinting and publishing finished pieces runs on another
 *    ([sealer]), also in order, so the recording never waits for it, and a
 *    new recording can start while the last one is still being fingerprinted;
 *  - [RecorderState] is updated on the main thread.
 *
 * A recording is saved in pieces: when a piece reaches its size (about the
 * chosen number of minutes), the recorder moves to the next file on the very
 * next frame, with no gap, and the finished piece is sealed.
 */
class RecordService : Service() {

    companion object {
        const val ACTION_START = "com.israel.quickrecord.START"
        const val ACTION_STOP = "com.israel.quickrecord.STOP"
        const val ACTION_PAUSE = "com.israel.quickrecord.PAUSE"
        const val ACTION_RESUME = "com.israel.quickrecord.RESUME"
        const val ACTION_TORCH = "com.israel.quickrecord.TORCH"
        const val EXTRA_SOURCE = "source"

        private const val NOTIF_ID = 7
        private const val MAX_FILE_BYTES = 3_800_000_000L // MP4 files must stay under 4 GB
        private const val MIN_PIECE_BYTES = 20_000_000L
        private const val MIN_SOUND_PIECE_BYTES = 500_000L
        private const val LOW_BATTERY_PIECE_MINUTES = 1
        /** How long the camera gets to start. Shorter when sound can be recorded instead. */
        private const val START_TIMEOUT_MS = 12_000L
        private const val START_TIMEOUT_WITH_SOUND_MS = 6_000L
        private const val MONITOR_MS = 10_000L
        private const val MAX_LOCATION_AGE_TO_EMBED_MS = 10 * 60_000L

        @Volatile private var lastSessionId = ""

        /** Sessions being recorded or still being fingerprinted. */
        private val live: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** True while the recorder still writes this session's record, so nothing else may change it. */
        fun isLive(sessionId: String) = sessionId in live

        fun start(context: Context, source: String) {
            context.startForegroundService(
                Intent(context, RecordService::class.java).setAction(ACTION_START).putExtra(EXTRA_SOURCE, source)
            )
        }

        fun send(context: Context, action: String, source: String) {
            try {
                context.startService(Intent(context, RecordService::class.java).setAction(action).putExtra(EXTRA_SOURCE, source))
            } catch (e: Exception) {
                ErrorLog.problem(english(R.string.log_no_recorder, e.message), e)
            }
        }
    }

    // ------------------------------------------------------------------
    // One recording session. Only touched on the rec thread.
    // ------------------------------------------------------------------

    private class Piece(
        val index: Int,
        val uri: Uri,
        val pfd: ParcelFileDescriptor,
        val name: String,
        val isVideo: Boolean,
    ) {
        var startedMs = 0L
        var endedMs = 0L
    }

    private class Plan(
        val wantVideo: Boolean,
        val wantAudio: Boolean,
        val facing: String,
        val wanted: VideoConfig,
        val stabilization: Boolean,
        val torch: Boolean,
        val pieceMinutes: Int,
        val folder: String,
        val location: Boolean,
        val autoStopMinutes: Int,
        val minFreeBytes: Long,
        val batteryStop: Int,
        /** The battery percentage if it was too low for a normal start, else 0. */
        val lowBattery: Int,
        val discreet: Boolean,
        val source: String,
    )

    private inner class Session(val id: String, val plan: Plan, val record: SessionRecord) {
        var camera: CameraDevice? = null
        var capture: CameraCaptureSession? = null
        var surface: Surface? = null
        var request: CaptureRequest.Builder? = null
        var recorder: MediaRecorder? = null
        var recorderStarted = false
        /** The camera was given up on (or lost): late camera callbacks are ignored. */
        var soundOnly = false
        var config: VideoConfig? = null
        var attempts: List<VideoConfig> = emptyList()
        var attempt = 0
        var current: Piece? = null
        var next: Piece? = null
        var nextIndex = 1
        var mode: RecMode? = null
        var isFront = false
        var sensorOrientation = 90
        var deviceOrientation = 0
        var chars: CameraCharacteristics? = null
        var stabilizationAvailable = false
        var torchAvailable = false
        var torchOn = false
        var location: Location? = null
        var locationSignal: CancellationSignal? = null
        val clock = RecordingClock()
        var stopping = false
    }

    private lateinit var thread: HandlerThread
    private lateinit var rec: Handler
    private val exec = Executor { r -> rec.post(r) }
    private val sealer = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var session: Session? = null

    // Main thread only.
    private var lastStartId = 0
    /** Ended recordings this service is still fingerprinting. */
    private var sealing = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("QuickRecord-recorder").also { it.start() }
        rec = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val source = intent?.getStringExtra(EXTRA_SOURCE) ?: "unknown"
        when (intent?.action) {
            ACTION_START -> handleStart(source)
            ACTION_STOP -> rec.post { stopRecording(stopReason(source)) }
            ACTION_PAUSE -> rec.post { pause() }
            ACTION_RESUME -> rec.post { resume() }
            ACTION_TORCH -> rec.post { toggleTorch() }
            else -> finishIfDone()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Normally the recording is already finished. If Android destroys the
        // service anyway, finish and save what we have before the thread ends.
        val done = java.util.concurrent.CountDownLatch(1)
        rec.post {
            if (session != null) stopRecording(Msg(R.string.why_android))
            sealer.shutdown() // already queued sealing still runs to the end
            done.countDown()
        }
        try { done.await(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {}
        thread.quitSafely()
        super.onDestroy()
    }

    private fun stopReason(source: String): Msg = when (source) {
        Recorder.SOURCE_TILE -> Msg(R.string.why_tile)
        Recorder.SOURCE_BUTTON -> Msg(R.string.why_volume)
        Recorder.SOURCE_POWER -> Msg(R.string.why_power)
        Recorder.SOURCE_NOTIFICATION -> Msg(R.string.why_notification)
        Recorder.SOURCE_APP -> Msg(R.string.why_app)
        else -> Msg(R.string.why_stopped)
    }

    // ------------------------------------------------------------------
    // Start
    // ------------------------------------------------------------------

    /** On the main thread. Must call startForeground quickly, or Android ends the app. */
    private fun handleStart(source: String) {
        if (RecorderState.statusNow != RecStatus.IDLE || session != null) {
            // Already busy. Still answer Android's "start in the foreground" request.
            try {
                startForeground(NOTIF_ID, notification(session), currentTypes)
            } catch (_: Exception) {
            }
            return
        }
        val plan = buildPlan(source)
        var types = 0
        if (plan.wantVideo) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (plan.wantAudio) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            startForeground(NOTIF_ID, notification(null), types)
            currentTypes = types
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_android_refused, e.message), e)
            Haptics.failed(this)
            finishIfDone()
            return
        }
        // Only after startForeground: Android ends an app whose service stops
        // before that. (Every way to start also checks this beforehand.)
        val problem = Recorder.precheck(this)
        if (problem != null) {
            ErrorLog.problem(problem)
            Haptics.failed(this)
            finishIfDone()
            return
        }
        RecorderState.update { status(RecStatus.STARTING) }
        rec.post { begin(plan) }
    }

    private var currentTypes = 0

    private fun buildPlan(source: String): Plan {
        val cam = Recorder.hasCamera(this)
        val mic = Recorder.hasMic(this) && Prefs.sound
        if (!cam) ErrorLog.notice(english(R.string.log_no_camera_permission))
        val battery = Recorder.battery(this)
        val percent = Recorder.batteryPercent(this)
        if (battery.low && battery.start) ErrorLog.notice(english(R.string.log_low_battery, percent))
        val h = Prefs.resolution
        val fps = Prefs.fps
        val codec = Prefs.codec
        return Plan(
            wantVideo = cam,
            wantAudio = mic,
            facing = Prefs.camera,
            wanted = VideoConfig(Prefs.videoWidth(h), h, fps, codec, Prefs.videoBitrate(h, fps, codec, Prefs.quality)),
            stabilization = Prefs.stabilization,
            torch = Prefs.torchAtStart,
            pieceMinutes = if (battery.low) LOW_BATTERY_PIECE_MINUTES else Prefs.pieceMinutes,
            folder = Prefs.folder,
            location = Prefs.location && Locations.permitted(this),
            autoStopMinutes = Prefs.autoStopMinutes,
            minFreeBytes = Prefs.minFreeMb * 1_000_000L,
            batteryStop = battery.stopAt,
            lowBattery = if (battery.low) percent else 0,
            discreet = Prefs.discreet,
            source = source,
        )
    }

    /** On the rec thread. */
    private fun begin(plan: Plan) {
        var now = System.currentTimeMillis()
        var id = Times.fileStamp(now)
        // A name is used once. Local time can repeat: when the clocks go back, or in another time zone.
        while (id == lastSessionId || SessionRecord.exists(this, id)) { now += 1000; id = Times.fileStamp(now) }
        lastSessionId = id
        live += id

        val record = SessionRecord.create(this, id, now, plan.source)
        val s = Session(id, plan, record)
        session = s
        rec.postDelayed(startWatchdog, startTimeoutMs(plan))

        if (plan.lowBattery > 0) {
            record.addNote("The battery was at ${plan.lowBattery}% when recording began, so it was saved in pieces of about a minute.")
        }

        s.deviceOrientation = Orientation.read(this, 400)

        if (plan.location) {
            val last = Locations.lastKnown(this)
            if (last != null) {
                val fresh = Locations.ageMs(last) <= MAX_LOCATION_AGE_TO_EMBED_MS
                if (fresh) s.location = last
                record.edit {
                    it.put("location", Locations.toJson(last).put("embedded_in_video", fresh)
                        .put("note", if (fresh) "Last position the phone knew when recording began." else
                            "Last position the phone knew when recording began. It was too old to put inside the video file."))
                }
            } else {
                record.edit { it.put("location", JSONObject.NULL) }
            }
            s.locationSignal = Locations.requestFresh(this, rec) { fix ->
                record.edit { j ->
                    val arr = j.optJSONArray("location_updates") ?: JSONArray().also { j.put("location_updates", it) }
                    arr.put(Locations.toJson(fix).put("received_utc", Times.utc(System.currentTimeMillis())))
                }
            }
        } else {
            record.edit { it.put("location", JSONObject.NULL) }
        }

        if (plan.wantVideo) openCamera(s) else startAudioOnly(s)
    }

    private fun startTimeoutMs(plan: Plan) =
        if (plan.wantVideo && plan.wantAudio) START_TIMEOUT_WITH_SOUND_MS else START_TIMEOUT_MS

    private val startWatchdog = Runnable {
        val s = session ?: return@Runnable
        if (!s.recorderStarted && !s.stopping && !s.soundOnly) {
            cameraUnavailable(s, Msg(R.string.cam_no_start, startTimeoutMs(s.plan) / 1000))
        }
    }

    /** The camera's answer came too late: the session ended or went on without it. */
    private fun cameraNotWanted(s: Session) = session !== s || s.stopping || s.soundOnly

    // ------------------------------------------------------------------
    // Camera
    // ------------------------------------------------------------------

    private fun openCamera(s: Session) {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val id = CameraPlan.findCamera(cm, s.plan.facing) ?: return cameraUnavailable(s, Msg(R.string.cam_none))
            val chars = cm.getCameraCharacteristics(id)
            s.sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            s.isFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            s.stabilizationAvailable = CameraPlan.stabilizationAvailable(chars)
            s.torchAvailable = CameraPlan.torchAvailable(chars)
            s.attempts = CameraPlan.attempts(chars, s.plan.wanted)
            if (s.attempts.isEmpty()) return cameraUnavailable(s, Msg(R.string.cam_no_setting))
            if (s.attempts.first() != s.plan.wanted) {
                ErrorLog.notice(english(R.string.log_other_setting, s.plan.wanted.label, s.attempts.first().label))
            }
            s.chars = chars
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cameraNotWanted(s)) { camera.close(); return }
                    s.camera = camera
                    configure(s)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cameraNotWanted(s)) return
                    s.camera = null
                    if (!s.recorderStarted) cameraUnavailable(s, Msg(R.string.cam_in_use))
                    else cameraLost(s, Msg(R.string.cam_taken))
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cameraNotWanted(s)) return
                    s.camera = null
                    val why = when (error) {
                        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE,
                        CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> Msg(R.string.cam_in_use)
                        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> Msg(R.string.cam_off)
                        else -> Msg(R.string.cam_error, error)
                    }
                    if (!s.recorderStarted) cameraUnavailable(s, why)
                    else cameraLost(s, why)
                }
            }, rec)
        } catch (e: SecurityException) {
            cameraUnavailable(s, Msg(R.string.cam_not_allowed))
        } catch (e: Exception) {
            cameraUnavailable(s, Msg(R.string.cam_not_opened, e.message))
        }
    }

    /** Video is impossible: record sound only if allowed, otherwise give up. */
    private fun cameraUnavailable(s: Session, why: Msg) {
        closeCamera(s)
        try { s.recorder?.release() } catch (_: Exception) {}
        s.recorder = null
        s.current?.let { discard(it) }
        s.current = null
        s.config = null
        s.nextIndex = 1
        s.soundOnly = true
        if (s.plan.wantAudio) {
            ErrorLog.problem(english(R.string.log_sound_only, why))
            s.record.addNote("${why.english()}, so this recording has sound only.")
            startAudioOnly(s)
        } else {
            fail(s, Msg(R.string.cam_nothing, why))
        }
    }

    private fun configure(s: Session) {
        val cam = s.camera ?: return
        val cfg = s.attempts.getOrNull(s.attempt)
            ?: return cameraUnavailable(s, Msg(R.string.cam_tried_all))
        val piece = newPiece(s, video = true)
            ?: return fail(s, Msg(R.string.no_file))
        val recorder = try {
            videoRecorder(s, cfg, piece)
        } catch (e: Exception) {
            discard(piece)
            s.nextIndex = piece.index
            ErrorLog.notice(english(R.string.log_next_setting, cfg.label, e.message))
            s.attempt++
            return configure(s)
        }
        s.recorder = recorder
        s.current = piece
        s.config = cfg
        val surface = recorder.surface
        s.surface = surface
        try {
            cam.createCaptureSession(SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                listOf(OutputConfiguration(surface)),
                exec,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(cs: CameraCaptureSession) {
                        if (cameraNotWanted(s)) { cs.close(); return }
                        s.capture = cs
                        startStreaming(s)
                    }

                    override fun onConfigureFailed(cs: CameraCaptureSession) {
                        cs.close()
                        if (cameraNotWanted(s)) return
                        retryNext(s, Msg(R.string.retry_setup, cfg.label))
                    }
                }
            ))
        } catch (e: Exception) {
            retryNext(s, Msg(R.string.retry_setup_error, cfg.label, e.message))
        }
    }

    private fun retryNext(s: Session, why: Msg) {
        ErrorLog.notice(english(R.string.log_retry, why))
        try { s.capture?.close() } catch (_: Exception) {}
        s.capture = null
        try { s.recorder?.release() } catch (_: Exception) {}
        s.recorder = null
        s.current?.let { discard(it) }
        s.current = null
        s.nextIndex = 1
        s.attempt++
        configure(s)
    }

    private fun startStreaming(s: Session) {
        val cam = s.camera ?: return
        val cs = s.capture ?: return
        val surface = s.surface ?: return
        val cfg = s.config ?: return
        try {
            val b = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            b.addTarget(surface)
            s.chars?.let { chars ->
                CameraPlan.fpsRange(chars, cfg.fps)?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
            if (s.plan.stabilization && s.stabilizationAvailable) {
                b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }
            s.torchOn = s.plan.torch && s.torchAvailable
            applyTorch(b, s.torchOn)
            s.request = b
            cs.setRepeatingRequest(b.build(), null, rec)
            s.recorder!!.start()
            s.recorderStarted = true
            s.current!!.startedMs = System.currentTimeMillis()
            recordingStarted(s, if (s.plan.wantAudio) RecMode.VIDEO_AUDIO else RecMode.VIDEO)
        } catch (e: Exception) {
            try { cs.stopRepeating() } catch (_: Exception) {}
            retryNext(s, Msg(R.string.retry_start, cfg.label, e.message))
        }
    }

    private fun applyTorch(b: CaptureRequest.Builder, on: Boolean) {
        b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        b.set(CaptureRequest.FLASH_MODE, if (on) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
    }

    private fun closeCamera(s: Session) {
        try { s.capture?.close() } catch (_: Exception) {}
        s.capture = null
        try { s.camera?.close() } catch (_: Exception) {}
        s.camera = null
    }

    // ------------------------------------------------------------------
    // Recorders
    // ------------------------------------------------------------------

    private fun orientationHint(s: Session): Int =
        if (s.isFront) (s.sensorOrientation - s.deviceOrientation + 360) % 360
        else (s.sensorOrientation + s.deviceOrientation) % 360

    private fun pieceBytes(s: Session, totalBitrate: Int, min: Long = MIN_PIECE_BYTES): Long {
        val minutes = s.plan.pieceMinutes
        if (minutes <= 0) return MAX_FILE_BYTES
        val bytes = totalBitrate.toLong() / 8 * minutes * 60
        return bytes.coerceIn(min, MAX_FILE_BYTES)
    }

    private fun videoRecorder(s: Session, cfg: VideoConfig, piece: Piece): MediaRecorder {
        val r = MediaRecorder(this)
        try {
            val audio = s.plan.wantAudio
            if (audio) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            s.location?.let { r.setLocation(it.latitude.toFloat(), it.longitude.toFloat()) }
            r.setOrientationHint(orientationHint(s))
            r.setOutputFile(piece.pfd.fileDescriptor)
            r.setVideoEncoder(if (cfg.codec == "hevc") MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(cfg.width, cfg.height)
            r.setVideoFrameRate(cfg.fps)
            r.setVideoEncodingBitRate(cfg.bitrate)
            var total = cfg.bitrate
            if (audio) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(if (cfg.stereo) 2 else 1)
                r.setAudioSamplingRate(48_000)
                r.setAudioEncodingBitRate(Prefs.AUDIO_BITRATE_VIDEO)
                total += Prefs.AUDIO_BITRATE_VIDEO
            }
            r.setMaxFileSize(pieceBytes(s, total))
            r.setOnInfoListener { mr, what, _ -> rec.post { onInfo(s, mr, what) } }
            r.setOnErrorListener { mr, what, extra -> rec.post { onRecorderError(s, mr, what, extra) } }
            r.prepare()
            return r
        } catch (e: Exception) {
            try { r.release() } catch (_: Exception) {}
            throw e
        }
    }

    private fun startAudioOnly(s: Session) {
        val problem = startAudioPiece(s)
        if (problem != null) fail(s, problem) else recordingStarted(s, RecMode.AUDIO)
    }

    /** Starts recording sound into a new piece. Returns what went wrong, or null. */
    private fun startAudioPiece(s: Session): Msg? {
        val piece = newPiece(s, video = false)
            ?: return Msg(R.string.no_file)
        val r = MediaRecorder(this)
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            s.location?.let { r.setLocation(it.latitude.toFloat(), it.longitude.toFloat()) }
            r.setOutputFile(piece.pfd.fileDescriptor)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(48_000)
            r.setAudioEncodingBitRate(Prefs.AUDIO_BITRATE_ONLY)
            r.setMaxFileSize(pieceBytes(s, Prefs.AUDIO_BITRATE_ONLY, MIN_SOUND_PIECE_BYTES))
            r.setOnInfoListener { mr, what, _ -> rec.post { onInfo(s, mr, what) } }
            r.setOnErrorListener { mr, what, extra -> rec.post { onRecorderError(s, mr, what, extra) } }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            try { r.release() } catch (_: Exception) {}
            discard(piece)
            return Msg(R.string.mic_failed, e.message)
        }
        s.recorder = r
        s.recorderStarted = true
        s.current = piece
        piece.startedMs = System.currentTimeMillis()
        return null
    }

    /**
     * The camera went away in the middle of a recording. The video so far is
     * closed and saved, and the same recording goes on with sound only.
     */
    private fun cameraLost(s: Session, why: Msg) {
        if (!s.plan.wantAudio) {
            return stopRecording(Msg(R.string.why_camera_stopped, why), Msg(R.string.log_stopped_saved, why))
        }
        val now = System.currentTimeMillis()
        val cleanly = closeRecorder(s)
        closeCamera(s)
        s.next?.let { discard(it) }
        s.next = null
        s.current?.let { old ->
            old.endedMs = now
            s.nextIndex = old.index + 1
            seal(s, old, cleanly)
        }
        s.current = null
        s.soundOnly = true
        s.config = null
        s.request = null
        s.torchOn = false
        s.torchAvailable = false
        s.record.addEvent(now, "Video ended: ${why.english()}")
        val problem = startAudioPiece(s)
        if (problem != null) {
            return stopRecording(Msg(R.string.why_no_sound_alone),
                Msg(R.string.log_no_sound_alone, why, problem))
        }
        if (s.clock.isPaused) try { s.recorder?.pause() } catch (_: Exception) {}
        s.mode = RecMode.AUDIO
        val piece = s.current?.index ?: 1
        s.record.addEvent(System.currentTimeMillis(), "Piece $piece started (sound only)")
        s.record.addNote("${why.english()} during the recording. From piece $piece on there is sound only.")
        ErrorLog.problem(english(R.string.log_sound_goes_on, why))
        Haptics.failed(this)
        RecorderState.update {
            mode(RecMode.AUDIO)
            summary(tr(R.string.sound_only_lost))
            piece(piece)
            torch(false, false)
        }
        updateNotification()
    }

    /** Stops and releases the recorder. False if its last file was not closed properly. */
    private fun closeRecorder(s: Session): Boolean {
        val r = s.recorder ?: return true
        s.recorder = null
        var cleanly = true
        if (s.recorderStarted) {
            try {
                r.stop()
            } catch (e: Exception) {
                cleanly = false
                ErrorLog.problem(english(R.string.log_bad_close, e.message), e)
            }
        }
        try { r.release() } catch (_: Exception) {}
        return cleanly
    }

    private fun onInfo(s: Session, from: MediaRecorder, what: Int) {
        if (session !== s || s.stopping || s.recorder !== from) return
        when (what) {
            MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> {
                if (s.next != null) return
                val cur = s.current ?: return
                val n = newPiece(s, cur.isVideo) ?: run {
                    ErrorLog.problem(english(R.string.log_next_piece))
                    return
                }
                try {
                    s.recorder?.setNextOutputFile(n.pfd.fileDescriptor)
                    s.next = n
                } catch (e: Exception) {
                    discard(n)
                    s.nextIndex--
                    ErrorLog.problem(english(R.string.log_next_piece_error, e.message), e)
                }
            }
            MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED -> {
                val old = s.current ?: return
                val n = s.next ?: return
                val now = System.currentTimeMillis()
                old.endedMs = now
                n.startedMs = now
                s.current = n
                s.next = null
                seal(s, old, cleanly = true)
                s.record.addEvent(now, "Piece ${n.index} started")
                RecorderState.update { piece(n.index) }
                updateNotification()
            }
            MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED ->
                stopRecording(Msg(R.string.why_max_size),
                    Msg(R.string.log_max_size))
            MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ->
                stopRecording(Msg(R.string.why_max_time))
        }
    }

    private fun onRecorderError(s: Session, from: MediaRecorder, what: Int, extra: Int) {
        if (session !== s || s.stopping || s.recorder !== from) return
        stopRecording(Msg(R.string.why_recorder_error, "$what/$extra"),
            Msg(R.string.log_recorder_error, "$what/$extra"))
    }

    // ------------------------------------------------------------------
    // Running
    // ------------------------------------------------------------------

    private fun recordingStarted(s: Session, m: RecMode) {
        rec.removeCallbacks(startWatchdog)
        s.mode = m
        val startedMs = s.current?.startedMs ?: System.currentTimeMillis()
        val startedElapsed = SystemClock.elapsedRealtime()
        s.clock.start(startedElapsed)
        val cfg = s.config
        s.record.edit { j ->
            j.put("started", SessionRecord.moment(startedMs).put("elapsed_realtime_ms", startedElapsed))
            j.put("recording", JSONObject()
                .put("mode", when (m) {
                    RecMode.VIDEO_AUDIO -> "video and sound"
                    RecMode.VIDEO -> "video only"
                    RecMode.AUDIO -> "sound only"
                })
                .put("camera", if (m == RecMode.AUDIO) JSONObject.NULL else if (s.isFront) "front" else "back")
                .put("video", if (cfg == null || m == RecMode.AUDIO) JSONObject.NULL else JSONObject()
                    .put("width", cfg.width).put("height", cfg.height).put("frames_per_second", cfg.fps)
                    .put("codec", if (cfg.codec == "hevc") "H.265 / HEVC" else "H.264 / AVC")
                    .put("target_bitrate_bps", cfg.bitrate)
                    .put("stabilization", s.plan.stabilization && s.stabilizationAvailable)
                    .put("rotation_degrees", orientationHint(s)))
                .put("audio", if (m == RecMode.VIDEO) JSONObject.NULL else JSONObject()
                    .put("codec", "AAC").put("sample_rate_hz", 48_000)
                    .put("channels", if (m == RecMode.AUDIO || cfg?.stereo == false) 1 else 2)
                    .put("bitrate_bps", if (m == RecMode.AUDIO) Prefs.AUDIO_BITRATE_ONLY else Prefs.AUDIO_BITRATE_VIDEO))
                .put("piece_length_minutes", s.plan.pieceMinutes)
                .put("folder", "${if (m == RecMode.AUDIO) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MOVIES}/${s.plan.folder}"))
        }
        s.record.addEvent(startedMs, "Recording started")
        sealer.execute { s.record.save(this) }

        val line = when (m) {
            RecMode.AUDIO -> tr(R.string.sound_only)
            else -> buildString {
                append(cfg?.label ?: "")
                append(if (s.isFront) tr(R.string.sum_front) else tr(R.string.sum_back))
                if (m == RecMode.VIDEO) append(tr(R.string.sum_no_sound))
            }
        }
        val torchAv = s.torchAvailable && m != RecMode.AUDIO
        val torchNow = s.torchOn
        val newMode = m
        RecorderState.update {
            status(RecStatus.RECORDING)
            mode(newMode)
            summary(line)
            started(startedElapsed)
            piece(1)
            torch(torchAv, torchNow)
        }
        updateNotification()
        Haptics.started(this)
        rec.postDelayed(monitor, MONITOR_MS)
        if (s.plan.autoStopMinutes > 0) rec.postDelayed(autoStop, s.plan.autoStopMinutes * 60_000L)
    }

    private val monitor = object : Runnable {
        override fun run() {
            val s = session ?: return
            if (s.stopping) return
            val free = Sizes.freeBytes()
            if (free in 0 until s.plan.minFreeBytes) {
                stopRecording(Msg(R.string.why_storage, Sizes.bytes(free)),
                    Msg(R.string.log_storage, Sizes.bytes(free)))
                return
            }
            val bm = getSystemService(BatteryManager::class.java)
            if (bm != null && s.plan.batteryStop > 0) {
                val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (pct in 1..s.plan.batteryStop && !bm.isCharging) {
                    stopRecording(Msg(R.string.why_battery, pct),
                        Msg(R.string.log_battery, pct))
                    return
                }
            }
            rec.postDelayed(this, MONITOR_MS)
        }
    }

    private val autoStop = Runnable {
        val s = session ?: return@Runnable
        stopRecording(Msg(R.string.why_auto_stop, s.plan.autoStopMinutes))
    }

    private fun pause() {
        val s = session ?: return
        if (s.stopping || RecorderState.statusNow != RecStatus.RECORDING) return
        try {
            s.recorder?.pause()
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_pause_failed, e.message), e)
            return
        }
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        s.clock.pause(elapsed)
        s.record.addEvent(now, "Paused")
        RecorderState.update { status(RecStatus.PAUSED); paused(elapsed) }
        updateNotification()
    }

    private fun resume() {
        val s = session ?: return
        if (s.stopping || RecorderState.statusNow != RecStatus.PAUSED) return
        try {
            s.recorder?.resume()
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_resume_failed, e.message), e)
            return
        }
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        s.clock.resume(elapsed)
        s.record.addEvent(now, "Resumed")
        RecorderState.update { status(RecStatus.RECORDING); resumed(elapsed) }
        updateNotification()
    }

    private fun toggleTorch() {
        val s = session ?: return
        if (s.stopping || !s.torchAvailable) return
        val b = s.request ?: return
        val cs = s.capture ?: return
        val on = !s.torchOn
        try {
            applyTorch(b, on)
            cs.setRepeatingRequest(b.build(), null, rec)
            s.torchOn = on
            s.record.addEvent(System.currentTimeMillis(), if (on) "Light turned on" else "Light turned off")
            RecorderState.update { torch(true, on) }
            updateNotification()
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_light_failed, e.message), e)
        }
    }

    // ------------------------------------------------------------------
    // Stop
    // ------------------------------------------------------------------

    private fun fail(s: Session, why: Msg) {
        if (s.stopping) return
        Haptics.failed(this)
        stopRecording(Msg(R.string.why_failed, why), why, failed = true)
    }

    /** On the rec thread. [problem] goes to the log. */
    private fun stopRecording(reason: Msg, problem: Msg? = null, failed: Boolean = false) {
        val s = session ?: run {
            main.post { finishIfDone() } // nothing running
            return
        }
        if (s.stopping) return
        s.stopping = true
        rec.removeCallbacks(startWatchdog)
        rec.removeCallbacks(monitor)
        rec.removeCallbacks(autoStop)
        s.locationSignal?.cancel()
        RecorderState.update { status(RecStatus.STOPPING) }
        if (problem != null) ErrorLog.problem(problem.english())

        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val recordedMs = s.clock.recordedMs(elapsed)
        val cleanly = closeRecorder(s)
        closeCamera(s)
        s.next?.let { discard(it) }
        s.next = null
        val last = s.current
        s.current = null
        if (last != null) {
            if (s.recorderStarted) {
                last.endedMs = now
                seal(s, last, cleanly)
            } else {
                discard(last)
            }
        }
        if (s.clock.isPaused) s.record.addEvent(now, "Stopped while paused")
        session = null

        // The camera and microphone are free and the file is closed: a new
        // recording may start now, while this one is still being fingerprinted.
        val started = s.recorderStarted
        main.post {
            sealing++
            RecorderState.update { reset(); savingStarted() }
            updateNotification()
        }
        if (started && !failed) {
            if (cleanly) Haptics.stopped(this) else Haptics.failed(this)
        }

        val record = s.record
        sealer.execute {
            try {
                val anySaved = record.read { it.getJSONArray("pieces").length() } > 0
                if (anySaved) {
                    record.edit { j ->
                        j.put("status", if (failed) "failed" else "complete")
                        j.put("ended", SessionRecord.moment(now).put("elapsed_realtime_ms", elapsed))
                        j.put("end_reason", reason.english())
                        j.put("recorded_duration_ms", recordedMs)
                    }
                    record.addEvent(now, "Recording ended: ${reason.english()}")
                    record.save(this)
                } else {
                    // Nothing was recorded: leave no empty record behind.
                    record.deletePublic(this)
                    SessionRecord.deleteLocal(this, record.id)
                }
            } catch (e: Exception) {
                ErrorLog.problem(english(R.string.log_finish_record, record.id, e.message), e)
            } finally {
                live -= record.id
                App.background.execute { Library.autoDelete(applicationContext) }
                main.post {
                    sealing--
                    RecorderState.update { savingEnded() }
                    finishIfDone()
                }
            }
        }
    }

    /**
     * On the main thread. Ends the service once nothing is being recorded or
     * fingerprinted. [stopSelfResult] with the last start leaves it running if
     * a new recording was asked for in the meantime.
     */
    private fun finishIfDone() {
        if (RecorderState.statusNow != RecStatus.IDLE) return
        if (sealing > 0) {
            updateNotification()
            return
        }
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelfResult(lastStartId)
    }

    // ------------------------------------------------------------------
    // Files
    // ------------------------------------------------------------------

    private fun newPiece(s: Session, video: Boolean): Piece? {
        val cr = contentResolver
        val index = s.nextIndex
        val name = Library.pieceName(video, s.id, index, null)
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "audio/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH,
                (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_RECORDINGS) + "/" + s.plan.folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            put(MediaStore.MediaColumns.DATE_TAKEN, now)
        }
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        return try {
            val uri = cr.insert(collection, values) ?: return null
            val pfd = try {
                cr.openFileDescriptor(uri, "rw")
            } catch (e: Exception) {
                null
            }
            if (pfd == null) {
                try { cr.delete(uri, null, null) } catch (_: Exception) {}
                return null
            }
            s.nextIndex = index + 1
            Piece(index, uri, pfd, name, video)
        } catch (e: Exception) {
            ErrorLog.problem(english(R.string.log_create_failed, name, e.message), e)
            null
        }
    }

    /** Removes a piece that holds nothing useful (never started). */
    private fun discard(p: Piece) {
        try { p.pfd.close() } catch (_: Exception) {}
        try { contentResolver.delete(p.uri, null, null) } catch (_: Exception) {}
    }

    /**
     * Closes a finished piece, fingerprints it while it is still hidden from
     * other apps, makes it visible, and adds it to the evidence record.
     */
    private fun seal(s: Session, p: Piece, cleanly: Boolean) {
        val record = s.record
        sealer.execute {
            val cr = contentResolver
            val size = try { p.pfd.statSize } catch (_: Exception) { -1L }
            try { p.pfd.close() } catch (_: Exception) {}
            if (size == 0L) {
                try { cr.delete(p.uri, null, null) } catch (_: Exception) {}
                record.addEvent(System.currentTimeMillis(), "Piece ${p.index} was empty and was removed")
                record.save(this)
                return@execute
            }
            val actualName = try {
                cr.query(p.uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Exception) { null } ?: p.name

            if (cleanly) Evidence.dateFromStart(cr, p.uri, p.startedMs) // before the fingerprint, never after

            var hash: String? = null
            var hashError: String? = null
            try {
                hash = Evidence.sha256(cr, p.uri)
            } catch (e: Exception) {
                hashError = e.message
                ErrorLog.problem(english(R.string.log_hash_failed, actualName, e.message), e)
            }
            val containerMs = Evidence.mp4CreationTimeMs(cr, p.uri)
            try {
                cr.update(p.uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                ErrorLog.problem(english(R.string.log_save_failed, actualName, e.message), e)
            }
            val prev = record.lastHash()
            val folder = (if (p.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_RECORDINGS) + "/" + s.plan.folder
            record.edit { j ->
                j.getJSONArray("pieces").put(JSONObject()
                    .put("index", p.index)
                    .put("file", actualName)
                    .put("original_file", actualName)
                    .put("folder", folder)
                    .put("mime_type", if (p.isVideo) "video/mp4" else "audio/mp4")
                    .put("bytes", size)
                    .put("started", SessionRecord.moment(p.startedMs))
                    .put("ended", SessionRecord.moment(p.endedMs))
                    .put("sha256", hash ?: JSONObject.NULL)
                    .put("sha256_error", hashError ?: JSONObject.NULL)
                    .put("previous_sha256", prev ?: JSONObject.NULL)
                    .put("sha256_computed", SessionRecord.moment(System.currentTimeMillis()))
                    .put("container_creation_time_utc", containerMs?.let { Times.utc(it) } ?: JSONObject.NULL)
                    .put("closed_cleanly", cleanly)
                    .put("note", if (cleanly) JSONObject.NULL else
                        "The recorder reported a problem while closing this piece. It was kept, but it may not play fully."))
            }
            record.save(this)
        }
    }

    // ------------------------------------------------------------------
    // Notification
    // ------------------------------------------------------------------

    private fun updateNotification() {
        val n = notification(session)
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
        } catch (_: Exception) {
        }
    }

    private fun action(icon: Int, label: String, action: String, code: Int): Notification.Action {
        val pi = PendingIntent.getService(
            this, code,
            Intent(this, RecordService::class.java).setAction(action).putExtra(EXTRA_SOURCE, Recorder.SOURCE_NOTIFICATION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), label, pi)
            // "Unlock to stop": on the lock screen Android asks for the PIN first.
            .setAuthenticationRequired(Prefs.unlockToStop && (action == ACTION_STOP || action == ACTION_PAUSE))
            .build()
    }

    private fun notification(s: Session?): Notification {
        val paused = s?.clock?.isPaused == true
        val discreet = s?.plan?.discreet ?: Prefs.discreet
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, App.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)

        val running = s != null && s.recorderStarted && !s.stopping
        if (!running) {
            val saving = s == null && RecorderState.statusNow == RecStatus.IDLE && sealing > 0
            b.setContentTitle(if (discreet) "QuickRecord" else if (saving) tr(R.string.saving) else tr(R.string.starting)).setShowWhen(false)
            return b.build()
        }
        val mode = s.mode
        if (discreet) {
            b.setContentTitle("QuickRecord").setContentText(if (paused) tr(R.string.paused) else tr(R.string.active))
        } else {
            b.setContentTitle(if (paused) tr(R.string.paused) else tr(R.string.recording))
            val parts = ArrayList<String>()
            if (mode == RecMode.AUDIO) parts += tr(R.string.sound_only) else s.config?.let { parts += it.label }
            if (mode == RecMode.VIDEO) parts += tr(R.string.no_sound)
            s.current?.let { if (it.index > 1) parts += tr(R.string.piece_n, it.index) }
            b.setContentText(parts.joinToString(" · "))
        }
        if (paused) {
            b.setShowWhen(false)
        } else {
            // The timer counts from this moment, so it leaves out paused time.
            b.setWhen(System.currentTimeMillis() - s.clock.recordedMs(SystemClock.elapsedRealtime())).setUsesChronometer(true).setShowWhen(true)
        }
        b.addAction(action(R.drawable.ic_stop, tr(R.string.stop), ACTION_STOP, 1))
        b.addAction(if (paused) action(R.drawable.ic_play, tr(R.string.resume), ACTION_RESUME, 2)
                    else action(R.drawable.ic_pause, tr(R.string.pause), ACTION_PAUSE, 2))
        if (s.torchAvailable && mode != RecMode.AUDIO) {
            b.addAction(action(R.drawable.ic_torch, if (s.torchOn) tr(R.string.light_off) else tr(R.string.light_on), ACTION_TORCH, 3))
        }
        return b.build()
    }
}
