#!/usr/bin/env python3
"""Police strobe variants + continuous walkie HT + siren raw."""
from pathlib import Path
import sys

p = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
t = p.read_text()
if "police_strobe_on" in t and "walkieChunkMs" in t:
    print("extra audio already continuous-ht")
    sys.exit(0)

for imp in [
    "import android.media.AudioManager\n",
    "import android.media.MediaRecorder\n",
]:
    if imp.strip() not in t:
        t = t.replace("import android.media.MediaPlayer\n", "import android.media.MediaPlayer\n" + imp, 1)

if "private var strobeOn" not in t:
    t = t.replace(
        "private var torchOn = false\n",
        "private var torchOn = false\n"
        "    private var strobeOn = false\n"
        "    private var strobePattern = 0\n"
        "    private var sirenPlayer: MediaPlayer? = null\n"
        "    private var savedMusicVol = -1\n"
        "    private var savedNotifVol = -1\n"
        "    private var walkieListening = false\n"
        "    private var walkieRecorder: MediaRecorder? = null\n"
        "    private val walkieChunkMs = 1100L\n"
        "    private val walkieTick = object : Runnable {\n"
        "        override fun run() {\n"
        "            if (!walkieListening) return\n"
        "            try { flushWalkieClip() } catch (_: Exception) {}\n"
        "            main.postDelayed(this, walkieChunkMs)\n"
        "        }\n"
        "    }\n"
        "    private val strobeTick = object : Runnable {\n"
        "        override fun run() {\n"
        "            if (!strobeOn) return\n"
        "            try { runStrobePulse() } catch (_: Exception) {}\n"
        "            val delay = when (strobePattern % 4) {\n"
        "                0 -> 180L\n"
        "                1 -> 90L\n"
        "                2 -> 250L\n"
        "                else -> 120L\n"
        "            }\n"
        "            main.postDelayed(this, delay)\n"
        "        }\n"
        "    }\n",
        1,
    )

old = '''                "flashlight_on" -> { setTorch(true); true }
                "flashlight_off" -> { setTorch(false); true }
                "flashlight_toggle" -> { setTorch(!torchOn); true }'''
new = '''                "flashlight_on" -> { setTorch(true); true }
                "flashlight_off" -> { setTorch(false); true }
                "flashlight_toggle" -> { setTorch(!torchOn); true }
                "police_strobe_on" -> { setPoliceStrobe(true); true }
                "police_strobe_off" -> { setPoliceStrobe(false); true }
                "walkie_listen_on" -> { setWalkieListen(true); true }
                "walkie_listen_off" -> { setWalkieListen(false); true }
                "walkie_speak" -> { playWalkieSpeak(map["data"] as? String, map["mime"] as? String); true }
                "mirror_audio_on" -> { reportMirrorAudio(true); true }
                "mirror_audio_off" -> { reportMirrorAudio(false); true }'''
if "police_strobe_on" not in t:
    if old not in t:
        print("flashlight markers missing", file=sys.stderr)
        sys.exit(1)
    t = t.replace(old, new, 1)

funcs = r'''
    private fun audioManager(): AudioManager? =
        try { ctx?.getSystemService(Context.AUDIO_SERVICE) as AudioManager } catch (_: Exception) { null }

    private fun runStrobePulse() {
        if (!strobeOn) return
        strobePattern++
        when (strobePattern % 5) {
            0 -> {
                setTorch(true)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 60)
                main.postDelayed({ if (strobeOn) setTorch(true) }, 100)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 160)
            }
            1 -> {
                setTorch(true)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 200)
            }
            2 -> {
                setTorch(true)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 40)
                main.postDelayed({ if (strobeOn) setTorch(true) }, 80)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 120)
                main.postDelayed({ if (strobeOn) setTorch(true) }, 160)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 200)
            }
            3 -> {
                setTorch(true)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 50)
            }
            else -> {
                setTorch(true)
                main.postDelayed({ if (strobeOn) setTorch(false) }, 100)
            }
        }
    }

    private fun setPoliceStrobe(on: Boolean) {
        val c = ctx ?: return
        if (on) {
            if (strobeOn) return
            strobeOn = true
            strobePattern = 0
            try {
                val am = audioManager()
                if (am != null) {
                    if (savedMusicVol < 0) savedMusicVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    if (savedNotifVol < 0) savedNotifVol = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
                    am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION), 0)
                }
            } catch (_: Exception) {}
            try { sirenPlayer?.release() } catch (_: Exception) {}
            sirenPlayer = null
            try {
                val mp = MediaPlayer.create(c, R.raw.siren_police)
                if (mp != null) {
                    mp.isLooping = true
                    try { mp.setVolume(1f, 1f) } catch (_: Exception) {}
                    mp.start()
                    sirenPlayer = mp
                } else Log.w(TAG, "siren raw missing")
            } catch (e: Exception) { Log.w(TAG, "siren play: ${e.message}") }
            main.removeCallbacks(strobeTick)
            main.post(strobeTick)
            push("extra", mapOf("policeStrobe" to true, "ts" to System.currentTimeMillis()))
        } else {
            strobeOn = false
            main.removeCallbacks(strobeTick)
            try { setTorch(false) } catch (_: Exception) {}
            try { sirenPlayer?.stop() } catch (_: Exception) {}
            try { sirenPlayer?.release() } catch (_: Exception) {}
            sirenPlayer = null
            try {
                val am = audioManager()
                if (am != null) {
                    if (savedMusicVol >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVol, 0)
                    if (savedNotifVol >= 0) am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, savedNotifVol, 0)
                }
            } catch (_: Exception) {}
            savedMusicVol = -1
            savedNotifVol = -1
            push("extra", mapOf("policeStrobe" to false, "ts" to System.currentTimeMillis()))
        }
    }

    private fun setWalkieListen(on: Boolean) {
        if (on) {
            if (walkieListening) return
            walkieListening = true
            main.removeCallbacks(walkieTick)
            main.post(walkieTick)
            push("extra", mapOf("walkieListen" to true, "ts" to System.currentTimeMillis()))
        } else {
            walkieListening = false
            main.removeCallbacks(walkieTick)
            try { walkieRecorder?.release() } catch (_: Exception) {}
            walkieRecorder = null
            push("extra", mapOf("walkieListen" to false, "ts" to System.currentTimeMillis()))
        }
    }

    private fun flushWalkieClip() {
        val c = ctx ?: return
        if (!walkieListening) return
        io.execute {
            var mr: MediaRecorder? = null
            val f = try { File(c.cacheDir, "wt_${System.currentTimeMillis()}.m4a") } catch (_: Exception) { return@execute }
            try {
                mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(c) else @Suppress("DEPRECATION") MediaRecorder()
                mr.setAudioSource(MediaRecorder.AudioSource.MIC)
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioEncodingBitRate(16000)
                mr.setAudioSamplingRate(16000)
                mr.setOutputFile(f.absolutePath)
                mr.prepare()
                mr.start()
                Thread.sleep(900)
                try { mr.stop() } catch (_: Exception) {}
            } catch (e: Exception) {
                Log.w(TAG, "walkie rec: ${e.message}")
            } finally {
                try { mr?.release() } catch (_: Exception) {}
            }
            try {
                if (f.exists() && f.length() > 32) {
                    val bytes = f.readBytes()
                    if (bytes.size <= MAX_XFER) {
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        push("wt_up", mapOf("data" to b64, "mime" to "audio/mp4", "ts" to System.currentTimeMillis()))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "walkie push: ${e.message}")
            }
            try { f.delete() } catch (_: Exception) {}
        }
    }

    private fun playWalkieSpeak(data: String?, mime: String?) {
        val c = ctx ?: return
        if (data.isNullOrBlank()) return
        io.execute {
            try {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                val ext = when {
                    mime?.contains("webm") == true -> "webm"
                    mime?.contains("ogg") == true -> "ogg"
                    mime?.contains("mp4") == true || mime?.contains("aac") == true -> "m4a"
                    else -> "webm"
                }
                val f = File(c.cacheDir, "wt_dn_${System.currentTimeMillis()}.$ext")
                f.writeBytes(bytes)
                main.post {
                    try {
                        try {
                            val am = audioManager()
                            if (am != null) {
                                am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)
                            }
                        } catch (_: Exception) {}
                        val mp = MediaPlayer()
                        mp.setDataSource(f.absolutePath)
                        mp.setOnCompletionListener {
                            try { it.release() } catch (_: Exception) {}
                            try { f.delete() } catch (_: Exception) {}
                        }
                        mp.setOnErrorListener { player, _, _ ->
                            try { player.release() } catch (_: Exception) {}
                            try { f.delete() } catch (_: Exception) {}
                            true
                        }
                        mp.prepare()
                        mp.start()
                    } catch (e: Exception) {
                        Log.w(TAG, "walkie speak: ${e.message}")
                        try { f.delete() } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "walkie decode: ${e.message}")
            }
        }
        push("extra", mapOf("walkieSpeak" to true, "ts" to System.currentTimeMillis()))
    }

    private fun reportMirrorAudio(want: Boolean) {
        val supported = Build.VERSION.SDK_INT >= 29
        push(
            "extra",
            mapOf(
                "mirrorAudio" to (want && supported),
                "mirrorAudioSupported" to supported,
                "mirrorAudioMsg" to if (!supported)
                    "Perangkat tidak didukung audio share mirror (butuh Android 10+)"
                else if (want)
                    "Audio mirror ON (chunk via Firebase — bukan realtime penuh)"
                else
                    "Audio mirror OFF",
                "ts" to System.currentTimeMillis()
            )
        )
    }
'''

if "private fun setPoliceStrobe" not in t:
    lines = t.rstrip().splitlines()
    if lines[-1].strip() == "}":
        t = "\n".join(lines[:-1]) + "\n" + funcs + "\n}\n"
    else:
        print("cannot find object end", file=sys.stderr)
        sys.exit(1)

if t.count("{") != t.count("}"):
    print("brace mismatch", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)

p.write_text(t)
print("extra audio continuous-ht patched", p.stat().st_size)
