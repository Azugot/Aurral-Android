package dev.aurral.android

import org.json.JSONObject

internal fun JSONObject.credits(): List<String> {
    val array = optJSONArray("artists") ?: optJSONArray("artistCredits") ?: return emptyList()
    return (0 until minOf(array.length(), 40)).mapNotNull { i ->
        when (val artist = array.opt(i)) {
            is String -> artist.trim()
            is JSONObject -> artist.text("name").ifBlank { artist.text("artistName") }
            else -> null
        }?.takeIf { it.isNotBlank() }
    }.distinctBy { it.lowercase() }
}

private val creditSeparator = Regex("""(?i)\s+(?:feat(?:uring)?\.?|ft\.?|x|&|×)\s+|\s*[,;•]\s*""")

internal fun Track.artistNames(): List<String> = credits.ifEmpty {
    artist.split(creditSeparator).map(String::trim).filter(String::isNotBlank)
        .distinctBy { it.lowercase() }.take(40)
}
