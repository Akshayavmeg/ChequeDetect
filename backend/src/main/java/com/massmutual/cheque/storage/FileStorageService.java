package com.massmutual.cheque.storage;

import com.massmutual.cheque.config.StorageProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Stores uploads under a configured root that is never served statically. File names are
 * server-generated (uuid + detected extension); client file names never reach the filesystem.
 */
@Service
public class FileStorageService {

    private final Path root;

    public FileStorageService(StorageProperties properties) {
        this.root = Path.of(properties.root()).toAbsolutePath().normalize();
    }

    /** @return the path relative to the storage root (this is what the database stores) */
    public String store(byte[] data, String extension) {
        LocalDate today = LocalDate.now();
        String relative = "%d/%02d/%s.%s".formatted(today.getYear(), today.getMonthValue(), UUID.randomUUID(), extension);
        Path target = root.resolve(relative).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalStateException("Resolved path escapes the storage root");
        }
        try {
            Files.createDirectories(target.getParent());
            Path tmp = Files.createTempFile(target.getParent(), "upload-", ".tmp");
            try {
                Files.write(tmp, data);
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not store the uploaded file", e);
        }
        return relative;
    }

    /** Reads a stored file by the relative path kept in the database; refuses anything outside the storage root. */
    public byte[] read(String relative) {
        Path target = root.resolve(relative).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalStateException("Resolved path escapes the storage root");
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the stored file", e);
        }
    }

    public void deleteQuietly(String relative) {
        try {
            Files.deleteIfExists(root.resolve(relative).normalize());
        } catch (IOException ignored) {
            // best-effort cleanup of an orphaned file after a failed DB write
        }
    }
}
