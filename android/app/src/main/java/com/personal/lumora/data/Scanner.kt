package com.personal.lumora.data

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.FileOutputStream

object Scanner {
    private val videoExt = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "avi", "ts")
    private val subExt = listOf("srt", "vtt")
    private val leadingNumber = Regex("""^\s*\d+\s*[-.)_]?\s*""")

    val natural: Comparator<String> = Comparator { a, b ->
        val pa = Regex("""\d+|\D+""").findAll(a.lowercase()).map { it.value }.toList()
        val pb = Regex("""\d+|\D+""").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(pa.size, pb.size)) {
            val x = pa[i]; val y = pb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                val nx = x.toBigInteger(); val ny = y.toBigInteger(); nx.compareTo(ny)
            } else x.compareTo(y)
            if (c != 0) return@Comparator c
        }
        pa.size - pb.size
    }

    fun prettyName(name: String): String {
        val base = name.substringBeforeLast('.', name).replace('_', ' ')
        return leadingNumber.replace(base, "").trim().ifEmpty { name }
    }

    private fun isVideo(f: File) = f.isFile && !f.name.startsWith(".") && f.extension.lowercase() in videoExt

    fun scan(root: String): Course {
        val rootFile = File(root)
        val sections = mutableListOf<Section>()

        fun lecturesIn(dir: File): List<Lecture> {
            val files = dir.listFiles()?.toList().orEmpty()
            return files.filter(::isVideo).sortedWith(compareBy(natural) { it.name }).map { f ->
                val base = f.nameWithoutExtension
                val sub = files.firstOrNull { it.isFile && it.extension.lowercase() in subExt && it.name.startsWith(base) }
                Lecture(
                    id = f.relativeTo(rootFile).invariantSeparatorsPath,
                    title = prettyName(f.name),
                    file = f,
                    subtitle = sub,
                )
            }
        }

        fun walk(dir: File, prefix: String) {
            val dirs = dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedWith(compareBy(natural) { it.name }).orEmpty()
            for (d in dirs) {
                val title = if (prefix.isEmpty()) prettyName(d.name) else "$prefix / ${prettyName(d.name)}"
                val lectures = lecturesIn(d)
                if (lectures.isNotEmpty()) sections += Section(title, lectures)
                walk(d, title)
            }
        }

        val top = lecturesIn(rootFile)
        if (top.isNotEmpty()) sections += Section("Introduction", top)
        walk(rootFile, "")

        var i = 0
        sections.forEach { s -> s.lectures.forEach { it.index = ++i } }
        return Course(root, rootFile.name, sections)
    }

    fun countLectures(root: String): Int =
        File(root).walkTopDown().count { isVideo(it) }

    private val pageExt = setOf("html", "htm")
    private val mobileSuffix = Regex("""[\s._-]*mobile$""", RegexOption.IGNORE_CASE)

    /**
     * The HTML page of a text course (a folder with a course page and no videos), or null.
     * A course can ship "<name>.html" for desktop and "<name> mobile.html" for the phone;
     * the phone prefers the mobile page and falls back to the other one.
     * Callers check that the folder has no videos first.
     */
    fun textPage(root: String): File? {
        val pages = File(root).listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in pageExt }
            ?.sortedWith(compareBy(natural) { it.name })
            .orEmpty()
        return pages.firstOrNull { mobileSuffix.containsMatchIn(it.nameWithoutExtension) } ?: pages.firstOrNull()
    }

    /** [textPage] for a folder that has no videos; null for video courses. */
    fun textCoursePage(root: String): File? =
        textPage(root)?.takeIf { page -> File(root).walkTopDown().none { isVideo(it) } }

    private inline fun <T> retrieve(file: File, block: (MediaMetadataRetriever) -> T): T? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            block(r)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    fun durationMs(file: File): Long =
        retrieve(file) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } ?: 0L

    /** Course thumbnail = a frame from the first video, cached as JPEG. */
    fun thumbnail(root: String, cacheDir: File): File? {
        val out = File(cacheDir, "thumbs/${root.hashCode()}.jpg")
        if (out.exists()) return out
        val first = File(root).walkTopDown().filter(::isVideo).sortedWith(compareBy(natural) { it.path }).firstOrNull() ?: return null
        val frame = retrieve(first) {
            it.getFrameAtTime(8_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } ?: return null
        val scale = 320f / maxOf(frame.width, frame.height)
        val bmp = Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
        return runCatching {
            out.parentFile?.mkdirs()
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            out
        }.getOrNull()
    }
}
