package com.isixs.paceon.worker.running.fixture;

import com.isixs.paceon.worker.running.PostgresDraft;
import com.isixs.paceon.worker.running.RunEndedEvent;
import com.isixs.paceon.worker.running.RunResultSink;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Explicit local-only staging, not a jobs database or a PostgreSQL transaction. */
public final class LocalDraftSink implements RunResultSink {
    private final Path root;

    public LocalDraftSink(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toRealPath();
    }

    @Override
    public void stage(RunEndedEvent event, PostgresDraft draft) throws IOException {
        Path target = root.resolve(event.fingerprint() + ".json");
        byte[] bytes = WorkerJson.write(draft);
        Path temp = Files.createTempFile(root, "draft-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) { channel.write(buffer); }
                channel.force(true);
            }
            try {
                Files.createLink(target, temp); // Atomic publish without replacing another event result.
            } catch (FileAlreadyExistsException e) {
                if (!Arrays.equals(Files.readAllBytes(target), bytes)) {
                    throw new IllegalArgumentException("Different draft for same ended event", e);
                }
            }
            if (!Arrays.equals(Files.readAllBytes(target), bytes)) { throw new IOException("Draft readback mismatch"); }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
