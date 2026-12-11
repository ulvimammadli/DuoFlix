package com.blue.dualsub

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.storage.StorageManager
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

object Media {
    val VIDEO_EXT = setOf("mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "wmv", "mpg", "mpeg")
    val SUB_EXT = setOf("srt", "vtt")
    fun isVideo(f: File) = f.extension.lowercase() in VIDEO_EXT
    fun isSub(f: File) = f.extension.lowercase() in SUB_EXT
}

data class VideoItem(val path: String, val name: String, val size: Long, val modified: Long) {
    companion object {
        fun of(f: File) = VideoItem(f.absolutePath, f.name, f.length(), f.lastModified())
    }
}

data class StorageInfo(val name: String, val dir: File, val removable: Boolean, val total: Long, val free: Long)

/** Same volume discovery as before (StorageManager, /storage fallback), plus names and free space. */
object Storage {
    fun list(ctx: Context): List<StorageInfo> {
        val out = ArrayList<StorageInfo>()
        val sm = ctx.getSystemService(StorageManager::class.java)
        for (v in sm.storageVolumes) {
            val dir: File? = if (Build.VERSION.SDK_INT >= 30) v.directory else null
            if (dir != null && v.state == Environment.MEDIA_MOUNTED) {
                val name = if (v.isPrimary) "Internal storage" else (v.getDescription(ctx) ?: dir.name)
                out.add(info(name, dir, v.isRemovable))
            }
        }
        if (out.isEmpty()) {
            File("/storage").listFiles()?.filter { it.name != "self" && it.canRead() }?.forEach {
                val internal = it.name == "emulated"
                out.add(info(if (internal) "Internal storage" else it.name, it, !internal))
            }
        }
        return out
    }

    private fun info(name: String, dir: File, removable: Boolean): StorageInfo {
        var total = 0L
        var free = 0L
        try {
            val s = StatFs(dir.path)
            total = s.totalBytes
            free = s.availableBytes
        } catch (e: Exception) {
            // leave unknown
        }
        return StorageInfo(name, dir, removable, total, free)
    }
}

/** Remembers video durations (filled in when thumbnails are generated and when playback stops). */
object Meta {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) {
        sp = ctx.applicationContext.getSharedPreferences("meta", Context.MODE_PRIVATE)
    }

    fun duration(path: String): Long = sp.getLong("d:$path", 0L)
    fun setDuration(path: String, ms: Long) {
        if (ms > 0 && sp.getLong("d:$path", 0L) != ms) sp.edit().putLong("d:$path", ms).apply()
    }
}

object Library {
    @Volatile var items: List<VideoItem> = emptyList()
    @Volatile var scanning = false
    @Volatile var loaded = false

    private val main = Handler(Looper.getMainLooper())
    private val skip = setOf("android", "lost.dir", "system volume information", "\$recycle.bin", "thumbnails")
    private var pendingRoots: List<File>? = null
    private var pendingDone: (() -> Unit)? = null

    /** Call on the main thread. [done] runs on the main thread when the scan finishes. */
    fun scan(roots: List<File>, done: () -> Unit) {
        if (scanning) {
            pendingRoots = roots
            pendingDone = done
            return
        }
        scanning = true
        Thread {
            val out = ArrayList<VideoItem>()
            for (r in roots) walk(r, 0, out)
            main.post {
                items = out
                loaded = true
                scanning = false
                done()
                val p = pendingRoots
                val pd = pendingDone
                pendingRoots = null
                pendingDone = null
                if (p != null && pd != null) scan(p, pd)
            }
        }.start()
    }

    private fun walk(dir: File, depth: Int, out: ArrayList<VideoItem>) {
        if (depth > 8 || out.size >= 5000) return
        val kids = try { dir.listFiles() } catch (e: Exception) { null } ?: return
        for (f in kids) {
            if (f.name.startsWith(".")) continue
            if (f.isDirectory) {
                if (f.name.lowercase() !in skip) walk(f, depth + 1, out)
            } else if (Media.isVideo(f)) {
                out.add(VideoItem.of(f))
            }
        }
    }

    /** mode: 0 = name, 1 = date (newest first), 2 = size (largest first) */
    fun sorted(mode: Int, list: List<VideoItem> = items): List<VideoItem> = when (mode) {
        1 -> list.sortedByDescending { it.modified }
        2 -> list.sortedByDescending { it.size }
        else -> list.sortedBy { it.name.lowercase() }
    }
}

/** Thumbnails generated from the video files themselves, cached in memory and on disk. */
object Thumbs {
    private lateinit var dir: File
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    private val waiting = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun init(ctx: Context) {
        dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
    }

    fun clear() {
        cache.evictAll()
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun keyOf(item: VideoItem, w: Int): String {
        val md = MessageDigest.getInstance("MD5").digest("${item.path}|${item.size}|${item.modified}".toByteArray())
        return md.joinToString("") { "%02x".format(it) } + "_" + w
    }

    /** Call on the main thread; [cb] is invoked on the main thread (null bitmap = failed). */
    fun load(item: VideoItem, w: Int, cb: (Bitmap?) -> Unit) {
        val key = keyOf(item, w)
        val hit = cache.get(key)
        if (hit != null) {
            cb(hit)
            return
        }
        val list = waiting[key]
        if (list != null) {
            list.add(cb)
            return
        }
        waiting[key] = arrayListOf(cb)
        pool.execute {
            val bmp = try { fetch(item, key, w) } catch (e: Throwable) { null }
            main.post {
                if (bmp != null) cache.put(key, bmp)
                waiting.remove(key)?.forEach { it(bmp) }
            }
        }
    }

    private fun fetch(item: VideoItem, key: String, w: Int): Bitmap? {
        val f = File(dir, "$key.jpg")
        if (f.exists()) {
            val b = BitmapFactory.decodeFile(f.path)
            if (b != null) return b
        }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(item.path)
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (durMs > 0) Meta.setDuration(item.path, durMs)
            var vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = vw; vw = vh; vh = t }
            val h = if (vw > 0 && vh > 0) (w.toLong() * vh / vw).toInt().coerceAtLeast(1) else w * 9 / 16
            val timeUs = if (durMs > 0) durMs * 1000L / 8 else 5_000_000L
            val bmp = r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
            if (bmp != null) {
                try {
                    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                } catch (e: Exception) {
                    // cache write is best-effort
                }
            }
            return bmp
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }
}
