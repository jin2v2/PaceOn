package com.isixs.paceon.api.running.service;

import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

@Component
public class RunChunkBodyCodec {

    public byte[] compress(byte[] body) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
                gzip.write(body);
            }
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("러닝 원문 압축에 실패했습니다.", exception);
        }
    }

    public byte[] decompress(byte[] body) {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return gzip.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("저장된 러닝 원문 압축을 해제할 수 없습니다.", exception);
        }
    }
}
