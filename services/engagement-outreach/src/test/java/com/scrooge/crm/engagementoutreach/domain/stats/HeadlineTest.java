package com.scrooge.crm.engagementoutreach.domain.stats;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.stats.CampaignStats.Group;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The demo headline comes from the data and is never invented (spec §14). */
class HeadlineTest {

    @Test
    void comparesHighWithLow() {
        CampaignStats.Headline headline = CampaignStatsService.headline(List.of(
                new Group("HIGH", 20, 6, 0.3), new Group("LOW", 40, 4, 0.1), new Group("MEDIUM", 30, 3, 0.1)));

        assertThat(headline.ratio()).isEqualTo(3.0);
        assertThat(headline.text()).isEqualTo("HIGH-priority clients converted at 30.0% vs 10.0% for LOW (3.0×)");
    }

    @Test
    void aWeakSplitIsReportedAsItIs() {
        CampaignStats.Headline headline = CampaignStatsService.headline(List.of(
                new Group("HIGH", 10, 1, 0.1), new Group("LOW", 10, 2, 0.2)));

        assertThat(headline.ratio()).isEqualTo(0.5);
        assertThat(headline.text()).contains("10.0% vs 20.0%");
    }

    @Test
    void noRatioWhenATierIsMissingOrLowConvertedNobody() {
        assertThat(CampaignStatsService.headline(List.of(new Group("HIGH", 5, 2, 0.4))))
                .isEqualTo(new CampaignStats.Headline(0.4, null, null, null));
        assertThat(CampaignStatsService.headline(List.of(new Group("HIGH", 5, 2, 0.4), new Group("LOW", 5, 0, 0.0))))
                .isEqualTo(new CampaignStats.Headline(0.4, 0.0, null, null));
    }

    @Test
    void ratesHaveNothingToDivideByWhenNobodyWasContacted() {
        assertThat(CampaignStatsService.rate(0, 0)).isNull();
        assertThat(CampaignStatsService.rate(1, 3)).isEqualTo(0.3333);
    }
}
