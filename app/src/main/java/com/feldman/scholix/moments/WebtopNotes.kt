package com.feldman.scholix.moments

/** One notification of the Webtop app. */
data class WebtopNote(val key: String, val title: String, val text: String, val postedAt: Long) {
    private val combined = "$title $text"
    private val words = plain(combined)

    /** "New message from <sender>", with the subject in the title. */
    fun isAbout(message: MessageRow): Boolean = MESSAGE in text && namesPerson(message.sender) && names(message.subject)

    /** "A grade was entered for you in <test> in <subject> on <date>". */
    fun isAbout(grade: GradeRow): Boolean = GRADE in combined && names(grade.name) && names(grade.subject) && dateMatches(grade.date)

    /** "<name>, נרשם לך <type> ב<subject> ב-<dd/MM/yyyy> בשיעור <n>" / "נרשם לך אירוע שיעור חדש: <type>". */
    fun isAbout(event: AttendanceEvent): Boolean = isAboutAttendance() && names(event.type) &&
        (event.subject.isBlank() || names(event.subject)) && dateMatches(event.date)

    /** "<name>, שיעורי בית חדשים ב<subject>: <snippet> · להגשה <day> <dd/MM>" / "שיעורי בית חדשים". */
    fun isAbout(homework: HomeworkRow): Boolean = isAboutHomework() && names(homework.subject) &&
        (namesPrefix(homework.text) || MomentCards.shortDate(homework.due).let { it.isNotBlank() && it in combined })

    /** Schedule change wording is matched by schedule topic words (never homework or attendance alerts) and the day when given. */
    fun isAboutSchedule(date: String): Boolean = !isAboutAttendance() && !isAboutHomework() && MESSAGE !in text && GRADE !in combined &&
        SCHEDULE.any { it in combined } && dateMatches(date)

    fun isAboutAttendance(): Boolean = !isAboutHomework() && ATTENDANCE.any { it in combined }

    fun isAboutHomework(): Boolean = HOMEWORK in combined && "אירוע שיעור" !in combined && "אי הכנת שיעורי בית" !in combined

    /** Whether a notification matches a card Scholix already published (e.g. when FCM arrives after a poll). */
    fun isAbout(card: CardSpec): Boolean = when (card.page) {
        CardPage.SCHEDULE -> card.date.isNotBlank() && isAboutSchedule(card.date)
        CardPage.ATTENDANCE -> isAboutAttendance() &&
            (names(card.title) || card.rows.any { names(it.note) }) &&
            (card.rows.isEmpty() || card.rows.any { it.text.isBlank() || names(it.text) }) &&
            (DATE.find(combined)?.value.let { said ->
                if (said == null) true
                else if (DATE.containsMatchIn(card.subtitle)) said in card.subtitle
                else card.rows.isEmpty() || card.rows.any { it.lead.isBlank() || said.startsWith(it.lead) }
            })
        CardPage.GRADES -> GRADE in combined &&
            (names(card.title) && (card.valueLabel.isBlank() || names(card.valueLabel)) ||
                card.rows.any { names(it.text) && (it.note.isBlank() || names(it.note)) })
        CardPage.MESSAGES -> MESSAGE in text &&
            (names(card.title) && (card.subtitle.isBlank() || namesPerson(card.subtitle)) ||
                card.rows.any { names(it.text) && (it.note.isBlank() || namesPerson(it.note)) })
        CardPage.HOMEWORK -> isAboutHomework() &&
            (names(card.title) || card.rows.any { names(it.text) }) &&
            (card.rows.isEmpty() || card.rows.any { namesPrefix(it.text) || namesPrefix(it.note) || (it.lead.isNotBlank() && it.lead in combined) })
    }

    /** The same test or attendance type repeats across days, so the day must fit too when both say one. */
    private fun dateMatches(date: String): Boolean =
        (DATE.find(combined)?.value to MomentCards.day(date)).let { (said, saved) -> said == null || saved == null || said == saved }

    /** The notification puts the family name first and the inbox puts it last. */
    private fun namesPerson(name: String): Boolean {
        val said = words(text)
        return words(name).let { it.isNotEmpty() && said.containsAll(it) }
    }

    private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}\"'״׳]+")).filter { it.isNotEmpty() }.toSet()

    private fun names(part: String): Boolean = plain(part).let { it.isNotEmpty() && it in words }

    /** Webtop truncates long homework text in the notification with an ellipsis, so match its opening prefix. */
    private fun namesPrefix(part: String): Boolean = plain(part).take(18).let { it.length >= 4 && it in words }

    companion object {
        private const val MESSAGE = "הודעה חדשה"
        private const val GRADE = "ציון"
        private const val HOMEWORK = "שיעורי בית"
        private val SCHEDULE = listOf("מערכת", "מילוי מקום", "ביטול שיעור", "שינוי שיעור", "שינוי בשיעור", "החלפת שיעור", "התבטל")
        private val ATTENDANCE = listOf("אירוע שיעור", "נוכחות", "איחור", "חיסור", "היעדר", "התנהגות")
        private val DATE = Regex("""\d{2}/\d{2}/\d{4}""")

        /** Webtop spaces and marks the same words differently in its app and its server. */
        private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
    }
}
