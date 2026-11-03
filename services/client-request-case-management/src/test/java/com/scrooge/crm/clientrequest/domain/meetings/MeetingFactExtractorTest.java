package com.scrooge.crm.clientrequest.domain.meetings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.infrastructure.classification.MeteredBedrock;
import java.util.List;
import org.junit.jupiter.api.Test;

class MeetingFactExtractorTest {

    private static final String ANSWER = "{\"summary\":\"Client disputes a charge.\",\"statements\":[{\"type\":\"CARD_STATUS\","
        + "\"quote\":\"My card is still with me\"}],\"amounts\":[],\"agentCommitments\":[],\"followUps\":[]}";

    @Test
    void eachMeetingReadingCallWritesOneMetricLineWithItsOutcome() {
        MeteredBedrock bedrock = new MeteredBedrock().answers("I could not do that", ANSWER);
        assertThat(new MeetingFactExtractor(bedrock.model()).extract(RequestCategory.TRANSACTION_DISPUTE, List.of(),
            MeetingFactChecksTest.MEETING, MeetingFactChecksTest.SPEAKERS)).isPresent();
        assertThat(bedrock.outcomes("meeting-facts")).containsExactly("blocked", "ok");

        MeteredBedrock down = new MeteredBedrock().fails(MeteredBedrock.throttled()).fails(MeteredBedrock.unavailable());
        assertThatThrownBy(() -> new MeetingFactExtractor(down.model()).extract(RequestCategory.TRANSACTION_DISPUTE, List.of(),
            MeetingFactChecksTest.MEETING, MeetingFactChecksTest.SPEAKERS)).isInstanceOf(MeetingSourceException.Unavailable.class);
        assertThat(down.outcomes("meeting-facts")).containsExactly("throttled", "fallback");
    }
}
