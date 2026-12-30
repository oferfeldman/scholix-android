package com.feldman.scholix.moments

/** One notification of the Webtop app. */
data class WebtopNote(val key: String, val title: String, val text: String, val postedAt: Long) {
    private val words = plain("$title $text")

    /** "New message from <sender>", with the subject in the title. */
    fun isAbout(message: MessageRow): Boolean = MESSAGE in text && namesPerson(message.sender) && names(message.subject)

    /** "A grade was entered for you in <test> in <subject> on <date>". */
    fun isAbout(grade: GradeRow): Boolean = GRADE in text && names(grade.name) && names(grade.subject) &&
        // The same test name comes back every term, so the day must fit too when both say one.
        (DATE.find(text)?.value to MomentCards.day(grade.date)).let { (said, saved) -> said == null || saved == null || said == saved }

    /** Webtop's exact words for these two have not been seen, so the topic is enough, and the day when it says one. */
    fun isAboutSchedule(date: String): Boolean = SCHEDULE.any { it in "$title $text" } &&
        (DATE.find("$title $text")?.value.let { it == null || it == MomentCards.day(date) })

    fun isAboutAttendance(): Boolean = ATTENDANCE.any { it in "$title $text" }

    /** The notification puts the family name first and the inbox puts it last. */
    private fun namesPerson(name: String): Boolean {
        val said = words(text)
        return words(name).let { it.isNotEmpty() && said.containsAll(it) }
    }

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}\"'״׳]+")).filter { it.isNotEmpty() }.toSet()

    private fun names(part: String): Boolean = plain(part).let { it.isNotEmpty() && it in words }

    companion object {
        private const val MESSAGE = "הודעה חדשה"
        private const val GRADE = "ציון"
        private val SCHEDULE = listOf("מערכת", "שיעור", "מילוי מקום")
        private val ATTENDANCE = listOf("נוכחות", "איחור", "חיסור", "היעדר", "התנהגות")
        private val DATE = Regex("""\d{2}/\d{2}/\d{4}""")

        /** Webtop spaces and marks the same words differently in its app and its server. */
        private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
    }
}
