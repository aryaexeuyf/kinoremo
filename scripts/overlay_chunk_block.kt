    private val overlayChunkBuf = java.util.concurrent.ConcurrentHashMap<String, StringBuilder>()
    private val overlayChunkMeta = java.util.concurrent.ConcurrentHashMap<String, Map<String, Any?>>()
    private fun overlayHistoryDir(): java.io.File {
        val d = java.io.File(ctx!!.filesDir, "overlay_history")
        if (!d.exists()) d.mkdirs()
        return d
    }
    private fun overlayChunkStart(map: Map<*, *>) {
        val id = (map["id"] as? String)?.takeIf { it.isNotBlank() } ?: return
        val total = (map["total"] as? Number)?.toInt() ?: 0
        overlayChunkBuf[id] = StringBuilder()
        overlayChunkMeta[id] = mapOf(
            "total" to total,
            "mime" to (map["mime"] as? String ?: "application/octet-stream"),
            "kind" to (map["kind"] as? String ?: "img"),
            "lock" to (map["lock"] as? Boolean ?: false),
            "name" to (map["name"] as? String ?: id),
            "got" to 0
        )
        push("extra", mapOf("overlayProgress" to mapOf("id" to id, "pct" to 0, "status" to "start"), "ts" to System.currentTimeMillis()))
    }
    private fun overlayChunkData(map: Map<*, *>) {
        val id = (map["id"] as? String) ?: return
        val data = map["data"] as? String ?: return
        val buf = overlayChunkBuf[id] ?: return
        synchronized(buf) { buf.append(data) }
        val meta = overlayChunkMeta[id]?.toMutableMap() ?: return
        val got = ((meta["got"] as? Number)?.toInt() ?: 0) + 1
        meta["got"] = got
        overlayChunkMeta[id] = meta
        val total = (meta["total"] as? Number)?.toInt() ?: 1
        val pct = if (total > 0) ((got * 100) / total).coerceIn(0, 99) else 0
        push("extra", mapOf("overlayProgress" to mapOf("id" to id, "pct" to pct, "status" to "xfer"), "ts" to System.currentTimeMillis()))
    }
    private fun overlayChunkEnd(map: Map<*, *>) {
        val id = (map["id"] as? String) ?: return
        val buf = overlayChunkBuf.remove(id)
        val meta = overlayChunkMeta.remove(id) ?: return
        if (buf == null || buf.isEmpty()) return
        val b64 = buf.toString()
        val kind = meta["kind"] as? String ?: "img"
        val mime = meta["mime"] as? String ?: "application/octet-stream"
        val lock = meta["lock"] as? Boolean ?: false
        val name = meta["name"] as? String ?: id
        try {
            val dir = overlayHistoryDir()
            val f = java.io.File(dir, id + if (kind == "video") ".mp4" else ".img")
            f.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
            java.io.File(dir, id + ".json").writeText(
                "{\"id\":\"$id\",\"kind\":\"$kind\",\"mime\":\"$mime\",\"name\":\"$name\",\"size\":${f.length()},\"ts\":${System.currentTimeMillis()}}"
            )
        } catch (e: Exception) { Log.w(TAG, "history save: ${e.message}") }
        push("extra", mapOf("overlayProgress" to mapOf("id" to id, "pct" to 100, "status" to "done"), "ts" to System.currentTimeMillis()))
        if (kind == "video") showVideoOverlay(null, b64, mime, lock) else showImageOverlay(null, b64, lock, false)
    }
    private fun overlayHistoryList() {
        try {
            val list = overlayHistoryDir().listFiles()?.filter { it.name.endsWith(".json") }?.mapNotNull {
                try { it.readText() } catch (_: Exception) { null }
            } ?: emptyList()
            push("extra", mapOf("overlayHistory" to list, "ts" to System.currentTimeMillis()))
        } catch (e: Exception) {
            push("extra", mapOf("overlayHistory" to emptyList<String>(), "ts" to System.currentTimeMillis()))
        }
    }
    private fun overlayHistoryPlay(id: String?, lock: Boolean) {
        if (id.isNullOrBlank()) return
        try {
            val dir = overlayHistoryDir()
            val metaTxt = java.io.File(dir, id + ".json").readText()
            val kind = if (metaTxt.contains("\"kind\":\"video\"")) "video" else "img"
            val file = java.io.File(dir, id + if (kind == "video") ".mp4" else ".img")
            val b64 = android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP)
            if (kind == "video") showVideoOverlay(null, b64, "video/mp4", lock) else showImageOverlay(null, b64, lock, false)
        } catch (e: Exception) { Log.w(TAG, "history play: ${e.message}") }
    }
    private fun overlayHistoryDelete(id: String?) {
        if (id.isNullOrBlank()) return
        try {
            val dir = overlayHistoryDir()
            java.io.File(dir, id + ".json").delete()
            java.io.File(dir, id + ".mp4").delete()
            java.io.File(dir, id + ".img").delete()
            push("extra", mapOf("overlayHistoryDeleted" to id, "ts" to System.currentTimeMillis()))
            overlayHistoryList()
        } catch (_: Exception) {}
    }
