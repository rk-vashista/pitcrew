package dev.pitcrew.tools.notifications

/**
 * Which of the phone app's call notification actions answers and which declines, and whether the notification comes from
 * a phone app at all. Pure text rules, so they are tested on the JVM; [CallNotifications] feeds them from Android.
 *
 * An action is found by its title because the incoming-call notification of many phone apps is plain actions, not a
 * `CallStyle`. The titles are in the user's language, so the common ones are listed.
 */
internal object CallNotificationActions {
    private val answerTitles = listOf(
        "answer", "accept", "pick up", // English
        "antworten", "annehmen", // German
        "répondre", "repondre", "décrocher", "decrocher", "accepter", // French
        "responder", "contestar", "atender", "aceptar", "aceitar", // Spanish, Portuguese
        "rispondi", "accetta", // Italian
        "ответить", "принять", // Russian
        "उत्तर", "जवाब", "स्वीकार", "उठाएं", "उठाओ", // Hindi
        "yanıtla", "cevapla", // Turkish
        "antwoord", "opnemen", "beantwoorden", // Dutch
        "odbierz", "odpowiedz", // Polish
        "svara", "besvara", // Swedish
        "応答", "出る", "接听", "接聽", "응답", "수락", "الرد", "رد",
    )

    private val declineTitles = listOf(
        "decline", "reject", "dismiss", "hang up", "ignore", "refuse", "end call", "end",
        "ablehnen", "abweisen", "auflegen", "refuser", "rejeter", "raccrocher", "rechazar", "colgar", "rejeitar", "recusar", "desligar",
        "rifiuta", "rifiutare", "отклонить", "сбросить", "अस्वीकार", "अस्वीकृत", "काट", "reddet", "weigeren", "ophangen", "odrzuć", "avvisa",
        "拒否", "拒绝", "拒絕", "거절", "رفض",
    )

    /** True if [title] is the Answer action. A title that also contains a decline word (such as "Don't answer") is not. */
    fun isAnswer(title: CharSequence?): Boolean {
        val t = title?.toString()?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return false
        if (Regex("""\b(?:don't|dont|do not|not)\b""").containsMatchIn(t)) return false
        return !isDecline(t) && answerTitles.any { it in t }
    }

    /** True if [title] is the Decline action. */
    fun isDecline(title: CharSequence?): Boolean {
        val t = title?.toString()?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return false
        return declineTitles.any { w -> if (w.length <= 3 && w.all { it in 'a'..'z' }) Regex("""\b${Regex.escape(w)}\b""").containsMatchIn(t) else w in t }
    }

    /** The index of the Answer action among [titles], or null. */
    fun answerIndex(titles: List<CharSequence?>): Int? = titles.indexOfFirst { isAnswer(it) }.takeIf { it >= 0 }

    /** The index of the Decline action among [titles], or null. */
    fun declineIndex(titles: List<CharSequence?>): Int? = titles.indexOfFirst { isDecline(it) }.takeIf { it >= 0 }

    /**
     * Whether a call notification posted by [packageName] is from a phone app we may press the buttons of: the default
     * dialer, or the phone and telecom components of the system. Anything else could be any app dressing up as a call.
     */
    fun isTrustedSource(packageName: String?, defaultDialer: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        if (defaultDialer != null && packageName == defaultDialer) return true
        return packageName in SYSTEM_PHONE_PACKAGES
    }

    private val SYSTEM_PHONE_PACKAGES = setOf(
        "com.android.server.telecom", "com.android.phone", "com.android.dialer", "com.google.android.dialer", "android", "com.android.incallui",
        "com.samsung.android.incallui", "com.samsung.android.dialer", "com.oneplus.dialer", "com.miui.voip", "com.android.contacts",
    )
}
