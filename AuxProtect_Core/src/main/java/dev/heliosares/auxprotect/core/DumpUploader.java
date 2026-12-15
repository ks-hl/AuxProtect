package dev.heliosares.auxprotect.core;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Uploads a redacted dump to mclo.gs; replaceable so tests never reach the network.
 */
public interface DumpUploader {
    /**
     * Uploads the report and returns its public URL.
     *
     * @throws IOException when the upload fails or mclo.gs rejects the report.
     */
    String upload(String content) throws IOException;

    /**
     * The production uploader: a form POST to mclo.gs with bounded connect and request times.
     */
    final class McloGsUploader implements DumpUploader {
        private static final URI ENDPOINT = URI.create("https://api.mclo.gs/1/log");
        private static final Pattern SUCCESS = Pattern.compile("\"success\"\\s*:\\s*(true|false)");
        private static final Duration TIMEOUT = Duration.ofSeconds(10);

        @Override
        public String upload(String content) throws IOException {
            HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
            String body = "content=" + URLEncoder.encode(content, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(ENDPOINT)
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted while uploading", e);
            }
            String json = response.body();
            String url = jsonString(json, "url");
            Matcher success = SUCCESS.matcher(json);
            if (success.find() && Boolean.parseBoolean(success.group(1)) && url != null) {
                return url;
            }
            String error = jsonString(json, "error");
            if (error != null) {
                throw new IOException(error);
            }
            if (url != null) {
                return url;
            }
            throw new IOException("unexpected response from mclo.gs");
        }

        private static String jsonString(String json, String key) {
            Matcher matcher = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
            if (!matcher.find()) {
                return null;
            }
            return unescape(matcher.group(1));
        }

        private static String unescape(String value) {
            StringBuilder out = new StringBuilder(value.length());
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c != '\\' || i + 1 >= value.length()) {
                    out.append(c);
                    continue;
                }
                char next = value.charAt(++i);
                switch (next) {
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (i + 4 < value.length()) {
                            out.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> out.append(next);
                }
            }
            return out.toString();
        }
    }
}
