package com.scrooge.crm.engagementoutreach.support;

import static com.scrooge.crm.engagementoutreach.support.TestJwt.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Four synthetic clients shared by the local sandbox and browser acceptance. Never publishes. */
public final class WorkflowDemoData {
    private WorkflowDemoData() {}
    public record Clients(UUID campaign, UUID ada) {}

    public static Clients seed(JdbcTemplate jdbc) {
        UUID campaign, a, b, recent, suppressed;
        campaign = UUID.randomUUID();
        a = UUID.randomUUID();
        b = UUID.randomUUID();
        recent = UUID.randomUUID();
        suppressed = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                    + " campaign(campaign_id,legal_entity_id,name,kind,status,start_date,attempt_cap,criteria,created_by,created_at,updated_at)"
                    + " VALUES (?,'sg','Synthetic"
                    + " Check-in','LIFECYCLE','ACTIVE',CURRENT_DATE-1,3,'{\"all\":[{\"field\":\"ageYears\",\"op\":\"gte\",\"value\":18}]}',?,now(),now())",
                campaign,
                NADIA);
        for (UUID client : List.of(a, b, recent, suppressed)) {
            jdbc.update(
                    "INSERT INTO"
                        + " client_profile_snapshot(client_id,legal_entity_id,owning_agent_id,display_name,date_of_birth,relationship_start,client_lifecycle,verification_status,source,synced_at)"
                        + " VALUES"
                        + " (?,'sg',?,?,'1980-01-01',CURRENT_DATE-400,'ACTIVE','APPROVED','DEMO_SEED',now())",
                    client,
                    MAYA,
                    client.equals(a)
                            ? "Ada Synthetic"
                            : client.equals(b)
                                    ? "Ben Synthetic"
                                    : client.equals(recent)
                                            ? "Recent Synthetic"
                                            : "Suppressed Synthetic");
            jdbc.update(
                    "INSERT INTO"
                        + " engagement_state(client_id,state,state_since,last_activity_at,last_successful_contact_at,computed_at)"
                        + " VALUES (?,'QUIET',now()-interval '200 days',now()-interval '200"
                        + " days',?,now())",
                    client,
                    client.equals(recent)
                            ? OffsetDateTime.now()
                            : OffsetDateTime.now().minusDays(200));
        }
        jdbc.update(
                "INSERT INTO channel_suppression VALUES (?,'EMAIL','CLIENT_REQUEST',now(),NULL)",
                suppressed);
        return new Clients(campaign, a);
    }
}
