package com.scrooge.crm.meetingcopilot.domain.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.StringReader;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

/** Unit coverage for the bounded Markdown-subset-to-HTML conversion (no Spring context). */
class MeetingBriefHtmlRendererTest {

    @Test
    void aRenderedBriefIsWellFormedXmlBecauseThePdfEngineParsesItAsXml() {
        // The PDF engine reads this HTML as XML, so one unclosed tag (the old <meta charset="utf-8">) fails every export.
        // This parses the renderer's own output, with the characters a real brief carries.
        String html = MeetingBriefHtmlRenderer.toHtml("Meeting Brief – Amelia Tan", """
                ## Client Overview
                Long-standing client; prefers "short" emails & quick calls.

                ## Recent Developments
                - Asked to move about SGD 20,000 from savings → a 12-month fixed deposit
                - Rates quoted: 3.1% < 3.4% (revised)
                - Her note ends mid-sentence: "Also, I've…"
                """);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();

        assertThatCode(() -> {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.newDocumentBuilder().parse(new InputSource(new StringReader(html)));
        }).doesNotThrowAnyException();
    }

    @Test
    void xmlInvalidCharactersAreDroppedSoTheOutputStillParsesAndKeepsTheSurroundingText() {
        // NUL, vertical tab, form feed, ESC, U+FFFE/U+FFFF and a lone high/low surrogate: each is illegal in XML 1.0
        // even as a character reference, so escaping alone cannot save the export. Tab/LF/CR and an emoji pair stay legal.
        String dirty = "Rates\u0000 quoted\u000B: 3.1%\u000C and\u001B 3.4%￾￿ \uD800 split \uDC00 end 😀 ok";

        String html = MeetingBriefHtmlRenderer.toHtml("Brief\u0000 title", "## Head\u0008er\n- " + dirty + "\n" + dirty);

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        assertThatCode(() -> {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.newDocumentBuilder().parse(new InputSource(new StringReader(html)));
        }).doesNotThrowAnyException();
        assertThat(html).contains("<h1>Brief title</h1>").contains("<h2>Header</h2>");
        assertThat(html).contains("Rates quoted: 3.1% and 3.4%").contains(" split  end 😀 ok");
    }

    @Test
    void convertsHeadersBulletsAndPlainParagraphs() {
        String body = "## Client Overview\nLong-standing client.\n\n## Topics to Discuss\n- Portfolio allocation\n- CPF statement";

        String html = MeetingBriefHtmlRenderer.toHtml("Meeting Brief", body);

        assertThat(html).contains("<h1>Meeting Brief</h1>");
        assertThat(html).contains("<h2>Client Overview</h2>");
        assertThat(html).contains("<p>Long-standing client.</p>");
        assertThat(html).contains("<h2>Topics to Discuss</h2>");
        assertThat(html).contains("<ul><li>Portfolio allocation</li><li>CPF statement</li></ul>");
    }

    @Test
    void escapesHtmlSpecialCharactersInModelGeneratedText() {
        String html = MeetingBriefHtmlRenderer.toHtml("Brief", "Client asked \"why <urgent>?\" & more.");

        assertThat(html).doesNotContain("<urgent>");
        assertThat(html).contains("&lt;urgent&gt;").contains("&amp;").contains("&quot;");
    }
}
