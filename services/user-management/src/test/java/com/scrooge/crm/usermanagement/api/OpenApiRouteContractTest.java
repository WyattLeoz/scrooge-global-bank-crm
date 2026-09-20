package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** Ensures the published versioned API routes and Spring MVC routes cannot silently drift. */
class OpenApiRouteContractTest {

    private static final Path CONTRACT = Path.of("openapi/user-management-v1.yaml");
    private static final Pattern OPENAPI_PATH = Pattern.compile("^  (/[^:]+):$");
    private static final Pattern OPENAPI_METHOD = Pattern.compile("^    (get|post|patch|delete|put|head|options):$");

    @Test
    void declaredAndImplementedVersionedRoutesMatchExactly() throws IOException, ClassNotFoundException {
        Set<Route> declared = declaredRoutes();
        Set<Route> implemented = implementedRoutes();

        assertThat(implemented).as("implemented routes missing from OpenAPI").isEqualTo(declared);
    }

    private static Set<Route> declaredRoutes() throws IOException {
        Set<Route> routes = new LinkedHashSet<>();
        String currentPath = null;
        boolean inPaths = false;
        for (String line : Files.readAllLines(CONTRACT)) {
            if (line.equals("paths:")) {
                inPaths = true;
                continue;
            }
            if (inPaths && !line.startsWith(" ") && !line.isBlank()) {
                break;
            }
            if (!inPaths) {
                continue;
            }
            Matcher path = OPENAPI_PATH.matcher(line);
            if (path.matches()) {
                currentPath = path.group(1);
                continue;
            }
            Matcher method = OPENAPI_METHOD.matcher(line);
            if (method.matches() && currentPath != null) {
                routes.add(new Route(method.group(1).toUpperCase(), currentPath));
            }
        }
        return routes;
    }

    private static Set<Route> implementedRoutes() throws ClassNotFoundException {
        Set<Route> routes = new LinkedHashSet<>();
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        for (var candidate : scanner.findCandidateComponents("com.scrooge.crm.usermanagement.api")) {
            Class<?> controller = Class.forName(candidate.getBeanClassName());
            // Test fixture controllers are nested classes in this package and are deliberately
            // not part of the deployed API surface.
            if (controller.isMemberClass()) {
                continue;
            }
            RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String[] bases = paths(classMapping);
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping methodMapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (methodMapping == null) {
                    continue;
                }
                for (String base : bases) {
                    for (String path : paths(methodMapping)) {
                        for (RequestMethod httpMethod : methodMapping.method()) {
                            String fullPath = join(base, path);
                            if (fullPath.startsWith("/api/v1/") || fullPath.startsWith("/internal/v1/")) {
                                routes.add(new Route(httpMethod.name(), fullPath));
                            }
                        }
                    }
                }
            }
        }
        return routes;
    }

    private static String[] paths(RequestMapping mapping) {
        if (mapping == null || mapping.path().length == 0) {
            return new String[] {""};
        }
        return mapping.path();
    }

    private static String join(String base, String path) {
        String prefix = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        String suffix = path.isBlank() || path.equals("/") ? "" : (path.startsWith("/") ? path : "/" + path);
        return prefix + suffix;
    }

    private record Route(String method, String path) {
    }
}
