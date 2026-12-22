package com.feldman.scholix.lemida

import org.jsoup.Jsoup
import java.net.URI

/** The files inside a Lemida folder ("רשימות השיעורים שלי"), read from the folder's own page. */
internal object LemidaFolder {
    /**
     * Every file of [folder] in the page's order. A file's id is the folder's plus its path inside
     * it, so a star or a note written on it survives a refresh; a folder within the folder becomes
     * the file's section.
     */
    fun files(html: String, folder: LemidaMaterial): List<LemidaMaterial> {
        val doc = Jsoup.parse(html, "${LemidaParser.BASE}/")
        if (!LemidaParser.authenticated(html)) throw LemidaSessionExpired()
        return doc.select("a[href*=/mod_folder/content/]").mapNotNull { link ->
            val url = link.absUrl("href").substringBefore('#')
            if (!LemidaPdf.allowedUrl(url)) return@mapNotNull null
            val path = runCatching { URI(url).path }.getOrNull()?.substringAfter("/mod_folder/content/", "")
                ?.substringAfter('/')?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = path.substringAfterLast('/')
            val parent = path.substringBeforeLast('/', "")
            LemidaMaterial("${folder.id}/$path", folder.courseId, folder.course,
                section = parent.ifBlank { folder.title }, sectionIndex = folder.sectionIndex,
                title = if (isPdf(name)) name.dropLast(4) else name, type = "resource", url = url)
        }.distinctBy { it.id }
    }

    fun isPdf(file: LemidaMaterial): Boolean = isPdf(runCatching { URI(file.url).path }.getOrNull().orEmpty())

    private fun isPdf(name: String) = name.endsWith(".pdf", ignoreCase = true)
}
