package com.devpulse.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public class FileWorkspaceStore implements WorkspaceStore {
    private final Path directory;

    public FileWorkspaceStore(Path directory) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();
        Files.createDirectories(this.directory);
    }

    private Path pathFor(String owner) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(owner.getBytes(StandardCharsets.UTF_8));
            return directory.resolve(HexFormat.of().formatHex(digest) + ".bin");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    @Override
    public synchronized Workspace load(String owner) {
        Path path = pathFor(owner);
        if (!Files.exists(path)) {
            return new Workspace();
        }
        try {
            return WorkspaceCodec.decode(Files.readAllBytes(path));
        } catch (IOException exception) {
            throw new IllegalStateException("Saved workspace could not be read. The original file has been preserved.", exception);
        }
    }

    @Override
    public synchronized void save(String owner, Workspace workspace) {
        Path temporary = null;
        try {
            byte[] bytes = WorkspaceCodec.encode(workspace);
            temporary = Files.createTempFile(directory, "snapshot-", ".tmp");
            Files.write(temporary, bytes);
            try {
                Files.move(temporary, pathFor(owner), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, pathFor(owner), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Workspace could not be saved.", exception);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException exception) {
                    System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Temporary snapshot cleanup failed.");
                }
            }
        }
    }

    @Override
    public String description() {
        return "Local file storage";
    }
}
