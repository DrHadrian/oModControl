package de.drhadrian.oModControl.modrinth;

import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Requests and answers in Modrinth's documented format, and every way an answer can be unusable. */
class ModrinthClientTest {

    private static final String HASH = "a".repeat(128);

    /** A version object as Modrinth documents it (shortened). */
    static String versionJson(final String id, final String project, final String number, final String published, final String sha512) {
        return """
            {"id":"%s","project_id":"%s","author_id":"x","name":"n","version_number":"%s","changelog":null,
             "date_published":"%s","downloads":5,"version_type":"release","game_versions":["26.3"],"loaders":["fabric"],
             "featured":false,"status":"listed","environment":"client_and_server","dependencies":[],
             "files":[{"hashes":{"sha512":"%s","sha1":"b"},"url":"https://cdn.modrinth.com/data/%s/versions/%s/f.jar",
                       "filename":"f-%s.jar","primary":true,"size":1234,"file_type":null},
                      {"hashes":{"sha512":"%s","sha1":"c"},"url":"https://cdn.modrinth.com/s.jar","filename":"sources.jar",
                       "primary":false,"size":1,"file_type":"sources-jar"}]}
            """.formatted(id, project, number, published, sha512, project, id, number, "f".repeat(128));
    }

    @Test
    void versionsFromHashesSendsTheDocumentedRequestAndReadsTheAnswer() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200,
            "{\"" + HASH.toUpperCase() + "\":" + versionJson("ver1", "AANobbMI", "0.7.2", "2026-10-01T12:00:00Z", HASH) + "}"));
        final Map<String, ModrinthClient.Version> found = new ModrinthClient(http).versionsFromHashes(List.of(HASH, HASH)).join();

        assertEquals(List.of("POST /version_files"), http.requests);
        assertTrue(http.bodies.getFirst().contains("\"algorithm\":\"sha512\""), http.bodies.getFirst());
        assertEquals(1, http.bodies.getFirst().split(HASH, -1).length - 1, "duplicates are asked once");
        final ModrinthClient.Version v = found.get(HASH);
        assertNotNull(v, "keys are matched in lower case");
        assertEquals("ver1", v.id());
        assertEquals("AANobbMI", v.project());
        assertEquals("0.7.2", v.versionNumber());
        assertEquals("release", v.versionType());
        assertEquals(1_790_856_000_000L, v.published());
        assertEquals(List.of("fabric"), v.loaders());
        assertEquals("f-0.7.2.jar", v.primaryFile().fileName());
        assertEquals(HASH, v.primaryFile().sha512());
    }

    @Test
    void manyHashesAreSplitIntoBatches() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200, "{}"));
        final List<String> hashes = new ArrayList<>();
        for (int i = 0; i < ModrinthClient.BATCH * 2 + 1; i++) {
            hashes.add(String.format("%0128x", i));
        }
        assertEquals(Map.of(), new ModrinthClient(http).versionsFromHashes(hashes).join(), "unknown files are simply missing");
        assertEquals(3, http.requests.size());
    }

    @Test
    void nothingToAskSendsNothing() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(500, ""));
        assertEquals(Map.of(), new ModrinthClient(http).versionsFromHashes(List.of()).join());
        assertEquals(List.of(), http.requests);
    }

    @Test
    void projectsAreAskedWithAJsonList() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200,
            "[{\"id\":\"AANobbMI\",\"slug\":\"sodium\",\"title\":\"Sodium\",\"project_type\":\"mod\"}]"));
        final Map<String, ModrinthClient.Project> projects = new ModrinthClient(http).projects(List.of("AANobbMI", "missing1")).join();
        assertEquals(new ModrinthClient.Project("AANobbMI", "sodium", "Sodium", "mod"), projects.get("AANobbMI"));
        assertEquals("GET /projects?ids=[\"AANobbMI\",\"missing1\"]", URLDecoder.decode(http.requests.getFirst(), StandardCharsets.UTF_8));
    }

    @Test
    void projectVersionsAreFilteredAndNewestFirst() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200, "["
            + versionJson("old", "P", "1.0", "2026-01-01T00:00:00Z", HASH) + ","
            + versionJson("new", "P", "1.1", "2026-06-01T00:00:00.123456Z", HASH) + "]"));
        final List<ModrinthClient.Version> versions = new ModrinthClient(http).projectVersions("P", "fabric", "26.3").join();
        assertEquals(List.of("new", "old"), versions.stream().map(ModrinthClient.Version::id).toList());
        assertEquals("GET /project/P/version?loaders=[\"fabric\"]&game_versions=[\"26.3\"]",
            URLDecoder.decode(http.requests.getFirst(), StandardCharsets.UTF_8));
        assertEquals(List.of(), new ModrinthClient(new FakeHttp((r, b) -> new Http.Response(404, ""))).projectVersions("x", null, null).join());
    }

    @Test
    void unusableAnswersFailWithAReason() {
        final ModrinthException limited = failure(new FakeHttp((r, b) -> new Http.Response(429, "")));
        assertTrue(limited.getMessage().contains("429"), limited.getMessage());
        assertTrue(failure(new FakeHttp((r, b) -> new Http.Response(500, "oops"))).getMessage().contains("HTTP 500"));
        assertTrue(failure(new FakeHttp((r, b) -> new Http.Response(200, "<html>"))).getMessage().contains("isn't JSON"));
        assertTrue(failure(new FakeHttp((r, b) -> new Http.Response(200, "[]"))).getMessage().contains("unexpected answer"));
        final FakeHttp down = new FakeHttp((r, b) -> new Http.Response(200, "{}"));
        down.down(true);
        assertTrue(failure(down).getMessage().contains("can't be reached"));
    }

    private static ModrinthException failure(final FakeHttp http) {
        final CompletionException e = assertThrows(CompletionException.class,
            () -> new ModrinthClient(http).versionsFromHashes(List.of(HASH)).join());
        Throwable cause = e;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return assertInstanceOf(ModrinthException.class, cause);
    }

    @Test
    void missingFieldsGetEmptyDefaults() {
        final FakeHttp http = new FakeHttp((r, b) -> new Http.Response(200, "{\"" + HASH + "\":{\"id\":\"v\",\"project_id\":\"p\"}}"));
        final ModrinthClient.Version v = new ModrinthClient(http).versionsFromHashes(List.of(HASH)).join().get(HASH);
        assertEquals(0, v.published());
        assertEquals(List.of(), v.files());
        assertEquals(null, v.primaryFile());
    }

    @Test
    void theUserAgentNamesThePluginAndContact() {
        assertEquals("DrHadrian/oModControl/1.0.0 (admin@example.org)", HttpsModrinth.userAgent("1.0.0", "admin@example.org"));
        assertEquals("DrHadrian/oModControl/1.0.0", HttpsModrinth.userAgent("1.0.0", " "));
        assertEquals("DrHadrian/oModControl/1.0.0 (ab)", HttpsModrinth.userAgent("1.0.0", "a\nb"), "no line breaks in a header");
    }
}
