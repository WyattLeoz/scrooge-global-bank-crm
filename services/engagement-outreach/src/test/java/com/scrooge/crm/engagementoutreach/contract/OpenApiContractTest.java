package com.scrooge.crm.engagementoutreach.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.scrooge.crm.engagementoutreach.support.OutreachContract;
import tools.jackson.databind.JsonNode;

/**
 * The published contract matches the code: every route a controller serves is documented, every
 * documented route is served, and every schema reference resolves. Response bodies are checked
 * against the schemas in DemoScenarioIT.
 */
class OpenApiContractTest {

    private static final String BASE = "/api/v1/outreach";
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

    private static Set<String> documentedRoutes() {
        Set<String> routes = new TreeSet<>();
        document.get("paths").properties().forEach(path -> path.getValue().propertyNames().stream()
                .filter(METHODS::contains)
                .forEach(method -> routes.add(method.toUpperCase() + " " + path.getKey())));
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
                assertThat(path).as("route outside the outreach base path").startsWith(BASE);
                for (var verb : mapping.method()) {
                    routes.add(verb.name() + " " + path.substring(BASE.length()));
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
