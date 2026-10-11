package com.scrooge.crm.meetingcopilot.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Executable form of the layering rules in {@code AGENTS.md} § Architecture rules.
 *
 * <p>Ported from {@code user-management}'s {@code ArchitectureTest}. The provider-
 * boundary rules there (AWS SDK confined to a matching adapter package) are not
 * reproduced yet: this module has no MCP client, AI SDK or bank HTTP client
 * dependency in the pom until the phase that introduces it (Phase 5 for the AI
 * provider, Phase 9 for the MCP connectors). A rule with no matching dependency
 * to catch would pass regardless of whether the code is right — the equivalent
 * rule for each provider is added in that phase's commit, once the real package
 * name is known.
 *
 * <p>Every rule carries {@code allowEmptyShould(true)}. Phase 1 has no
 * {@code api}, {@code domain} or {@code infrastructure} classes yet — those
 * arrive in Phases 2, 3 and 7 — and ArchUnit 1.4.2 fails a rule that matches
 * zero classes by default. {@code allowEmptyShould} only waives that "nothing
 * to check" case; it still fails on a real violation the moment a matching
 * class exists.
 */
class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.scrooge.crm.meetingcopilot");

    @Test
    void apiDoesNotDependOnInfrastructureOrRepositories() {
        noClasses().that().resideInAPackage("..api..")
                .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
                .allowEmptyShould(true)
                .because("the API may use domain services and values, but never infrastructure or repositories")
                .check(CLASSES);
        noClasses().that().resideInAPackage("..api..")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .allowEmptyShould(true)
                .because("controllers delegate to domain services rather than directly accessing repositories")
                .check(CLASSES);
    }

    @Test
    void domainDoesNotDependOnApiOrInfrastructure() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage("..api..", "..infrastructure..")
                .allowEmptyShould(true)
                .because("domain code owns business rules and ports, independent of delivery and provider details")
                .check(CLASSES);
    }

    @Test
    void infrastructureDoesNotDependOnApi() {
        noClasses().that().resideInAPackage("..infrastructure..")
                .should().dependOnClassesThat().resideInAPackage("..api..")
                .allowEmptyShould(true)
                .because("adapters implement domain ports and must not use HTTP-layer types")
                .check(CLASSES);
    }

    @Test
    void servletTypesDoNotLeakIntoDomain() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("jakarta.servlet..")
                .allowEmptyShould(true)
                .because("domain code receives values, never HTTP request or response types")
                .check(CLASSES);
    }

    @Test
    void productionCodeHasNoEnvironmentSwitchSoLocalAndDeployedRunTheSameLogic() {
        // Local development differs from a deployed environment only by configuration values (the
        // stand-in under dev/ is reached through ordinary env vars). A @Profile or conditional bean in
        // main code would be a second code path that only one environment exercises, and the one place a
        // "dev authentication" bypass could hide.
        // Deliberate exemption: AnthropicChatCompletionAdapter is gated on crm.copilot.ai.provider=anthropic.
        // It is the ONLY ChatCompletionPort in main; the gate exists so tests can substitute a stub from
        // src/test. With the property wrong the application fails to start (no bean) - it never falls back
        // to a different behaviour - so this is not an environment switch.
        noClasses()
                .that().doNotHaveSimpleName("AnthropicChatCompletionAdapter")
                .should().beAnnotatedWith(org.springframework.context.annotation.Profile.class)
                .orShould().beAnnotatedWith(org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class)
                .orShould().beAnnotatedWith(org.springframework.boot.autoconfigure.condition.ConditionalOnExpression.class)
                .allowEmptyShould(true)
                .because("environment differences belong in configuration values, never in a code path")
                .check(CLASSES);
    }

    @Test
    void springSecurityTypesDoNotLeakIntoDomain() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework.security..")
                .allowEmptyShould(true)
                .because("authentication is a delivery-layer concern - controllers may depend on "
                        + "org.springframework.security, domain code takes a plain UUID agent ID")
                .check(CLASSES);
    }
}
