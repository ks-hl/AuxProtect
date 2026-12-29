package dev.heliosares.auxprotect.utils;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Covers version ordering, the development build test and the GitHub release feed check.
 */
public class TestUpdateChecker {

    private static final String TAG_URL = "https://github.com/ks-hl/AuxProtect/releases/tag/";

    private static String feedOf(String... tags) {
        StringBuilder feed = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<feed xmlns=\"http://www.w3.org/2005/Atom\" xml:lang=\"en-US\">\n"
                + "  <id>tag:github.com,2008:https://github.com/ks-hl/AuxProtect/releases</id>\n"
                + "  <link type=\"text/html\" rel=\"alternate\" href=\"https://github.com/ks-hl/AuxProtect/releases\"/>\n"
                + "  <title>Release notes from AuxProtect</title>\n");
        for (String tag : tags) {
            feed.append("  <entry>\n")
                    .append("    <id>tag:github.com,2008:Repository/1/").append(tag).append("</id>\n")
                    .append("    <link rel=\"alternate\" type=\"text/html\" href=\"").append(TAG_URL).append(tag).append("\"/>\n")
                    .append("    <title>").append(tag).append("</title>\n")
                    .append("  </entry>\n");
        }
        return feed.append("</feed>\n").toString();
    }

    private static final String SAMPLE = feedOf("v2.1-beta.1", "2.1-build.3", "v2.0.2-rc.1", "1.3.5", "v2.0.1", "v2.0", "v2.0-rc.1", "1.3.4-pre3");

    private HttpServer server;

    @After
    public void stopServer() {
        if (server != null) server.stop(0);
    }

    private URI serve(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/releases.atom");
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int code, byte[] body) throws IOException {
        exchange.sendResponseHeaders(code, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static void assertOffered(String running, String version, String tag) {
        Optional<UpdateChecker.Update> update = UpdateChecker.pick(SAMPLE, running);
        assertTrue(running + " should be offered " + version, update.isPresent());
        assertEquals(version, update.get().version());
        assertEquals(TAG_URL + tag, update.get().url());
    }

    private static void assertNothingOffered(String feed, String running) {
        assertEquals(running, Optional.empty(), UpdateChecker.pick(feed, running));
    }

    @Test
    public void pick_runningRelease_offersNewestRelease() {
        assertOffered("2.0", "2.0.1", "v2.0.1");
    }

    @Test
    public void pick_runningNewestRelease_offersNothing() {
        assertNothingOffered(SAMPLE, "2.0.1");
    }

    @Test
    public void pick_runningReleaseCandidateOfOlderRelease_offersNewestRelease() {
        assertOffered("2.0-rc.1", "2.0.1", "v2.0.1");
    }

    @Test
    public void pick_runningPreReleaseWithNoNewerRelease_offersNewerPreRelease() {
        assertOffered("2.0.2-pre.1", "2.0.2-rc.1", "v2.0.2-rc.1");
        assertTrue(UpdateChecker.pick(SAMPLE, "2.0.2-pre.1").get().url().endsWith("/tag/v2.0.2-rc.1"));
    }

    @Test
    public void pick_runningNewestPreRelease_offersNothing() {
        assertNothingOffered(SAMPLE, "2.0.2-rc.1");
    }

    @Test
    public void pick_runningOldRelease_offersNewestRelease() {
        assertOffered("1.3.4", "2.0.1", "v2.0.1");
    }

    @Test
    public void pick_runningDevelopmentBuild_offersNothing() {
        assertNothingOffered(SAMPLE, "2.0-build.6");
    }

    @Test
    public void pick_feedWithoutEntries_offersNothing() {
        assertNothingOffered(feedOf(), "2.0");
        assertNothingOffered(feedOf(), "2.0-rc.1");
    }

    @Test
    public void pick_unknownSuffixTags_neverOffered() {
        String feed = feedOf("v2.1-beta.1", "2.1-build.3", "2.1-SNAPSHOT");
        assertNothingOffered(feed, "2.0");
        assertNothingOffered(feed, "2.0-pre.1");
        assertNothingOffered(feed, "2.0-rc.1");
    }

    @Test
    public void pick_duplicateLinks_offerTheSameRelease() {
        String feed = feedOf("v2.0.1", "v2.0.1", "v2.0");
        Optional<UpdateChecker.Update> update = UpdateChecker.pick(feed, "2.0");
        assertTrue(update.isPresent());
        assertEquals("2.0.1", update.get().version());
    }

    @Test
    public void pick_otherOwnerInHref_stillMatches() {
        String feed = "<entry><link rel=\"alternate\" type=\"text/html\" href=\"https://github.com/someone/Renamed/releases/tag/v3.0\"/></entry>";
        Optional<UpdateChecker.Update> update = UpdateChecker.pick(feed, "2.0");
        assertTrue(update.isPresent());
        assertEquals("3.0", update.get().version());
        assertEquals("https://github.com/someone/Renamed/releases/tag/v3.0", update.get().url());
    }

    @Test
    public void isCheckable_releaseAndPreReleaseVersions_true() {
        assertTrue(UpdateChecker.isCheckable("2.0"));
        assertTrue(UpdateChecker.isCheckable("2.1-rc.2"));
        assertTrue(UpdateChecker.isCheckable("1.3.4-pre1"));
    }

    @Test
    public void isCheckable_buildsPlaceholdersSnapshotsAndNull_false() {
        assertFalse(UpdateChecker.isCheckable("2.0-build.6"));
        assertFalse(UpdateChecker.isCheckable("!blank"));
        assertFalse(UpdateChecker.isCheckable("!plugin not found"));
        assertFalse(UpdateChecker.isCheckable("2.1-SNAPSHOT"));
        assertFalse(UpdateChecker.isCheckable(null));
    }

    @Test
    public void fetch_localFeed_returnsOfferAndSendsUserAgent() throws IOException {
        AtomicReference<String> userAgent = new AtomicReference<>();
        URI uri = serve(exchange -> {
            userAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
            reply(exchange, 200, SAMPLE.getBytes(StandardCharsets.UTF_8));
        });
        Optional<UpdateChecker.Update> update = UpdateChecker.fetch(uri, "2.0");
        assertTrue(update.isPresent());
        assertEquals("2.0.1", update.get().version());
        assertEquals(TAG_URL + "v2.0.1", update.get().url());
        assertEquals("AuxProtect/2.0", userAgent.get());
    }

    @Test
    public void fetch_http500_throwsIOException() throws IOException {
        URI uri = serve(exchange -> reply(exchange, 500, "oops".getBytes(StandardCharsets.UTF_8)));
        IOException e = assertThrows(IOException.class, () -> UpdateChecker.fetch(uri, "2.0"));
        assertEquals("Update check got HTTP 500", e.getMessage());
    }

    @Test
    public void fetch_replySlowerThanReadTimeout_throwsIOException() throws IOException {
        URI uri = serve(exchange -> {
            try {
                Thread.sleep(7000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                reply(exchange, 200, SAMPLE.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // the client has given up already
            }
        });
        long start = System.nanoTime();
        assertThrows(IOException.class, () -> UpdateChecker.fetch(uri, "2.0"));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue("gave up after " + elapsedMs + " ms", elapsedMs < 7000);
    }

    @Test
    public void fetch_bodyOverOneMebibyte_throwsIOException() throws IOException {
        byte[] body = new byte[1_100_000];
        Arrays.fill(body, (byte) 'a');
        URI uri = serve(exchange -> {
            try {
                reply(exchange, 200, body);
            } catch (IOException ignored) {
                // the client stops reading once the limit is passed
            }
        });
        IOException e = assertThrows(IOException.class, () -> UpdateChecker.fetch(uri, "2.0"));
        assertEquals("Update feed is larger than 1 MB", e.getMessage());
    }

    @Test
    public void fetch_developmentBuild_returnsEmptyWithoutConnecting() throws IOException {
        AtomicReference<Boolean> called = new AtomicReference<>(false);
        URI uri = serve(exchange -> {
            called.set(true);
            reply(exchange, 200, SAMPLE.getBytes(StandardCharsets.UTF_8));
        });
        assertEquals(Optional.empty(), UpdateChecker.fetch(uri, "2.1-build.1"));
        assertFalse(called.get());
    }

    private static int cmp(String a, String b) {
        return new UpdateChecker.Version(a).compareTo(new UpdateChecker.Version(b));
    }

    private static void assertSameVersion(String a, String b) {
        assertEquals(a + " == " + b, 0, cmp(a, b));
        assertEquals(b + " == " + a, 0, cmp(b, a));
    }

    private static void assertOlder(String a, String b) {
        assertTrue(a + " < " + b, cmp(a, b) < 0);
        assertTrue(b + " > " + a, cmp(b, a) > 0);
    }

    @Test
    public void compareTo_sameVersionSpelledDifferently_isEqual() {
        assertSameVersion("1.4-pre1", "1.4.0-pre.1");
        assertSameVersion("1.4-pre1", "1.4-pre.1");
        assertSameVersion("v1.4", "1.4.0");
        assertSameVersion("1.4-rc2", "1.4.0-rc.2");
        assertSameVersion("1.4-build7", "1.4-build.7");
    }

    @Test
    public void compareTo_buildPreRcAndRelease_orderCorrectly() {
        assertOlder("1.4-pre.1", "1.4-pre.2");
        assertOlder("1.4-pre.2", "1.4-rc1");
        assertOlder("1.4-rc.1", "1.4");
        assertOlder("1.4-build.7", "1.4-pre.1");
        assertOlder("1.4-build.1", "1.4-build.2");
        assertOlder("1.3.3", "1.4-build.1");
        assertOlder("1.4", "1.4.1-build.1");
        assertOlder("1.9", "1.10");
        assertOlder("1.4-pre.9", "1.4-pre.10");
    }

    @Test
    public void compareVersions_returnsWhichSideIsGreater() {
        assertEquals(1, UpdateChecker.compareVersions("1.4-pre.1", "1.4"));
        assertEquals(-1, UpdateChecker.compareVersions("1.4", "1.4-pre.1"));
        assertEquals(0, UpdateChecker.compareVersions("1.4", "1.4.0"));
    }

    @Test
    public void isDevelopmentBuild_buildTag_true() {
        assertTrue(UpdateChecker.isDevelopmentBuild("1.4-build.1"));
        assertTrue(UpdateChecker.isDevelopmentBuild("1.4.2-build12"));
        assertTrue(UpdateChecker.isDevelopmentBuild("1.4-BUILD.3"));
    }

    @Test
    public void isDevelopmentBuild_releasePreOrNull_false() {
        assertFalse(UpdateChecker.isDevelopmentBuild("1.4"));
        assertFalse(UpdateChecker.isDevelopmentBuild("1.4-pre.1"));
        assertFalse(UpdateChecker.isDevelopmentBuild("1.4-pre1"));
        assertFalse(UpdateChecker.isDevelopmentBuild(null));
    }
}
