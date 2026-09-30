package com.scrooge.crm.meetingcopilot.domain.generation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Unit coverage for the bounded Markdown-subset-to-HTML conversion (no Spring context). */
class MeetingBriefHtmlRendererTest {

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
