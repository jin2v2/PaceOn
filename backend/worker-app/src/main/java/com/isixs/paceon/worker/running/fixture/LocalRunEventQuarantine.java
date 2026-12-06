package com.isixs.paceon.worker.running.fixture;

import com.isixs.paceon.worker.running.EndedWorkerFailurePolicy;
import com.isixs.paceon.worker.running.RunEventQuarantine;
import com.isixs.paceon.worker.running.WorkerJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Local fixture quarantine. Raw records are retained for replay; production must use the agreed Kafka DLT. */
public final class LocalRunEventQuarantine implements RunEventQuarantine {
    private final Path root;

    public LocalRunEventQuarantine(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toRealPath();
    }

    @Override
    public void quarantine(ConsumerRecord<?, ?> record, Exception failure) {
        try {
            byte[] key = bytes(record.key());
            byte[] value = bytes(record.value());
            var envelope = new LinkedHashMap<String, Object>();
            envelope.put("topic", record.topic());
            envelope.put("partition", record.partition());
            envelope.put("offset", record.offset());
            envelope.put("key_base64", key == null ? null : Base64.getEncoder().encodeToString(key));
            envelope.put("value_base64", value == null ? null : Base64.getEncoder().encodeToString(value));
            envelope.put("reason", EndedWorkerFailurePolicy.reason(failure));
            envelope.put("error_type", rootCause(failure).getClass().getSimpleName());
            byte[] content = WorkerJson.write(envelope);
            String identity = WorkerJson.sha256((record.topic() + "\0" + record.partition() + "\0" + record.offset())
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            publish(root.resolve(identity + ".json"), content);
        } catch (IOException exc) {
            throw new UncheckedIOException("Failed to durably quarantine Kafka record", exc);
        }
    }

    private static byte[] bytes(Object value) {
        if (value == null || value instanceof byte[]) { return (byte[]) value; }
        throw new IllegalArgumentException("Quarantine accepts byte[] Kafka records only");
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) { cause = cause.getCause(); }
        return cause;
    }

    private static void publish(Path target, byte[] content) throws IOException {
        Path root = target.getParent();
        Path temp = Files.createTempFile(root, "quarantine-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(content);
                while (buffer.hasRemaining()) { channel.write(buffer); }
                channel.force(true);
            }
            try {
                Files.createLink(target, temp);
            } catch (FileAlreadyExistsException exc) {
                if (!Arrays.equals(Files.readAllBytes(target), content)) {
                    throw new IllegalArgumentException("Different quarantine record for the same Kafka offset", exc);
                }
            }
            if (!Arrays.equals(Files.readAllBytes(target), content)) { throw new IOException("Quarantine readback mismatch"); }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
