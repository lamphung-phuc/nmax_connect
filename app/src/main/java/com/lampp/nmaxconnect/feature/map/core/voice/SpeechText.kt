package com.lampp.nmaxconnect.feature.map.core.voice

/**
 * Pure text helpers for the spoken-guidance path (kept in :core so they're unit-tested and reusable
 * across synths). No Android dependencies.
 */
object SpeechText {

    /**
     * Read 3-digit street ordinals the way people (and Google's voice) say them — "128th" → "one
     * twenty-eighth", not "one hundred and twenty-eighth", which the neural G2P mangles into a stuttery
     * "one, hundred and 28th". Only touches 3-digit ordinals (100-999); espeak reads 1-2 digit ordinals
     * ("5th", "42nd") fine on its own, and 4-digit+ are left alone (rare in street names, and the
     * hundreds-word convention breaks down). Whole-number only (won't touch "1.28th").
     */
    fun spokenNumbers(text: String): String =
        STREET_ORDINAL.replace(text) { m ->
            val h = m.groupValues[1].toInt()
            val r = m.groupValues[2].toInt()
            when {
                r == 0 -> "${CARD[h]} hundredth" // 100th → "one hundredth"
                r < 10 -> "${CARD[h]} oh ${ORD1[r]}" // 105th → "one oh fifth"
                else -> "${CARD[h]} ${twoDigitOrdinal(r)}" // 128th → "one twenty eighth"
            }
        }

    /**
     * Read a clock time as words: "6:00 PM" -> "six PM", "5:49 PM" -> "five forty nine PM",
     * "12:05" -> "twelve oh five".
     *
     * The neural voice's phonemizer reads "5:49" as a measurement and says "five foot nine" (user
     * 2026-09-18, from a drive: a shop closing at 6 was announced with the arrival time as a
     * height). Times reach the voice from the closing-soon warning and the spoken ETA, and a colon
     * between two numbers is the one shape that goes wrong, so it is spelled out before the model
     * ever sees it. Same approach as the street ordinals above: fix the TEXT, do not fight the G2P.
     *
     * English only, and only where the whole token is a time: a bare "12:05" in other prose is rare
     * and reading it as a clock is right anyway. A minute of 00 is dropped, the way people say it.
     */
    fun spokenClock(text: String): String =
        CLOCK.replace(text) { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            val suffix = m.groupValues[3]
            val minuteWords = when {
                min == 0 -> ""
                min < 10 -> " oh ${CARD[min]}"
                else -> " ${twoDigitCardinal(min)}"
            }
            (twoDigitCardinal(h) + minuteWords + if (suffix.isBlank()) "" else " $suffix").trim()
        }

    /** 0-59 as words, for the hour and the minutes of a clock time. */
    private fun twoDigitCardinal(n: Int): String = when {
        n < 10 -> CARD[n]
        n < 20 -> TEEN_CARD[n - 10]
        n % 10 == 0 -> TENS_CARD[n / 10]
        else -> "${TENS_CARD[n / 10]} ${CARD[n % 10]}"
    }

    private fun twoDigitOrdinal(r: Int): String = when {
        r in 10..19 -> TEEN_ORD[r - 10]
        r % 10 == 0 -> TENS_ORD[r / 10]
        // SPACE, not hyphen: as two words each gets its own full stress, so the tens word keeps its
        // final consonant. The hyphenated compound ("thirty-second") was read with a reduced/flapped
        // "-ty" by the neural voice — "152nd" came out sounding like "one fifth second" on a real
        // drive (user 2026-07-06).
        else -> "${TENS_CARD[r / 10]} ${ORD1[r % 10]}"
    }

    private val STREET_ORDINAL = Regex("\\b([1-9])(\\d\\d)(?:st|nd|rd|th)\\b")
    private val CARD = arrayOf("", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    private val ORD1 = arrayOf("", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth")
    private val TEEN_ORD = arrayOf(
        "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth",
        "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth",
    )
    private val TENS_ORD = arrayOf(
        "", "", "twentieth", "thirtieth", "fortieth",
        "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth",
    )

    // "6:49 PM" -> "six forty nine PM": the clock expansion needs teens as cardinals too.
    private val TEEN_CARD = arrayOf(
        "ten", "eleven", "twelve", "thirteen", "fourteen",
        "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )

    // A clock time, with an optional AM/PM the app formats in the device's own locale. Anchored on
    // a word boundary either side so "1:5" or a ratio in prose is left alone.
    private val CLOCK = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)(?:\\s?([AaPp]\\.?[Mm]\\.?))?\\b")
    private val TENS_CARD = arrayOf(
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
    )
}
