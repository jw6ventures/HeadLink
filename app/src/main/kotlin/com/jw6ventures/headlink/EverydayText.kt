package com.jw6ventures.headlink

/**
 * Report and event-log text as the everyday screens say it (docs/README.md, "Terms").
 *
 * Some reasons and native errors are both logged and shown on Home, in Settings or in a
 * toast. The log keeps its technical wording, which the lab scripts and saved reports
 * depend on, so the words are changed only where the text is shown. Text written for an
 * everyday screen alone says it right in the first place and does not come through here.
 *
 * Pure JVM, so tools/jni-host-test holds the wording.
 */
object EverydayText {
    /** The app-private file a native error names, which means nothing to the operator. */
    private val LEADING_PATH = Regex("^/\\S*: ")

    /**
     * Whole words, in either case of first letter, longest phrase first. An identifier such
     * as `source_identity_expired` or a final category is left alone, but an outcome code
     * that starts with a term (`identity_expired`) is not: it stands in a sentence on Home.
     */
    private val TERMS = listOf(
        "[Ss]ource identity" to "phone certificate",
        "[Ii]dentity certificate" to "certificate",
        "[Aa]n identity" to "a certificate",
        "[Ii]dentity" to "certificate",
        "[Hh]ead[ -]unit" to "car",
        "[Vv]ehicle" to "car",
        "[Pp]rojection" to "connection",
    ).map { (term, word) -> Regex("(?<![\\w/.-])$term(?![a-zA-Z0-9/.-]\\w)") to word }

    fun of(technical: String): String =
        TERMS.fold(technical.replace(LEADING_PATH, "")) { text, (term, word) ->
            term.replace(text) { found ->
                if (found.value[0].isUpperCase()) word.replaceFirstChar(Char::uppercaseChar) else word
            }
        }
}
