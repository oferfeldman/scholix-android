package com.feldman.scholix.lemida

import java.io.File
import java.security.MessageDigest

/**
 * Lemida PDFs already downloaded, by account and address, so a file opened before opens at once and
 * without a connection. Lives in the app's cache: Android may clear it, and it keeps itself under [limit].
 * A changed file is saved beside the one it replaces, which someone may still be reading.
 */
internal class LemidaFiles(private val root: File, private val limit: Long = 200L * 1024 * 1024,
    private val now: () -> Long = System::currentTimeMillis) {
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .take(16).joinToString("") { "%02x".format(it) }
    private fun directory(account: String) = File(root, hash(account))
    private fun versions(account: String, url: String): List<File> {
        val prefix = "${hash(url)}-"
        return directory(account).listFiles().orEmpty().filter { it.name.startsWith(prefix) && it.extension == "pdf" }
            .sortedByDescending { savedAt(it) }
    }
    private fun savedAt(file: File) = file.nameWithoutExtension.substringAfterLast('-').toLongOrNull() ?: 0L

    /** The newest saved copy, or null. */
    fun find(account: String, url: String): File? = versions(account, url).firstOrNull {
        runCatching { LemidaPdf.requireFile(it) }.isSuccess
    }

    /** Whether [file] was last compared with Lemida too long ago to trust without asking again. */
    fun old(file: File): Boolean = now() - file.lastModified() !in 0L..CHECK_AFTER_MS

    /** An empty file to download into; it is not found until [keep] accepts it. */
    fun begin(account: String): File = File.createTempFile("download-", ".part", directory(account).apply { mkdirs() })

    /** Takes a finished download. The same bytes as before give back the same file, marked as checked. */
    fun keep(account: String, url: String, download: File): File {
        LemidaPdf.requireFile(download)
        val previous = find(account, url)
        val kept = if (previous != null && same(previous, download)) {
            download.delete()
            previous
        } else {
            val stamp = maxOf(now(), (previous?.let(::savedAt) ?: 0L) + 1)
            File(directory(account), "${hash(url)}-$stamp.pdf").also {
                if (!download.renameTo(it)) throw java.io.IOException("Could not save the PDF.")
            }
        }
        kept.setLastModified(now())
        trim(account, kept)
        return kept
    }

    private fun same(first: File, second: File): Boolean {
        if (first.length() != second.length()) return false
        first.inputStream().buffered().use { a ->
            second.inputStream().buffered().use { b ->
                while (true) { val byte = a.read(); if (byte != b.read()) return false; if (byte < 0) return true }
            }
        }
    }

    private fun trim(account: String, kept: File) {
        // Only the account in use keeps files here.
        root.listFiles()?.filter { it != directory(account) }?.forEach { it.deleteRecursively() }
        val files = directory(account).listFiles().orEmpty().sortedByDescending { it.lastModified() }
        val seen = mutableSetOf(kept.name.substringBefore('-'))
        var total = kept.length()
        files.filter { it != kept }.forEach { file ->
            val aged = now() - file.lastModified() > SPARE_MS
            if (file.extension != "pdf") { if (aged) file.delete(); return@forEach }
            val superseded = !seen.add(file.name.substringBefore('-'))
            total += file.length()
            if (total > limit || superseded && aged) { total -= file.length(); file.delete() }
        }
    }

    companion object {
        const val CHECK_AFTER_MS = 12 * 60 * 60 * 1000L
        /** How long a replaced copy, or a download cut off by the app closing, is left alone. */
        private const val SPARE_MS = 60 * 60 * 1000L
    }
}
