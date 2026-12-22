package com.feldman.scholix.lemida

import java.time.Instant

/** Courses under one heading of the courses page. */
internal data class LemidaCourseGroup(val title: String, val courses: List<LemidaCourse>, val folded: Boolean = false)

/** How the courses page and a course's own page are put in order. */
internal object LemidaOrganizer {
    /**
     * Starred courses, then the semester that is on now, then earlier ones (folded), then courses
     * with next to nothing in them (folded). Semesters come from the start date Lemida gives each
     * course; until one is known, all courses share a heading, newest content first.
     */
    fun groups(courses: List<LemidaCourse>, starred: Set<Int>, materials: List<LemidaMaterial>, homework: List<Homework>,
               now: Long): List<LemidaCourseGroup> {
        val newest = newestByCourse(materials, homework)
        val size = materials.groupingBy { it.courseId }.eachCount()
        val byNewest = courses.sortedByDescending { newest[it.id] ?: 0L }
        val (favourite, others) = byNewest.partition { it.id in starred }
        val (minor, main) = others.partition { isMinor(it, size[it.id] ?: 0, homework) }
        val terms = main.groupBy { term(it.start) }
        // The latest semester that has begun; one that only starts later still shows, above it.
        val started = terms.filterKeys { it != null && it.startsBefore(now) }.keys.filterNotNull().maxOrNull()
        return buildList {
            if (favourite.isNotEmpty()) add(LemidaCourseGroup("Favourites", favourite))
            terms.entries.sortedWith(compareByDescending(nullsFirst<Term>()) { it.key }).forEach { (term, list) ->
                add(LemidaCourseGroup(term?.name ?: if (terms.size == 1) "Your courses" else "Other courses", list,
                    folded = term != null && started != null && term < started))
            }
            if (minor.isNotEmpty()) add(if (isEmpty()) LemidaCourseGroup("Your courses", minor)
                else LemidaCourseGroup("Little or nothing posted", minor, folded = true))
        }
    }

    /** Compliance modules, and course sites a lecturer opened and never used. */
    private fun isMinor(course: LemidaCourse, materials: Int, homework: List<Homework>) =
        course.name.startsWith("לומדה") || materials <= 1 && homework.none { it.courseId == course.id }

    /** Moodle numbers modules as they are created, so the largest is the newest. */
    fun number(id: String): Long = id.substringBefore('/').substringAfterLast(':').toLongOrNull() ?: 0L

    private fun newestByCourse(materials: List<LemidaMaterial>, homework: List<Homework>): Map<Int, Long> =
        (materials.map { it.courseId to number(it.id) } + homework.map { it.courseId to number(it.id) })
            .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }

    /** The [count] newest things posted in a course; its running text isn't one. */
    fun newest(materials: List<LemidaMaterial>, count: Int = 3): List<LemidaMaterial> =
        materials.filter { !it.isText }.sortedByDescending { number(it.id) }.take(count)

    /** A course's sections in Lemida's order. */
    fun sections(materials: List<LemidaMaterial>): List<LemidaSection> =
        materials.groupBy { it.sectionIndex to it.section }.map { (key, items) -> LemidaSection(key.first, key.second.ifBlank { "General" }, items) }
            .sortedBy { it.index }

    /** The section last added to: this week's, in a course organised by weeks. */
    fun current(sections: List<LemidaSection>): LemidaSection? =
        sections.maxByOrNull { section -> section.items.filter { !it.isText }.maxOfOrNull { number(it.id) } ?: 0L }

    /** An Israeli academic semester: A from autumn, B from February, summer from July. */
    internal data class Term(val year: Int, val part: Int) : Comparable<Term> {
        val name get() = when (part) {
            0 -> "Semester A"
            1 -> "Semester B"
            else -> "Summer semester"
        } + " · $year–${(year + 1) % 100}"
        fun startsBefore(now: Long) = term(now / 1000)?.let { this <= it } != false
        override fun compareTo(other: Term) = compareValuesBy(this, other, { it.year }, { it.part })
    }

    fun term(startSeconds: Long): Term? {
        if (startSeconds <= 0) return null
        val date = Instant.ofEpochSecond(startSeconds).atZone(LemidaDue.zone)
        return when (date.monthValue) {
            in 9..12 -> Term(date.year, 0)
            1 -> Term(date.year - 1, 0)
            in 2..6 -> Term(date.year - 1, 1)
            else -> Term(date.year - 1, 2)
        }
    }
}

internal data class LemidaSection(val index: Int, val title: String, val items: List<LemidaMaterial>)
