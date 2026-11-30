package ai.anya.companion.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageQuoteTest {
    @Test fun desktopAndPhoneReadTheSameQuote() {
        val quote = MessageQuote("a/+ 中", "报告.pdf · C:/报告.pdf")
        val desktop = "<reply-to id=\"a%2F%2B%20%E4%B8%AD\">\n> ${quote.text}\n</reply-to>\n\n请更新"
        assertEquals(desktop, quote.attach("请更新"))
        assertEquals(quote to "请更新", parseMessageQuote(desktop))
    }

    @Test fun quotesMultilineTextAndKeepsLegacyContent() {
        assertEquals(MessageQuote("a", "一 二") to "好", parseMessageQuote(MessageQuote("a", "一\n  二").attach("好")))
        assertEquals(null to "原消息", parseMessageQuote("原消息"))
    }
}
