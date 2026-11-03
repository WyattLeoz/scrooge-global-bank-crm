package com.scrooge.crm.clientrequest.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.CaseService;
import com.scrooge.crm.clientrequest.domain.memory.forbidden.ReachesIntoCases;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;

class ClientMemoryModuleRuleTest {

    /** The service's own classes, plus the one test fixture in the memory package that reaches into Case Desk. */
    private static final ImportOption MAIN_AND_FIXTURE = location ->
        new ImportOption.DoNotIncludeTests().includes(location) || location.contains("/domain/memory/forbidden/");

    @Test
    void aClientMemoryClassThatImportsCaseCodeFailsTheRuleAndNothingElseDoes() {
        EvaluationResult result = ClientMemoryModuleRule.RULE.evaluate(
            new ClassFileImporter().withImportOption(MAIN_AND_FIXTURE).importPackages("com.scrooge.crm.clientrequest"));

        assertThat(result.hasViolation()).isTrue();
        assertThat(result.getFailureReport().getDetails())
            .isNotEmpty()
            .allMatch(line -> line.contains(ReachesIntoCases.class.getName()))
            .anyMatch(line -> line.contains(CaseService.class.getName()));
    }
}
