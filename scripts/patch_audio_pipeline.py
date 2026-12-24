#!/usr/bin/env python3
"""Replace chunked WebM HT playback with continuous PCM and connect MediaProjection playback capture."""
from pathlib import Path
import sys

EXTRA = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
CLOUD = Path("app/src/main/java/com/aptech/kinoremo/CloudBridge.kt")

def replace_function(text: str, signature: str, replacement: str) -> str:
    start = text.find(signature)
    if start < 0:
        raise SystemExit(f"missing function: {signature}")
    brace = text.find("{", start)
    if brace < 0:
        raise SystemExit(f"missing function body: {signature}")
    depth = 0
    quote = None
    escaped = False
    for i in range(brace, len(text)):
        ch = text[i]
        if quote:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote:
                quote = None
            continue
        if ch in ("'", '"'):
            quote = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[:start] + replacement.rstrip() + text[i + 1:]
    raise SystemExit(f"unbalanced function: {signature}")

extra = EXTRA.read_text()
for imp in (
    "import android.media.AudioAttributes",
    "import android.media.AudioFormat",
    "import android.media.AudioTrack",
):
    if imp not in extra:
        extra = extra.replace("import android.media.MediaPlayer\n",
                              "import android.media.MediaPlayer\n" + imp + "\n", 1)

if "private val walkiePlaybackThread" not in extra:
    marker = "    private var walkieRecorder: MediaRecorder? = null\n"
    if marker not in extra:
        raise SystemExit("walkieRecorder field marker missing")
    extra = extra.replace(marker, marker +
        "    private val walkiePlaybackThread = android.os.HandlerThread(\"kino-walkie-playback\").apply { start() }\n"
        "    private val walkiePlaybackHandler = android.os.Handler(walkiePlaybackThread.looper)\n"
        "    @Volatile private var walkiePlaybackTrack: AudioTrack? = null\n", 1)

if '"walkie_speak_off"' not in extra:
    marker = '"walkie_speak" -> { playWalkieSpeak(map["data"] as? String, map["mime"] as? String); true }'
    if marker not in extra:
        raise SystemExit("walkie_speak action marker missing")
    extra = extra.replace(marker, marker +
        '\n                "walkie_speak_off" -> { stopWalkieSpeak(); true }', 1)

play_func = r'''
    private fun playWalkieSpeak(data: String?, mime: String?) {
        if (data.isNullOrBlank()) return
        if (mime?.startsWith("audio/pcm") != true) {
            push("extra", mapOf("walkieSpeak" to "unsupported_audio_format", "ts" to System.currentTimeMillis()))
            return
        }
        val pcm = try { Base64.decode(data, Base64.DEFAULT) } catch (_: Exception) { return }
        if (pcm.isEmpty()) return
        walkiePlaybackHandler.post {
            try {
                var track = walkiePlaybackTrack
                if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                    val sampleRate = 16000
                    val minBytes = AudioTrack.getMinBufferSize(
                        sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                    ).let { if (it > 0) it else 6400 }
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(maxOf(minBytes * 2, 12800))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    if (track.state != AudioTrack.STATE_INITIALIZED) {
                        try { track.release() } catch (_: Exception) {}
                        push("extra", mapOf("walkieSpeak" to "audio_output_unavailable", "ts" to System.currentTimeMillis()))
                        return@post
                    }
                    walkiePlaybackTrack = track
                }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                var offset = 0
                while (offset < pcm.size) {
                    val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    offset += written
                }
            } catch (e: Exception) {
                Log.w(TAG, "walkie PCM playback: " + e.message)
            }
        }
    }

    private fun stopWalkieSpeak() {
        walkiePlaybackHandler.post {
            val track = walkiePlaybackTrack
            walkiePlaybackTrack = null
            try { track?.pause() } catch (_: Exception) {}
            try { track?.flush() } catch (_: Exception) {}
            try { track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
            push("extra", mapOf("walkieSpeak" to false, "ts" to System.currentTimeMillis()))
        }
    }
'''
if "private fun stopWalkieSpeak()" not in extra:
    extra = replace_function(extra, "    private fun playWalkieSpeak(", play_func)

mirror_func = r'''
    private fun reportMirrorAudio(want: Boolean) {
        try {
            CloudBridge.setAudioMirrorEnabled(want)
        } catch (e: Exception) {
            Log.w(TAG, "mirror audio request: " + e.message)
            push("extra", mapOf("mirrorAudio" to false, "mirrorAudioState" to "request_failed", "ts" to System.currentTimeMillis()))
        }
    }
'''
if "private fun reportMirrorAudio(want: Boolean)" not in extra:
    raise SystemExit("reportMirrorAudio marker missing")
extra = replace_function(extra, "    private fun reportMirrorAudio(want: Boolean)", mirror_func)
EXTRA.write_text(extra)

cloud = CLOUD.read_text()
if "private var audioMirrorEnabled" not in cloud:
    marker = '    @Volatile private var captureMode = "silent"\n'
    if marker not in cloud:
        raise SystemExit("CloudBridge captureMode marker missing")
    cloud = cloud.replace(marker, marker +
        "    @Volatile private var audioMirrorEnabled = false\n"
        "    @Volatile private var audioMirrorRequestedProjection = false\n", 1)

if "fun setAudioMirrorEnabled(" not in cloud:
    marker = "    /** Only accept the system consent result while Projection mode is still requested. */"
    method = r'''
    /** Opt-in playback capture; Android's own MediaProjection consent is required. */
    fun setAudioMirrorEnabled(enabled: Boolean) {
        audioMirrorEnabled = enabled
        if (!enabled) {
            CaptureService.instance?.setPlaybackAudioCapture(false)
            if (audioMirrorRequestedProjection && !streaming.get()) {
                projectionRequestPending.set(false)
                captureMode = "silent"
                try { appCtx?.let { CaptureService.stop(it) } } catch (_: Exception) {}
            }
            audioMirrorRequestedProjection = false
            pushStatus("mirror_audio_off")
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            audioMirrorEnabled = false
            audioMirrorRequestedProjection = false
            pushStatus("mirror_audio_unsupported")
            return
        }
        val active = CaptureService.instance
        if (active?.hasProjection() == true) {
            audioMirrorRequestedProjection = false
            active.setPlaybackAudioCapture(true)
            pushStatus("mirror_audio_starting")
            return
        }
        audioMirrorRequestedProjection = captureMode != "projection" && !streaming.get()
        captureMode = "projection"
        requestCapture(true)
        pushStatus("mirror_audio_consent_required")
    }

'''
    if marker not in cloud:
        raise SystemExit("CloudBridge projection marker missing")
    cloud = cloud.replace(marker, method + marker, 1)

ready_marker = "    fun onProjectionReady() {\n        projectionRequestPending.set(false)\n        val service = CaptureService.instance\n"
if ready_marker not in cloud:
    raise SystemExit("onProjectionReady marker missing")
if "if (audioMirrorEnabled) service?.setPlaybackAudioCapture(true)" not in cloud:
    cloud = cloud.replace(ready_marker, ready_marker +
        "        if (audioMirrorEnabled) service?.setPlaybackAudioCapture(true)\n", 1)

denied_func = r'''
    fun onProjectionDenied() {
        projectionRequestPending.set(false)
        if (audioMirrorEnabled) {
            audioMirrorEnabled = false
            if (audioMirrorRequestedProjection && !streaming.get()) captureMode = "silent"
        }
        audioMirrorRequestedProjection = false
        pushStatus("capture_denied")
    }
'''
cloud = replace_function(cloud, "    fun onProjectionDenied()", denied_func)

lost_func = r'''
    fun onProjectionLost() {
        projectionRequestPending.set(false)
        CaptureService.instance?.setPlaybackAudioCapture(false)
        audioMirrorEnabled = false
        audioMirrorRequestedProjection = false
        if (captureMode == "projection") pushStatus("projection_lost")
    }
'''
cloud = replace_function(cloud, "    fun onProjectionLost()", lost_func)

CLOUD.write_text(cloud)
print("Audio pipeline patched: PCM walkie playback + opt-in MediaProjection audio.")
