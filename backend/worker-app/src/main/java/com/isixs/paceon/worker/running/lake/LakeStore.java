package com.isixs.paceon.worker.running.lake;

import java.io.IOException;
import java.util.Optional;

public interface LakeStore {
    Optional<byte[]> read(String relativePath) throws IOException;

    static void checkPath(String path) {
        if (!path.matches("[A-Za-z0-9_./-]+") || path.startsWith("/")
                || java.util.Arrays.asList(path.split("/")).contains("..")) {
            throw new IllegalArgumentException("Unsafe lake-relative path");
        }
    }
}
