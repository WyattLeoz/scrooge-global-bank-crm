package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Holds the deployed audit table (terraform/environments/dev/storage.tf) and User Management's access to
 * it (services.tf) to what {@link DynamoDbAuditAdapter} relies on: its key and index names, encryption,
 * point-in-time recovery, no expiry, and writes that can only add records.
 */
class AuditTableTerraformContractTest {

    private static final Path STORAGE = Path.of("../../terraform/environments/dev/storage.tf");
    private static final Path SERVICES = Path.of("../../terraform/environments/dev/services.tf");

    @Test
    void tableKeysAndIndexesMatchTheAdapter() throws IOException {
        String table = auditTable();
        assertThat(table).containsPattern("hash_key\\s*=\\s*\"" + DynamoDbAuditAdapter.EVENT_ID + "\"");
        Map<String, String> indexes = indexes(table);
        assertThat(indexes).containsOnlyKeys(DynamoDbAuditAdapter.AUDIT_LIST_INDEX, DynamoDbAuditAdapter.SOURCE_RESOURCE_INDEX);
        assertKeys(indexes.get(DynamoDbAuditAdapter.AUDIT_LIST_INDEX),
            DynamoDbAuditAdapter.AUDIT_LIST_PARTITION, DynamoDbAuditAdapter.AUDIT_LIST_SORT);
        assertKeys(indexes.get(DynamoDbAuditAdapter.SOURCE_RESOURCE_INDEX),
            DynamoDbAuditAdapter.SOURCE_RESOURCE_PARTITION, DynamoDbAuditAdapter.SOURCE_RESOURCE_SORT);
    }

    @Test
    void tableIsEncryptedRecoverableAndNeverExpires() throws IOException {
        String table = auditTable();
        assertThat(table).containsPattern("server_side_encryption\\s*\\{\\s*enabled\\s*=\\s*true\\s*kms_key_arn")
            .containsPattern("point_in_time_recovery\\s*\\{\\s*enabled\\s*=\\s*true")
            .doesNotContain("ttl");
    }

    @Test
    void userManagementCanOnlyAddAndReadRecords() throws IOException {
        Matcher statement = Pattern.compile("Action = \\[([^\\]]*)\\], Resource = \\[aws_dynamodb_table\\.audit\\.arn")
            .matcher(Files.readString(SERVICES));
        assertThat(statement.find()).as("User Management's statement on the audit table").isTrue();
        assertThat(statement.group(1).replaceAll("[\\s\"]", "").split(","))
            .containsExactlyInAnyOrder("dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:Query");
        assertThat(statement.find()).as("no second statement on the audit table").isFalse();
    }

    private static String auditTable() throws IOException {
        String storage = Files.readString(STORAGE).replace("\r\n", "\n");
        int start = storage.indexOf("resource \"aws_dynamodb_table\" \"audit\"");
        assertThat(start).as("the audit table in storage.tf").isNotNegative();
        int end = storage.indexOf("\n}\n", start);
        return storage.substring(start, end);
    }

    private static Map<String, String> indexes(String table) {
        Map<String, String> found = new LinkedHashMap<>();
        Matcher index = Pattern.compile("(?s)global_secondary_index \\{(.*?)\\n  \\}").matcher(table);
        while (index.find()) {
            Matcher name = Pattern.compile("name\\s*=\\s*\"([^\"]+)\"").matcher(index.group(1));
            assertThat(name.find()).isTrue();
            found.put(name.group(1), index.group(1));
        }
        return found;
    }

    private static void assertKeys(String index, String partition, String sort) {
        assertThat(index).containsPattern("attribute_name\\s*=\\s*\"" + partition + "\"\\s*key_type\\s*=\\s*\"HASH\"")
            .containsPattern("attribute_name\\s*=\\s*\"" + sort + "\"\\s*key_type\\s*=\\s*\"RANGE\"");
    }
}
