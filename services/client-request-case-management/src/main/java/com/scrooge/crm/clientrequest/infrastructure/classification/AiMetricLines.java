package com.scrooge.crm.clientrequest.infrastructure.classification;

import java.io.PrintStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * One CloudWatch Embedded Metric Format (EMF) line per Bedrock call, written straight to stdout rather than through
 * the log pattern: CloudWatch only extracts metrics from a log event that is itself the JSON object, and the awslogs
 * driver makes each stdout line one event. Namespace {@code CRM/AI}: {@code Calls} by feature and outcome, and by
 * outcome alone; {@code Latency}, {@code InputTokens} and {@code OutputTokens} by feature and model. The line holds
 * the feature, the model id and the outcome, never a prompt, an answer or an id. The Python components write the
 * same shape.
 */
@Component
class AiMetricLines {

    static final String NAMESPACE = "CRM/AI";

    private final PrintStream out;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    AiMetricLines(Clock clock) {
        this(System.out, clock);
    }

    AiMetricLines(PrintStream out, Clock clock) {
        this.out = out;
        this.clock = clock;
    }

    /** @param latencyMs null when no request was sent (an open breaker); tokens null when Bedrock did not say */
    void write(String feature, String model, String outcome, Long latencyMs, Integer inputTokens, Integer outputTokens) {
        Map<String, Object> measured = new LinkedHashMap<>();
        putIfKnown(measured, "Latency", latencyMs);
        putIfKnown(measured, "InputTokens", inputTokens);
        putIfKnown(measured, "OutputTokens", outputTokens);

        List<Map<String, Object>> directives = new ArrayList<>();
        directives.add(directive(List.of(List.of("feature", "outcome"), List.of("outcome")),
            List.of(metric("Calls", "Count"))));
        if (!measured.isEmpty()) {
            directives.add(directive(List.of(List.of("feature", "model")), measured.keySet().stream()
                .map(name -> metric(name, name.equals("Latency") ? "Milliseconds" : "Count")).toList()));
        }
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("_aws", Map.of("Timestamp", clock.millis(), "CloudWatchMetrics", directives));
        line.put("feature", feature);
        line.put("model", model);
        line.put("outcome", outcome);
        line.put("Calls", 1);
        line.putAll(measured);
        // println is one synchronized write, so a line never mixes with log output from another thread.
        out.println(json.writeValueAsString(line));
    }

    private static void putIfKnown(Map<String, Object> values, String name, Number value) {
        if (value != null) {
            values.put(name, value);
        }
    }

    private static Map<String, Object> directive(List<List<String>> dimensions, List<Map<String, String>> metrics) {
        Map<String, Object> directive = new LinkedHashMap<>();
        directive.put("Namespace", NAMESPACE);
        directive.put("Dimensions", dimensions);
        directive.put("Metrics", metrics);
        return directive;
    }

    private static Map<String, String> metric(String name, String unit) {
        Map<String, String> metric = new LinkedHashMap<>();
        metric.put("Name", name);
        metric.put("Unit", unit);
        return metric;
    }
}
