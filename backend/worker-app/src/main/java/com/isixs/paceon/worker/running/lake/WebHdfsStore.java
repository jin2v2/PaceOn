package com.isixs.paceon.worker.running.lake;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/** Development WebHDFS OPEN client; endpoint/root/user are trusted operator configuration. */
public final class WebHdfsStore implements LakeStore {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final String base;
    private final String user;

    public WebHdfsStore(URI endpoint, String root, String user) {
        if (!("http".equals(endpoint.getScheme()) || "https".equals(endpoint.getScheme()))
                || endpoint.getHost() == null || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                || !root.startsWith("/") || root.endsWith("/")) {
            throw new IllegalArgumentException("Invalid WebHDFS endpoint/root");
        }
        LakeStore.checkPath(root.substring(1));
        this.base = endpoint.toString().replaceAll("/+$", "") + "/webhdfs/v1" + root + "/";
        this.user = URLEncoder.encode(user, StandardCharsets.UTF_8);
    }

    @Override
    public Optional<byte[]> read(String path) throws IOException {
        LakeStore.checkPath(path);
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path + "?op=OPEN&user.name=" + user))
                .timeout(Duration.ofSeconds(5)).GET().build();
        try {
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 404) {
                return Optional.empty();
            }
            if (response.statusCode() != 200) {
                throw new IOException("WebHDFS read failed: HTTP " + response.statusCode());
            }
            if (response.body().length > 8_000_000) {
                throw new IllegalArgumentException("Lake object exceeds local reader limit");
            }
            return Optional.of(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("WebHDFS read interrupted", e);
        }
    }
}
