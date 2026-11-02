package com.scrooge.crm.usermanagement.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Executable form of the package and provider-boundary rules in {@code CONVENTIONS.md}. */
class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.scrooge.crm.usermanagement");

    @Test
    void apiDoesNotDependOnInfrastructureOrRepositories() {
        noClasses().that().resideInAPackage("..api..")
                .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
                .because("the API may use domain services and values, but never infrastructure or repositories")
                .check(CLASSES);
        noClasses().that().resideInAPackage("..api..")
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                .because("controllers delegate to domain services rather than directly accessing repositories")
                .check(CLASSES);
    }

    @Test
    void domainDoesNotDependOnApiOrInfrastructure() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage("..api..", "..infrastructure..")
                .because("domain code owns business rules and ports, independent of delivery and provider details")
                .check(CLASSES);
    }

    @Test
    void infrastructureDoesNotDependOnApi() {
        noClasses().that().resideInAPackage("..infrastructure..")
                .should().dependOnClassesThat().resideInAPackage("..api..")
                .because("adapters implement domain ports and must not use HTTP-layer types")
                .check(CLASSES);
    }

    @Test
    void servletTypesDoNotLeakIntoDomain() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAPackage("jakarta.servlet..")
                .because("domain code receives values, never HTTP request or response types")
                .check(CLASSES);
    }

    @Test
    void awsSdkIsLimitedToAwsAdapterPackages() {
        noClasses().that().resideOutsideOfPackages(
                        "..infrastructure.cognito..",
                        "..infrastructure.dynamodb..",
                        "..infrastructure.eventbridge..",
                        "..infrastructure.ses..",
                        "..infrastructure.s3..",
                        "..infrastructure.secretsmanager..",
                        "..infrastructure.signin..")
                .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
                .because("AWS SDK types must not cross infrastructure provider boundaries")
                .check(CLASSES);
    }

    @Test
    void awsServiceTypesStayInTheirMatchingAdapterPackage() {
        assertAwsServiceStaysIn("cognitoidentityprovider", "..infrastructure.cognito..");
        assertAwsServiceStaysIn("dynamodb", "..infrastructure.dynamodb..");
        assertAwsServiceStaysIn("eventbridge", "..infrastructure.eventbridge..");
        assertAwsServiceStaysIn("sesv2", "..infrastructure.ses..");
        assertAwsServiceStaysIn("s3", "..infrastructure.s3..");
        assertAwsServiceStaysIn("secretsmanager", "..infrastructure.secretsmanager..");
        assertAwsServiceStaysIn("sqs", "..infrastructure.signin..");
    }

    private static void assertAwsServiceStaysIn(String service, String adapterPackage) {
        noClasses().that().resideOutsideOfPackage(adapterPackage)
                .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk.services." + service + "..")
                .because(service + " SDK types belong only in " + adapterPackage)
                .check(CLASSES);
    }
}
