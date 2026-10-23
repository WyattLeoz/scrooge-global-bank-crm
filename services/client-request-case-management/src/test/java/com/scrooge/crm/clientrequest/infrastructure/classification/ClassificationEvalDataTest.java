package com.scrooge.crm.clientrequest.infrastructure.classification;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.evals.ClassificationScore.Email;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The classification eval's emails load, with one label each and every category and hard-case group present. */
class ClassificationEvalDataTest {

    @Test
    void everyEmailLoadsOnceWithALabel() throws Exception {
        List<Email> emails = ClassificationEvals.emails();
        assertThat(emails).hasSizeGreaterThan(120);
        assertThat(emails).extracting(Email::id).doesNotHaveDuplicates();
        assertThat(emails).allSatisfy(e -> assertThat(e.body()).isNotBlank());
        assertThat(emails).extracting(Email::expected).contains(RequestCategory.values());
        assertThat(emails).extracting(Email::group).contains("reworded", "two requests", "vague", "near miss", "attack", "language");
    }
}
