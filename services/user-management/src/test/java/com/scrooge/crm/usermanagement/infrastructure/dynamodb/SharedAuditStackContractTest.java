package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Holds the deployed shared audit table (infra/shared-audit-stack.yaml) to the key,
 * index and safeguard shape {@link DynamoDbAuditAdapter} depends on.
 */
class SharedAuditStackContractTest {

    private static final Path TEMPLATE = Path.of("../../infra/shared-audit-stack.yaml");

    @Test
    void tableKeysAndIndexesMatchTheAdapter() throws IOException {
        Map<String, Object> table = properties("SharedAuditTable");

        assertThat(keys(table.get("KeySchema"))).containsExactly(DynamoDbAuditAdapter.EVENT_ID + ":HASH");
        Map<String, Map<String, Object>> indexes = indexes(table);
        assertThat(indexes).containsOnlyKeys(
                DynamoDbAuditAdapter.AUDIT_LIST_INDEX, DynamoDbAuditAdapter.SOURCE_RESOURCE_INDEX);
        assertThat(keys(indexes.get(DynamoDbAuditAdapter.AUDIT_LIST_INDEX).get("KeySchema"))).containsExactly(
                DynamoDbAuditAdapter.AUDIT_LIST_PARTITION + ":HASH", DynamoDbAuditAdapter.AUDIT_LIST_SORT + ":RANGE");
        assertThat(keys(indexes.get(DynamoDbAuditAdapter.SOURCE_RESOURCE_INDEX).get("KeySchema"))).containsExactly(
                DynamoDbAuditAdapter.SOURCE_RESOURCE_PARTITION + ":HASH",
                DynamoDbAuditAdapter.SOURCE_RESOURCE_SORT + ":RANGE");
    }

    @Test
    void combinedListIndexProjectsOnlySafeFieldsAndNeverPayloads() throws IOException {
        Map<String, Object> projection = map(indexes(properties("SharedAuditTable"))
                .get(DynamoDbAuditAdapter.AUDIT_LIST_INDEX).get("Projection"));

        assertThat(projection.get("ProjectionType")).isEqualTo("INCLUDE");
        assertThat(list(projection.get("NonKeyAttributes"))).containsExactlyInAnyOrder(
                DynamoDbAuditAdapter.SOURCE_SERVICE, DynamoDbAuditAdapter.LEGAL_ENTITY_ID,
                DynamoDbAuditAdapter.ACTOR_ID, DynamoDbAuditAdapter.USER_ID, DynamoDbAuditAdapter.CLIENT_ID,
                DynamoDbAuditAdapter.ACCOUNT_ID, DynamoDbAuditAdapter.ACTION, DynamoDbAuditAdapter.OUTCOME,
                DynamoDbAuditAdapter.REASON_CODE, DynamoDbAuditAdapter.OCCURRED_AT,
                DynamoDbAuditAdapter.CORRELATION_ID);
    }

    @Test
    void tableIsEncryptedRecoverableRetainedAndNeverExpires() throws IOException {
        Map<String, Object> resource = resource("SharedAuditTable");
        Map<String, Object> table = map(resource.get("Properties"));

        assertThat(resource).containsEntry("DeletionPolicy", "Retain").containsEntry("UpdateReplacePolicy", "Retain");
        assertThat(table).doesNotContainKey("TimeToLiveSpecification");
        assertThat(map(table.get("PointInTimeRecoverySpecification")))
                .containsEntry("PointInTimeRecoveryEnabled", true);
        assertThat(map(table.get("SSESpecification"))).containsEntry("SSEEnabled", true).containsEntry("SSEType", "KMS");
        assertThat(map(map(template().get("Parameters")).get("DeletionProtection"))).containsEntry("Default", "true");
    }

    @Test
    void resourcePolicyDeniesEveryItemRewriteAndRemoval() throws IOException {
        Map<String, Object> statement = map(list(map(map(properties("SharedAuditTable").get("ResourcePolicy"))
                .get("PolicyDocument")).get("Statement")).getFirst());

        assertThat(statement).containsEntry("Effect", "Deny").containsEntry("Principal", "*");
        assertThat(list(statement.get("Action"))).contains(
                "dynamodb:DeleteItem", "dynamodb:UpdateItem", "dynamodb:BatchWriteItem", "dynamodb:DeleteTable");
    }

    @Test
    void userManagementPolicyGrantsOnlyCreateOnlyWriteAndReads() throws IOException {
        List<Object> statements = list(map(properties("UserManagementSharedAuditAccessPolicy")
                .get("PolicyDocument")).get("Statement"));
        Map<String, Object> dataPlane = map(statements.getFirst());

        assertThat(list(dataPlane.get("Action")))
                .containsExactlyInAnyOrder("dynamodb:PutItem", "dynamodb:GetItem", "dynamodb:Query");
        assertThat(Files.readString(TEMPLATE)).doesNotContain("ClientManagement", "AccountManagement");
    }

    private static Map<String, Map<String, Object>> indexes(Map<String, Object> table) {
        return list(table.get("GlobalSecondaryIndexes")).stream().map(SharedAuditStackContractTest::map)
                .collect(java.util.stream.Collectors.toMap(index -> (String) index.get("IndexName"), index -> index));
    }

    private static List<String> keys(Object schema) {
        return list(schema).stream().map(SharedAuditStackContractTest::map)
                .map(key -> key.get("AttributeName") + ":" + key.get("KeyType")).toList();
    }

    private static Map<String, Object> properties(String logicalId) throws IOException {
        return map(resource(logicalId).get("Properties"));
    }

    private static Map<String, Object> resource(String logicalId) throws IOException {
        return map(map(template().get("Resources")).get(logicalId));
    }

    /** CloudFormation short-form tags are stripped; only literal structure is asserted. */
    private static Map<String, Object> template() throws IOException {
        String yaml = Files.readString(TEMPLATE).replaceAll("!(Sub|Ref|GetAtt) ", "");
        return new Yaml().load(yaml);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }
}
