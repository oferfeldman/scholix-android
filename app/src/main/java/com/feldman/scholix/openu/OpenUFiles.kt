package com.feldman.scholix.openu

import com.feldman.scholix.api.platforms.WebtopDownloadedAttachment
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

/**
 * OpenU files already downloaded, by account, address and name, so course material opened before opens
 * at once, and still opens without a connection. Lives in the app's cache and keeps itself under [limit].
 */
internal class OpenUFiles(private val root: File, private val limit: Long = 300L * 1024 * 1024,
    private val now: () -> Long = System::currentTimeMillis) {

    /** [download] writes the file it is given and returns its type; [named] may finish the name once that is known. */
    suspend fun open(account: String, url: String, name: String, named: (type: String) -> String = { name },
                     download: suspend (File) -> String): WebtopDownloadedAttachment {
        val key = hash("$account\n$url\n$name")
        val saved = if (keeps(url)) newest(key) else null
        if (saved != null && now() - stamp(saved.file) in 0L until FRESH_MS) {
            saved.file.parentFile?.setLastModified(now()) // Used last, so dropped last.
            return saved
        }
        root.mkdirs()
        val work = File.createTempFile("download-", ".part", root)
        try {
            val type = try { download(work) }
            catch (e: CancellationException) { throw e }
            catch (e: IOException) { return saved ?: throw e }
            // Beside the copy it replaces, which someone may still be reading.
            val folder = File(root, "$key-${maxOf(now(), (saved?.let { stamp(it.file) } ?: 0L) + 1)}-${work.name.hashCode().toUInt()}")
            val file = File(folder, named(type).takeUnless { it in setOf(".", "..", TYPE) } ?: "attachment")
            if (!folder.mkdirs() || !work.renameTo(file)) throw IOException("Could not save the file.")
            File(folder, TYPE).writeText(type)
            folder.setLastModified(now())
            trim(folder)
            return WebtopDownloadedAttachment(file, type)
        } finally { work.delete() }
    }

    private fun newest(key: String): WebtopDownloadedAttachment? = root.listFiles().orEmpty()
        .filter { it.isDirectory && it.name.startsWith("$key-") }.sortedByDescending(::savedAt)
        .firstNotNullOfOrNull { folder ->
            val type = File(folder, TYPE).takeIf { it.isFile }?.readText()
            val file = folder.listFiles().orEmpty().singleOrNull { it.name != TYPE && it.length() > 0 }
            if (type.isNullOrBlank() || file == null) null else WebtopDownloadedAttachment(file, type)
        }

    private fun stamp(file: File) = file.parentFile?.let(::savedAt) ?: 0L
    private fun savedAt(folder: File) = folder.name.split('-').getOrNull(1)?.toLongOrNull() ?: 0L

    private fun trim(kept: File) {
        val seen = mutableSetOf(kept.name.substringBefore('-'))
        var total = 0L
        root.listFiles().orEmpty().map { it to it.lastModified() }.sortedByDescending { if (it.first == kept) Long.MAX_VALUE else it.second }
            .forEach { (entry, used) ->
                val size = entry.walk().filter { it.isFile }.sumOf { it.length() }
                val spare = now() - used > SPARE_MS
                val superseded = entry != kept && !(entry.isDirectory && seen.add(entry.name.substringBefore('-')))
                if (entry != kept && (total + size > limit || superseded) && spare) entry.deleteRecursively() else total += size
            }
    }

    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .take(16).joinToString("") { "%02x".format(it) }

    companion object {
        /** How long course material is trusted without asking OpenU again. */
        const val FRESH_MS = 24 * 60 * 60 * 1000L
        /** Files opened this recently may still be on screen, here or in another app. */
        private const val SPARE_MS = 60 * 60 * 1000L
        private const val TYPE = ".type"

        /** Material the course publishes. Drafts, submissions and feedback change under the same address. */
        fun keeps(url: String): Boolean = runCatching { URI(url) }.getOrNull()?.path.orEmpty().let { path ->
            (path.startsWith("/pluginfile.php/") && !Regex("submission|feedback|draft", RegexOption.IGNORE_CASE).containsMatchIn(path)) ||
                path == "/local/ouil_ebook/signedpdf.php" || path == "/pls/myopr/booklet.download"
        }
    }
}
