package com.scrooge.crm.clientmanagement.infrastructure.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.LoggingEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Formats messages with the deployed console pattern and checks secrets never reach the output. */
class LogMaskingPatternTest {

    private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhZ2VudCJ9.c2lnbmF0dXJl";

    @Test
    void bearerTokensAreMaskedButTheSchemeRemainsVisible() throws IOException {
        String line = format("Rejected request Authorization: Bearer " + TOKEN + " from gateway");

        assertThat(line).doesNotContain(TOKEN).contains("Bearer [MASKED]").contains("from gateway");
    }

    @Test
    void passwordValuesAreMaskedWhateverTheSeparator() throws IOException {
        assertThat(format("login failed password=Hunter2! user=agent"))
            .doesNotContain("Hunter2!").contains("password=[MASKED]").contains("user=agent");
        assertThat(format("login failed password: Hunter2!, retrying"))
            .doesNotContain("Hunter2!").contains("password=[MASKED]").contains(", retrying");
    }

    @Test
    void ordinaryMessagesAreUnchanged() throws IOException {
        assertThat(format("Client 42 verified")).endsWith("Client 42 verified" + System.lineSeparator());
    }

    private static String format(String message) throws IOException {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter());
        PatternLayout layout = new PatternLayout();
        layout.setContext(context);
        layout.setPattern(consolePattern());
        layout.start();
        Logger logger = context.getLogger("com.scrooge.crm.test");
        return layout.doLayout(new LoggingEvent(Logger.class.getName(), logger, Level.WARN, message, null, null));
    }

    private static String consolePattern() throws IOException {
        String xml = Files.readString(Path.of("src/main/resources/logback-spring.xml"));
        Matcher matcher = Pattern.compile("name=\"CONSOLE_LOG_PATTERN\"\\s+value=\"([^\"]+)\"").matcher(xml);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1).replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">");
    }
}
