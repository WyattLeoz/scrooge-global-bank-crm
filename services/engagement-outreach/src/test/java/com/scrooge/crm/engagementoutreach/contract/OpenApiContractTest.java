package com.scrooge.crm.engagementoutreach.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.api.dto.AttemptResponse;
import com.scrooge.crm.engagementoutreach.api.dto.LogAttemptRequest;
import com.scrooge.crm.engagementoutreach.domain.access.Role;
import com.scrooge.crm.engagementoutreach.domain.attempt.Channel;
import com.scrooge.crm.engagementoutreach.domain.attempt.Direction;
import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.attempt.Purpose;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueItem;
import com.scrooge.crm.engagementoutreach.domain.queue.QueueService;
import com.scrooge.crm.engagementoutreach.domain.rules.RuleCode;
import com.scrooge.crm.engagementoutreach.support.OutreachContract;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import com.scrooge.crm.engagementoutreach.api.dto.FollowUpBoardResponse;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpBoard;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpSourcesPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * The published contract matches the code: every route a controller serves is documented, every
 * documented route is served, every schema reference resolves, and the enums and main bodies name
 * the values and fields the code uses. Response bodies are checked against the schemas in
 * DemoScenarioIT.
 */
class OpenApiContractTest {

    private static final String BASE = "/api/v1/outreach";
    /** The one route outside the outreach base path, which its path item names in its own servers. */
    private static final String FOLLOW_UPS = "/api/v1/follow-ups";
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete", "patch");

    private static JsonNode document;

    @BeforeAll
    static void read() throws IOException {
        document = OutreachContract.load();
    }

    @Test
    void isOpenApi31WithTheRightBasePath() {
        assertThat(document.get("openapi").stringValue()).startsWith("3.1");
        assertThat(document.get("servers").get(0).get("url").stringValue()).isEqualTo(BASE);
        assertThat(document.get("components").get("securitySchemes").has("bearerAuth")).isTrue();
    }

    @Test
    void everyServedRouteIsDocumentedAndEveryDocumentedRouteIsServed() throws Exception {
        assertThat(documentedRoutes()).isEqualTo(servedRoutes());
    }

    @Test
    void everyReferenceResolves() {
        List<String> refs = new ArrayList<>();
        collectRefs(document, refs);

        assertThat(refs).isNotEmpty().allSatisfy(ref ->
                assertThat(document.at(ref.substring(1)).isMissingNode()).as(ref).isFalse());
    }

    @Test
    void everyOperationHasAnErrorResponseAndAnId() {
        document.get("paths").properties().forEach(path -> path.getValue().properties().forEach(op -> {
            if (METHODS.contains(op.getKey())) {
                String where = op.getKey().toUpperCase() + " " + path.getKey();
                assertThat(op.getValue().has("operationId")).as(where).isTrue();
                assertThat(op.getValue().get("responses").has("default")).as(where + " default response").isTrue();
            }
        }));
    }

    @Test
    void enumsListTheCodesValues() {
        assertThat(enumValues("Role")).isEqualTo(names(Role.values()));
        assertThat(enumValues("Channel")).isEqualTo(names(Channel.values()));
        assertThat(enumValues("Direction")).isEqualTo(names(Direction.values()));
        assertThat(enumValues("Purpose")).isEqualTo(names(Purpose.values()));
        assertThat(enumValues("Outcome")).isEqualTo(names(Outcome.values()));
        assertThat(enumValues("ClosureReason")).isEqualTo(names(ClosureReason.values()));
        assertThat(enumValues("RuleCode")).isEqualTo(names(RuleCode.values()));
        assertThat(enumValues("FollowUpSource")).isEqualTo(names(FollowUpSourcesPort.Source.values()));
        assertThat(enumValues("FollowUpColumn")).isEqualTo(names(FollowUpBoard.Column.values()));
        assertThat(enumValues("FollowUpKind")).isEqualTo(names(FollowUpBoard.Kind.values()));
        assertThat(schema("QueueItem").get("properties").get("kind").get("enum").get(0).stringValue())
                .isEqualTo(QueueItem.Kind.CALLBACK.name());
    }

    @Test
    void bodiesNameTheFieldsTheCodeUses() {
        assertThat(properties("Attempt")).isEqualTo(components(AttemptResponse.class));
        assertThat(properties("LogAttemptRequest")).isEqualTo(components(LogAttemptRequest.class));
        assertThat(properties("QueueItem")).isEqualTo(components(QueueItem.class));
        assertThat(properties("FollowUpBoard")).isEqualTo(components(FollowUpBoardResponse.class));
        assertThat(properties("ClientFollowUp")).isEqualTo(components(FollowUpBoardResponse.Item.class));
        assertThat(properties("FollowUpReason")).isEqualTo(components(FollowUpBoardResponse.Reason.class));
        assertThat(properties("OpenClientCase")).isEqualTo(components(FollowUpSourcesPort.OpenCase.class));
        assertThat(properties("AgentSummary")).containsExactly("totals");
        assertThat(schema("AgentSummary").get("properties").get("totals").get("properties").propertyNames())
                .containsExactlyInAnyOrderElementsOf(components(QueueService.Totals.class));
    }

    @Test
    void queueLimitsMatchTheCode() {
        JsonNode limit = document.get("paths").get("/queue").get("get").get("parameters").get(1).get("schema");
        assertThat(limit.get("default").intValue()).isEqualTo(QueueService.DEFAULT_LIMIT);
        assertThat(limit.get("maximum").intValue()).isEqualTo(QueueService.MAX_LIMIT);
    }

    private static JsonNode schema(String name) {
        return document.get("components").get("schemas").get(name);
    }

    private static Set<String> enumValues(String schema) {
        Set<String> values = new TreeSet<>();
        schema(schema).get("enum").values().forEach(value -> values.add(value.stringValue()));
        return values;
    }

    private static Set<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> properties(String schema) {
        return new TreeSet<>(schema(schema).get("properties").propertyNames());
    }

    private static Set<String> components(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> documentedRoutes() {
        Set<String> routes = new TreeSet<>();
        document.get("paths").properties().forEach(path -> {
            JsonNode servers = path.getValue().get("servers");
            String base = servers == null ? BASE : servers.get(0).get("url").stringValue();
            path.getValue().propertyNames().stream()
                    .filter(METHODS::contains)
                    .forEach(method -> routes.add(method.toUpperCase() + " " + base + path.getKey()));
        });
        return routes;
    }

    private static Set<String> servedRoutes() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<String> routes = new TreeSet<>();
        for (BeanDefinition bean : scanner.findCandidateComponents("com.scrooge.crm.engagementoutreach.api")) {
            Class<?> controller = Class.forName(bean.getBeanClassName());
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String prefix = base == null || base.path().length == 0 ? "" : base.path()[0];
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                String path = prefix + (mapping.path().length == 0 ? "" : mapping.path()[0]);
                assertThat(path.startsWith(BASE) || path.equals(FOLLOW_UPS)).as("route outside the outreach base path: " + path).isTrue();
                for (var verb : mapping.method()) {
                    routes.add(verb.name() + " " + path);
                }
            }
        }
        return routes;
    }

    private static void collectRefs(JsonNode node, List<String> refs) {
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                if (entry.getKey().equals("$ref")) {
                    refs.add(entry.getValue().stringValue());
                } else {
                    collectRefs(entry.getValue(), refs);
                }
            });
        } else if (node.isArray()) {
            node.values().forEach(child -> collectRefs(child, refs));
        }
    }
}
