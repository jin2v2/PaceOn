package com.isixs.paceon.worker.running.lake;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import org.apache.parquet.io.InputFile;
import org.apache.parquet.io.SeekableInputStream;

final class ByteArrayInputFile implements InputFile {
    private final byte[] data;

    ByteArrayInputFile(byte[] data) { this.data = data; }

    @Override
    public long getLength() { return data.length; }

    @Override
    public SeekableInputStream newStream() {
        return new SeekableInputStream() {
            private final ByteBuffer buffer = ByteBuffer.wrap(data);

            @Override
            public long getPos() { return buffer.position(); }

            @Override
            public void seek(long position) throws IOException {
                if (position < 0 || position > data.length) { throw new EOFException(); }
                buffer.position((int) position);
            }

            @Override
            public int read() { return buffer.hasRemaining() ? Byte.toUnsignedInt(buffer.get()) : -1; }

            @Override
            public int read(byte[] target, int offset, int length) {
                if (length == 0) { return 0; }
                if (!buffer.hasRemaining()) { return -1; }
                int count = Math.min(length, buffer.remaining());
                buffer.get(target, offset, count);
                return count;
            }

            @Override
            public void readFully(byte[] target) throws IOException { readFully(target, 0, target.length); }

            @Override
            public void readFully(byte[] target, int start, int length) throws IOException {
                if (buffer.remaining() < length) { throw new EOFException(); }
                buffer.get(target, start, length);
            }

            @Override
            public int read(ByteBuffer target) {
                if (!target.hasRemaining()) { return 0; }
                if (!buffer.hasRemaining()) { return -1; }
                int count = Math.min(buffer.remaining(), target.remaining());
                ByteBuffer portion = buffer.slice();
                portion.limit(count);
                target.put(portion);
                buffer.position(buffer.position() + count);
                return count;
            }

            @Override
            public void readFully(ByteBuffer target) throws IOException {
                if (buffer.remaining() < target.remaining()) { throw new EOFException(); }
                read(target);
            }
        };
    }
}
