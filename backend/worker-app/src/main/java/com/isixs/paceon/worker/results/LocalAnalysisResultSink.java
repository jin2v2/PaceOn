package com.isixs.paceon.worker.results;

import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Local development adapter. Keeps every generation; never updates service DB/current state. */
public final class LocalAnalysisResultSink implements AnalysisResultSink {
    private final Path root;
    public LocalAnalysisResultSink(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toRealPath();
    }

    @Override public Outcome accept(AnalysisCompletedEvent event) throws IOException {
        Path target = root.resolve(event.runId() + "-g" + event.generation() + ".json");
        if (Files.isSymbolicLink(target)) { throw new IOException("Staging target is a symbolic link"); }
        byte[] bytes = WorkerJson.write(event.payload());
        Path temp = Files.createTempFile(root, "result-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) { channel.write(buffer); }
                channel.force(true);
            }
            try { Files.createLink(target, temp); }
            catch (FileAlreadyExistsException duplicate) { /* Validate existing data below. */ }
            if (!WorkerJson.read(Files.readAllBytes(target)).equals(event.payload())) {
                throw new IllegalArgumentException("Conflicting result for the same run/generation");
            }
        } finally { Files.deleteIfExists(temp); }
        return Outcome.STAGED;
    }
}
