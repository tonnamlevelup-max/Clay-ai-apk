package app.clay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File

object ImageStore {
    private val dir: File get() = File(ClayApp.instance.filesDir, "images").apply { mkdirs() }

    /** Downscales and stores an image as JPEG. */
    fun save(bytes: ByteArray): ImageAttachment? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return save(bitmap)
    }

    fun save(bitmap: Bitmap, maxDimension: Int = 1568, quality: Int = 82): ImageAttachment? {
        val scaled = scale(bitmap, maxDimension)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val name = newId() + ".jpg"
        return try {
            File(dir, name).writeBytes(out.toByteArray())
            ImageAttachment(fileName = name)
        } catch (e: Exception) { null }
    }

    fun scale(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val largest = maxOf(w, h)
        if (largest <= maxDimension) return bitmap
        val f = maxDimension.toFloat() / largest
        return Bitmap.createScaledBitmap(bitmap, (w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1), true)
    }

    fun data(a: ImageAttachment): ByteArray? = try { File(dir, a.fileName).readBytes() } catch (e: Exception) { null }
    fun file(a: ImageAttachment): File = File(dir, a.fileName)
    fun bitmap(a: ImageAttachment): Bitmap? = data(a)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    fun delete(a: ImageAttachment) { File(dir, a.fileName).delete() }

    fun fromUri(context: Context, uri: Uri): ImageAttachment? = try {
        context.contentResolver.openInputStream(uri)?.use { save(it.readBytes()) }
    } catch (e: Exception) { null }
}

object FileStore {
    private val dir: File get() = File(ClayApp.instance.filesDir, "files").apply { mkdirs() }
    private val textExtensions = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "css", "js", "ts", "py", "swift", "kt",
        "java", "c", "cpp", "h", "rb", "go", "rs", "php", "sql", "yaml", "yml", "log", "ini", "toml", "lua", "sh",
    )

    /** Copies a picked file in. PDFs up to 20 MB, text up to 2 MB. */
    fun import(context: Context, uri: Uri): FileAttachment? {
        val resolver = context.contentResolver
        var name = "file"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        val type = resolver.getType(uri) ?: ""
        val bytes = try { resolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null } ?: return null
        val isPdf = ext == "pdf" || type == "application/pdf"
        val isText = !isPdf && (ext in textExtensions || type.startsWith("text/"))
        if (!isPdf && !isText) return null
        if (isPdf && bytes.size > 20_000_000) return null
        if (isText && bytes.size > 2_000_000) return null
        val stored = newId() + if (isPdf) ".pdf" else ".txt"
        File(dir, stored).writeBytes(bytes)
        return FileAttachment(storedName = stored, displayName = name, mediaType = if (isPdf) "application/pdf" else "text/plain", isText = isText)
    }

    fun data(f: FileAttachment): ByteArray? = try { File(dir, f.storedName).readBytes() } catch (e: Exception) { null }
    fun text(f: FileAttachment): String? = data(f)?.toString(Charsets.UTF_8)
}

/** Exact statistics for CSV/TSV files, so the AI doesn't have to add up numbers itself. */
object CsvAnalyzer {
    fun isTable(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in setOf("csv", "tsv")

    fun parse(text: String, sep: Char): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val s = text.removePrefix("﻿")
        while (i < s.length) {
            val c = s[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { field.append('"'); i++ } else inQuotes = false
                } else field.append(c)
            } else if (c == '"') inQuotes = true
            else if (c == sep) { row.add(field.toString()); field.clear() }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                row.add(field.toString()); field.clear()
                if (!(row.size == 1 && row[0].isEmpty())) rows.add(row)
                row = ArrayList()
            } else field.append(c)
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }

    fun summary(text: String, name: String): String? {
        val sep = if (name.lowercase().endsWith(".tsv")) '\t' else ','
        val rows = parse(text, sep)
        if (rows.size < 2) return null
        val header = rows[0]
        val data = rows.drop(1)
        val sb = StringBuilder("Exact statistics computed by the app for \"$name\" (${data.size} rows, ${header.size} columns):\n")
        for ((ci, col) in header.withIndex()) {
            val values = data.mapNotNull { it.getOrNull(ci)?.trim()?.replace(",", "")?.toDoubleOrNull() }
            if (values.size >= maxOf(1, data.size / 2)) {
                val sum = values.sum()
                sb.append("- $col: count ${values.size}, sum ${fmt(sum)}, mean ${fmt(sum / values.size)}, min ${fmt(values.min())}, max ${fmt(values.max())}\n")
            } else {
                val distinct = data.mapNotNull { it.getOrNull(ci)?.trim() }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
                val top = distinct.entries.sortedByDescending { it.value }.take(5).joinToString(", ") { "${it.key} (${it.value})" }
                sb.append("- $col: ${distinct.size} distinct values; most common: $top\n")
            }
        }
        return sb.toString()
    }

    private fun fmt(d: Double): String = if (d == Math.floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else String.format("%.4f", d)
}
