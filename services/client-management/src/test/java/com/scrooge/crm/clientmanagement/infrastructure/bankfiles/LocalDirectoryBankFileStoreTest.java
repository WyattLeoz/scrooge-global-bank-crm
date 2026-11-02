package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileSourceException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ClaimedBankFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The local directory store keeps the same layout and moves as the S3 store. */
class LocalDirectoryBankFileStoreTest {

    @TempDir
    Path root;

    @Test
    void listsTheInboxInNameOrderUpToTheLimit() throws IOException {
        drop("b.csv", "bb");
        drop("a.csv", "a");
        drop("c.csv", "c");
        Files.createDirectories(root.resolve("inbound/nested"));
        LocalDirectoryBankFileStore store = new LocalDirectoryBankFileStore(root);

        List<BankFile> inbox = store.list(2);

        assertThat(inbox).extracting(BankFile::name).containsExactly("a.csv", "b.csv");
        assertThat(inbox.get(1).sizeBytes()).isEqualTo(2);
    }

    @Test
    void aClaimedFileIsFiledAwayWithItsResultAndItsRunFolderGoes() throws IOException {
        drop("a.csv", "content");
        LocalDirectoryBankFileStore store = new LocalDirectoryBankFileStore(root);
        UUID runId = UUID.randomUUID();

        BankFile claimed = store.claim(store.list(1).getFirst(), runId);
        assertThat(root.resolve("processing").resolve(runId.toString()).resolve("a.csv")).exists();
        assertThat(store.inProcessing()).containsExactly(new ClaimedBankFile(runId, claimed));
        assertThat(store.read(claimed, 100)).asString().isEqualTo("content");

        store.finish(claimed, BankFileStore.Destination.FAILED, LocalDate.of(2026, 11, 2), "{}".getBytes());

        assertThat(root.resolve("failed/2026/11/02/a.csv")).hasContent("content");
        assertThat(root.resolve("failed/2026/11/02/a.csv.result.json")).hasContent("{}");
        assertThat(root.resolve("processing")).isEmptyDirectory();
        assertThat(store.list(10)).isEmpty();
    }

    @Test
    void aReturnedFileIsInTheInboxAgain() throws IOException {
        drop("a.csv", "content");
        LocalDirectoryBankFileStore store = new LocalDirectoryBankFileStore(root);

        store.returnToInbox(store.claim(store.list(1).getFirst(), UUID.randomUUID()));

        assertThat(store.list(10)).extracting(BankFile::name).containsExactly("a.csv");
        assertThat(store.inProcessing()).isEmpty();
    }

    @Test
    void aFileOverTheLimitIsRefused() throws IOException {
        drop("a.csv", "content");
        LocalDirectoryBankFileStore store = new LocalDirectoryBankFileStore(root);

        assertThatThrownBy(() -> store.read(store.list(1).getFirst(), 3))
            .isInstanceOfSatisfying(BankFileSourceException.class,
                failure -> assertThat(failure.category()).isEqualTo(BankFileFailureCategory.FILE_TOO_LARGE));
    }

    @Test
    void aMissingRootOrFileIsNotFound() {
        LocalDirectoryBankFileStore missing = new LocalDirectoryBankFileStore(root.resolve("absent"));
        assertThatThrownBy(() -> missing.list(1)).isInstanceOfSatisfying(BankFileSourceException.class,
            failure -> assertThat(failure.category()).isEqualTo(BankFileFailureCategory.SOURCE_NOT_FOUND));

        LocalDirectoryBankFileStore store = new LocalDirectoryBankFileStore(root);
        assertThatThrownBy(() -> store.read(new BankFile("x.csv", root.resolve("x.csv").toString(), 1), 10))
            .isInstanceOfSatisfying(BankFileSourceException.class,
                failure -> assertThat(failure.category()).isEqualTo(BankFileFailureCategory.SOURCE_NOT_FOUND));
    }

    @Test
    void aStrayFileInProcessingHasNoRun() throws IOException {
        Files.createDirectories(root.resolve("processing/not-a-run"));
        Files.writeString(root.resolve("processing/not-a-run/a.csv"), "x");

        assertThat(new LocalDirectoryBankFileStore(root).inProcessing())
            .extracting(ClaimedBankFile::runId).containsExactly((UUID) null);
    }

    private void drop(String name, String content) throws IOException {
        Files.createDirectories(root.resolve("inbound"));
        Files.writeString(root.resolve("inbound").resolve(name), content);
    }
}
