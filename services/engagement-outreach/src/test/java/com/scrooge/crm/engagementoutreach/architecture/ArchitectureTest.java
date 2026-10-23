package com.scrooge.crm.engagementoutreach.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Executable layering rules ({@code api -> domain <- infrastructure}), ported from
 * meeting-copilot's {@code ArchitectureTest}.
 *
 * <p>Every rule carries {@code allowEmptyShould(true)} because early build steps have no classes
 * in some layers yet. That only waives the "nothing to check" case; a real violation still fails
 * the moment a matching class exists.
 */
class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.scrooge.crm.engagementoutreach");

    @Test
    void apiDoesNotDependOnInfrastructureOrRepositories() {
        noClasses().that().resideInAPackage("..api..")
                .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
                .allowEmptyShould(true)
                .because("the API may use domain services and values, but never infrastructure")
                .check(CLASSES);
        noClasses().that().resideInAPackage("..api..")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .allowEmptyShould(true)
                .because("controllers delegate to domain services rather than reading repositories")
                .check(CLASSES);
    }

    @Test
    void domainDoesNotDependOnApiOrInfrastructure() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage("..api..", "..infrastructure..")
                .allowEmptyShould(true)
                .because("domain code owns business rules and ports, independent of delivery and providers")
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
    void servletAndSecurityTypesDoNotLeakIntoDomain() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "jakarta.servlet..", "org.springframework.security..", "org.springframework.web..")
                .allowEmptyShould(true)
                .because("domain code receives plain values: a UUID caller, never a request or a token")
                .check(CLASSES);
    }

    @Test
    void noSpringProfilesInMainCode() {
        // Demo and integrated modes are chosen by configuration (crm.outreach.mode), never by a
        // Spring profile: a profile is a second code path that only one environment exercises.
        noClasses()
                .should().beAnnotatedWith(org.springframework.context.annotation.Profile.class)
                .allowEmptyShould(true)
                .because("environment differences belong in configuration values")
                .check(CLASSES);
    }

    @Test
    void resilienceStaysInInfrastructure() {
        // Timeouts, breakers and bulkheads wrap remote calls; the domain only sees "unavailable".
        noClasses().that().resideOutsideOfPackage("..infrastructure..")
                .should().dependOnClassesThat().resideInAPackage("io.github.resilience4j..")
                .because("resilience policy belongs to the adapters that make remote calls")
                .check(CLASSES);
    }

    @Test
    void criteriaAreNeverTurnedIntoSql() {
        // Spec §21.2 A05: admin-written criteria are evaluated in memory, so no part of them can
        // ever reach a query.
        noClasses().that().resideInAPackage("..domain.campaign.criteria..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "java.sql..", "javax.sql..", "jakarta.persistence..", "org.springframework.jdbc..",
                        "org.springframework.data..", "org.hibernate..")
                .because("criteria are parsed against a whitelist and evaluated in memory, never compiled to SQL")
                .check(CLASSES);
    }
}
