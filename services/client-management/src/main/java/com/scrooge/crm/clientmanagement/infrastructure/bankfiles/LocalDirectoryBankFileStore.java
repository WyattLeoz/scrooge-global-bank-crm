package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFile;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileFailureCategory;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileSourceException;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.BankFileStore;
import com.scrooge.crm.clientmanagement.domain.importing.bankfile.ClaimedBankFile;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The bank file store as a local directory holding {@code inbound/}, {@code processing/},
 * {@code processed/} and {@code failed/}, for local runs, the demo bootstrap and tests. Files move
 * with {@link Files#move} (atomically where the file system allows), so the layout and the order of
 * moves match the S3 store. The root must exist; the four folders are created when needed.
 */
public class LocalDirectoryBankFileStore implements BankFileStore {

    private final Path root;

    public LocalDirectoryBankFileStore(Path root) {
        if (root == null) {
            throw new IllegalArgumentException("directory is required");
        }
        this.root = root;
    }

    @Override
    public List<BankFile> list(int max) {
        Path inbound = folder("inbound");
        try (Stream<Path> files = Files.list(inbound)) {
            return files.filter(Files::isRegularFile)
                .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                .limit(max)
                .map(path -> file(path.getFileName().toString(), path))
                .toList();
        } catch (IOException failure) {
            throw classify(failure, "list the bank file inbox");
        }
    }

    @Override
    public BankFile claim(BankFile inbound, UUID runId) {
        Path target = folder("processing").resolve(runId.toString()).resolve(inbound.name());
        move(Path.of(inbound.objectKey()), target, "claim a bank file");
        return new BankFile(inbound.name(), target.toString(), inbound.sizeBytes());
    }

    @Override
    public byte[] read(BankFile file, long maxBytes) {
        try {
            Path path = Path.of(file.objectKey());
            if (Files.size(path) > maxBytes) {
                throw new BankFileSourceException(BankFileFailureCategory.FILE_TOO_LARGE,
                    "The bank file is over the size limit");
            }
            return Files.readAllBytes(path);
        } catch (IOException failure) {
            throw classify(failure, "read a bank file");
        }
    }

    @Override
    public void finish(BankFile claimed, Destination destination, LocalDate day, byte[] result) {
        Path target = folder(destination == Destination.PROCESSED ? "processed" : "failed")
            .resolve(String.format(Locale.ROOT, "%04d", day.getYear()))
            .resolve(String.format(Locale.ROOT, "%02d", day.getMonthValue()))
            .resolve(String.format(Locale.ROOT, "%02d", day.getDayOfMonth()))
            .resolve(claimed.name());
        try {
            if (result != null) {
                Files.createDirectories(target.getParent());
                Files.write(target.resolveSibling(claimed.name() + S3BankFileStore.RESULT_SUFFIX), result);
            }
        } catch (IOException failure) {
            throw classify(failure, "write a bank file result");
        }
        move(Path.of(claimed.objectKey()), target, "file away a bank file");
    }

    @Override
    public void returnToInbox(BankFile claimed) {
        move(Path.of(claimed.objectKey()), folder("inbound").resolve(claimed.name()), "return a bank file to the inbox");
    }

    @Override
    public List<ClaimedBankFile> inProcessing() {
        Path processing = folder("processing");
        List<ClaimedBankFile> claimed = new ArrayList<>();
        try (Stream<Path> files = Files.walk(processing)) {
            for (Path path : files.filter(Files::isRegularFile).sorted().toList()) {
                Path relative = processing.relativize(path);
                UUID runId = relative.getNameCount() > 1 ? runId(relative.getName(0).toString()) : null;
                String name = relative.getNameCount() > 1
                    ? relative.subpath(1, relative.getNameCount()).toString() : relative.toString();
                claimed.add(new ClaimedBankFile(runId, file(name, path)));
            }
            return claimed;
        } catch (IOException failure) {
            throw classify(failure, "list claimed bank files");
        }
    }

    private Path folder(String name) {
        if (!Files.isDirectory(root)) {
            throw new BankFileSourceException(BankFileFailureCategory.SOURCE_NOT_FOUND,
                "The bank file directory does not exist");
        }
        Path folder = root.resolve(name);
        try {
            return Files.createDirectories(folder);
        } catch (IOException failure) {
            throw classify(failure, "prepare the bank file directory");
        }
    }

    private static void move(Path from, Path to, String action) {
        try {
            Files.createDirectories(to.getParent());
            try {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
            }
            deleteEmptyParent(from);
        } catch (IOException failure) {
            throw classify(failure, action);
        }
    }

    /** Removes an emptied {@code processing/<runId>/} folder, as an S3 prefix disappears with its last object. */
    private static void deleteEmptyParent(Path moved) throws IOException {
        Path parent = moved.getParent();
        if (parent != null && parent.getParent() != null
            && "processing".equals(parent.getParent().getFileName().toString())) {
            try (Stream<Path> left = Files.list(parent)) {
                if (left.findAny().isEmpty()) {
                    Files.deleteIfExists(parent);
                }
            }
        }
    }

    private static BankFile file(String name, Path path) {
        try {
            return new BankFile(name, path.toString(), Files.size(path));
        } catch (IOException failure) {
            throw classify(failure, "read a bank file's size");
        }
    }

    private static UUID runId(String segment) {
        try {
            return UUID.fromString(segment);
        } catch (IllegalArgumentException notARun) {
            return null;
        }
    }

    private static BankFileSourceException classify(IOException failure, String action) {
        if (failure instanceof NoSuchFileException) {
            return new BankFileSourceException(BankFileFailureCategory.SOURCE_NOT_FOUND,
                "Could not " + action + ": it does not exist", failure);
        }
        if (failure instanceof AccessDeniedException) {
            return new BankFileSourceException(BankFileFailureCategory.SOURCE_ACCESS_DENIED,
                "Could not " + action + ": access denied", failure);
        }
        return new BankFileSourceException(BankFileFailureCategory.SOURCE_UNAVAILABLE,
            "Could not " + action, failure);
    }
}
