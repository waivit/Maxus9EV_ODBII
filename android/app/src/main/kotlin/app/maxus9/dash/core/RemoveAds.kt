package app.maxus9.dash.core

/** What Google Play said about the "remove_ads" purchase. */
enum class PlayAnswer {
    /** Bought and paid. */
    OWNED,
    /** Bought, payment not done yet: no unlock. */
    PENDING,
    /** Play answered and there is no purchase, also after a refund. */
    ABSENT,
    /** Play could not be asked: no Play on the device, offline, or an error. */
    ERROR,
}

/**
 * The saved "ads removed" flag. Only a real answer from Play changes it, so a buyer
 * stays ad-free offline in the car, and a refund brings the ads back at the next start.
 */
object RemoveAds {
    fun saved(answer: PlayAnswer, before: Boolean): Boolean = when (answer) {
        PlayAnswer.OWNED -> true
        PlayAnswer.ABSENT -> false
        PlayAnswer.PENDING, PlayAnswer.ERROR -> before
    }
}
