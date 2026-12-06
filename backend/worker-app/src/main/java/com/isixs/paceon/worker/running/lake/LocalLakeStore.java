package com.isixs.paceon.worker.running.lake;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Optional;

/** Filesystem fixture adapter; not a substitute for a live HDFS verification. */
public final class LocalLakeStore implements LakeStore {
    private final Path root;

    public LocalLakeStore(Path root) throws IOException {
        this.root = root.toRealPath();
    }

    @Override
    public Optional<byte[]> read(String path) throws IOException {
        LakeStore.checkPath(path);
        try {
            Path target = root.resolve(path).toRealPath();
            if (!target.startsWith(root)) {
                throw new IllegalArgumentException("Path escaped lake root");
            }
            if (Files.size(target) > 8_000_000) {
                throw new IllegalArgumentException("Lake object exceeds local reader limit");
            }
            return Optional.of(Files.readAllBytes(target));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }
}
