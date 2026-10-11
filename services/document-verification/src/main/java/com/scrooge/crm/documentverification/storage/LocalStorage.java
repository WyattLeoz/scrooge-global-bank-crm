package com.scrooge.crm.documentverification.storage;

import com.scrooge.crm.documentverification.application.Ports;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component @Profile("dev")
public class LocalStorage implements Ports.Storage {
    private final Path root;
    public LocalStorage(@Value("${DOCUMENT_LOCAL_STORAGE:./local-document-storage}") String directory) { root = Path.of(directory).toAbsolutePath().normalize(); }
    public void put(String key, byte[] bytes, String type) {
        try { var path = resolve(key); Files.createDirectories(path.getParent()); Files.write(path, bytes); }
        catch (Exception error) { throw new IllegalStateException("Local storage unavailable", error); }
    }
    public byte[] get(String key) {
        try { return Files.readAllBytes(resolve(key)); }
        catch (Exception error) { throw new IllegalStateException("Local storage unavailable", error); }
    }
    private Path resolve(String key) {
        var path = root.resolve(key).normalize();
        if (!path.startsWith(root)) throw new IllegalArgumentException("Invalid storage key");
        return path;
    }
}
