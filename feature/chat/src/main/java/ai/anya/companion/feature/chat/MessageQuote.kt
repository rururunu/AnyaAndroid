package ai.anya.companion.feature.chat

import java.net.URLDecoder
import java.net.URLEncoder

public data class MessageQuote(val id: String, val text: String)

private val quotePrefix = Regex("""^<reply-to id="((?:[\w.!~*'()-]|%[\da-fA-F]{2})+)">\n> ([^\n]+)\n</reply-to>\n\n""")
private val whitespace = Regex("""[\s\p{Z}]+""")

internal fun MessageQuote.attach(body: String): String {
    val encodedId = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
    return "<reply-to id=\"$encodedId\">\n> ${text.trim().replace(whitespace, " ")}\n</reply-to>\n\n$body"
}

internal fun parseMessageQuote(content: String): Pair<MessageQuote?, String> {
    val match = quotePrefix.find(content) ?: return null to content
    val id = URLDecoder.decode(match.groupValues[1], "UTF-8")
    return MessageQuote(id, match.groupValues[2]) to content.substring(match.range.last + 1)
}
