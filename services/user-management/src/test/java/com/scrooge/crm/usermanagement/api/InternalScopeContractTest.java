package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Holds the configured internal scope and the published contract to the same value.
 *
 * <p>These two drifted apart once already: the service required
 * {@code crm-user-management/authorization-check} while the contract, the confirmed decision in
 * section 4 of the specification and UM-TR-19 all named
 * {@code user-management/authorization.check}. A consuming service mints its machine token
 * against the contract, so the effect was that a correctly minted token would be rejected -
 * every protected request in every service failing closed, which is the most expensive failure
 * this service has.
 *
 * <p>No slice test can catch that. {@code AuthorizationCheckControllerTest} builds its token
 * from the same constant the filter chain checks, so it stays green for any value at all,
 * including a wrong one. The only way to detect drift is to compare against something outside
 * the service's own configuration, which is what this does.
 *
 * <p>The contract declares the scope in <b>three</b> places and all three are checked, because
 * they can drift from each other as easily as from the service. The operation's
 * {@code security} requirement and the {@code machineBearer} scheme's {@code scopes} are the
 * normative pair - OpenAPI requires a scope named in a requirement to be defined by its scheme,
 * so disagreement makes the document invalid rather than merely inconsistent.
 * {@code x-required-scope} is a vendor extension and the least authoritative of the three; it
 * was also, until this test grew, the only one asserted.
 *
 * <p>Reads the files rather than the bound properties on purpose: the deployed default is a
 * placeholder default inside {@code ${INTERNAL_SCOPE:...}}, and that default is what a
 * deployment without the environment variable actually gets.
 */
class InternalScopeContractTest {

    /**
     * The scope named by the confirmed service-to-service decision. Written out rather than
     * read from either file, so that changing one file cannot quietly redefine "correct".
     */
    private static final String CONFIRMED_SCOPE = "user-management/authorization.check";
    private static final Set<String> CONFIRMED_SCOPES = Set.of(
            CONFIRMED_SCOPE,
            "user-management/audit-events.write",
            "user-management/audit-events.read");

    /** The security scheme the internal endpoints are guarded by. */
    private static final String MACHINE_SCHEME = "machineBearer";

    private static final Path APPLICATION_YML = Path.of("src/main/resources/application.yml");
    private static final Path TEST_APPLICATION_YML = Path.of("src/test/resources/application.yml");
    private static final Path CONTRACT = Path.of("openapi/user-management-v1.yaml");

    private static String read(Path path) throws IOException {
        assertThat(path).as("run from the module directory, where surefire puts it").exists();
        return Files.readString(path);
    }

    /**
     * Every capture of the pattern, not merely the first.
     *
     * <p>A first-match-only assertion would pass while a second internal operation declared a
     * different scope, which is the drift this test exists to prevent.
     */
    private static List<String> captureAll(String content, String regex, String what) {
        Matcher matcher = Pattern.compile(regex, Pattern.DOTALL).matcher(content);
        List<String> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(matcher.group(1).trim());
        }
        assertThat(found).as("occurrences of %s", what).isNotEmpty();
        return found;
    }

    private static String captureOne(String content, String regex, String what) {
        List<String> found = captureAll(content, regex, what);
        assertThat(found).as("exactly one %s", what).hasSize(1);
        return found.getFirst();
    }

    @Test
    void theDeployedDefaultScopeIsTheConfirmedScope() throws IOException {
        // The default inside ${INTERNAL_SCOPE:...}, which is what a deployment that forgets
        // the environment variable runs with.
        String configured = captureOne(read(APPLICATION_YML),
                "internal-scope:\\s*\\$\\{INTERNAL_SCOPE:([^}]*)}", "the internal-scope default");

        assertThat(configured).isEqualTo(CONFIRMED_SCOPE);
    }

    @Test
    void theTestConfigurationMatchesTheDeployedScope() throws IOException {
        // Otherwise the slice tests would prove the access rule against a scope no deployment
        // uses, which is the shape the original defect took.
        String testScope = captureOne(read(TEST_APPLICATION_YML),
                "internal-scope:\\s*(\\S+)", "the test internal-scope");

        assertThat(testScope).isEqualTo(CONFIRMED_SCOPE);
    }

    @Test
    void everyOperationSecurityRequirementNamesAnApprovedScope() throws IOException {
        // Normative: this is what tells a consuming service which scope to request.
        List<String> required = captureAll(read(CONTRACT),
                "\\{\\s*" + MACHINE_SCHEME + "\\s*:\\s*\\[([^\\]]*)]\\s*}",
                "a " + MACHINE_SCHEME + " security requirement");

        assertThat(required).containsExactlyInAnyOrderElementsOf(CONFIRMED_SCOPES);
    }

    @Test
    void theMachineSchemeDefinesExactlyTheApprovedScopes() throws IOException {
        // Normative: OpenAPI requires a scope named in a requirement to be defined here, so a
        // scheme that defines a different set makes the document invalid, not just inconsistent.
        String scopesBlock = captureOne(read(CONTRACT),
                MACHINE_SCHEME + ":\\s*\\{.*?scopes:\\s*\\{([^}]*)}",
                "the " + MACHINE_SCHEME + " scheme's scopes");

        List<String> declared = new ArrayList<>();
        for (String entry : scopesBlock.split(",")) {
            if (!entry.isBlank()) {
                // "<scope>: <description>" - the scope name cannot itself contain a colon.
                declared.add(entry.substring(0, entry.indexOf(':')).trim());
            }
        }

        assertThat(declared).containsExactlyInAnyOrderElementsOf(CONFIRMED_SCOPES);
    }

    @Test
    void everyRequiredScopeExtensionMatchesAnApprovedScope() throws IOException {
        List<String> declared = captureAll(read(CONTRACT),
                "x-required-scope:\\s*(\\S+)", "an x-required-scope extension");

        assertThat(declared).containsExactlyInAnyOrderElementsOf(CONFIRMED_SCOPES);
    }

    @Test
    void theSecurityRequirementNamesASchemeTheContractDefines() throws IOException {
        String contract = read(CONTRACT);

        List<String> requirementSchemes = captureAll(contract,
                "security:\\s*\\[\\s*\\{\\s*(\\w+)\\s*:", "a security requirement's scheme name");

        // A renamed component would leave the requirement dangling: valid-looking YAML that
        // grants nothing, and no consumer could tell which flow to use.
        assertThat(requirementSchemes).isNotEmpty().allSatisfy(scheme ->
                assertThat(contract).contains(scheme + ": {"));
    }

    @Test
    void theScopeCarriesNoSpringSecurityPrefix() {
        // ServiceAuthProperties rejects this too; asserted here because the prefix is the
        // other easy way to write a scope that can never match a real token.
        assertThat(CONFIRMED_SCOPE).doesNotStartWith("SCOPE_");
    }
}
