package de.drhadrian.oModControl.check;

import de.drhadrian.oModControl.modrinth.FakeHttp;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.modrinth.ModrinthClient;
import de.drhadrian.oModControl.storage.ProjectRecord;
import de.drhadrian.oModControl.storage.RuleRecord;
import de.drhadrian.oModControl.support.RecordingLogger;
import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which projects need a download, which version is picked, and what happens when Modrinth fails. */
class InstallsTest {

    private static final String HASH = "3".repeat(128);

    private static ModrinthClient.Version version(final String id, final String type, final long published) {
        return new ModrinthClient.Version(id, "P", "1." + published, type, published, List.of("26.3"), List.of("fabric"),
            List.of(new ModrinthClient.VersionFile("https://cdn.modrinth.com/" + id + ".jar", id + ".jar", HASH, "5".repeat(40), true, 10)));
    }

    private static RuleRecord rule(final String subject, final Decision decision, final long minPublished) {
        return new RuleRecord(subject, "Name", decision.configName(), minPublished > 0 ? "v" : null, minPublished, 0, null, "CONSOLE", 1);
    }

    @Test
    void onlyRequiredRecommendedAndMinimumVersionProjectsNeedDownloads() {
        final RuleSet rules = RuleSet.of(1, List.of(rule("project:A", Decision.REQUIRED, 0), rule("project:B", Decision.RECOMMENDED, 0),
            rule("project:C", Decision.ALLOWED, 5), rule("project:D", Decision.ALLOWED, 0), rule("project:E", Decision.BLOCKED, 5),
            rule("mod:F", Decision.REQUIRED, 0)));
        assertEquals(Set.of("A", "B", "C"), Installs.wanted(rules));
    }

    @Test
    void theNewestReleaseWinsThenBetaThenAlpha() {
        assertEquals("rel", Installs.pick("P", "N", List.of(version("beta", "beta", 3), version("rel", "release", 2),
            version("old", "release", 1))).version());
        assertEquals("beta", Installs.pick("P", "N", List.of(version("alpha", "alpha", 3), version("beta", "beta", 2))).version());
        assertNull(Installs.pick("P", "N", List.of()));
        final ModrinthClient.Version noFile = new ModrinthClient.Version("x", "P", "1", "release", 1, List.of(), List.of(), List.of());
        assertNull(Installs.pick("P", "N", List.of(noFile)));
    }

    @Test
    void packsAreNotFilteredByLoaderAndFailuresKeepTheOldDownload() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200, "[{\"id\":\"v1\",\"project_id\":\"A\",\"version_type\":\"release\","
            + "\"date_published\":\"2026-01-01T00:00:00Z\",\"files\":[{\"url\":\"https://cdn.modrinth.com/a.zip\",\"filename\":\"a.zip\","
            + "\"primary\":true,\"hashes\":{\"sha512\":\"" + HASH + "\"}}]}]"));
        final RecordingLogger log = new RecordingLogger();
        final Installs installs = new Installs(new ModrinthClient(http), log.logger());
        final RuleSet rules = RuleSet.of(1, List.of(rule("project:A", Decision.REQUIRED, 0)));
        installs.refresh(rules, "fabric", "26.3", id -> new ProjectRecord(id, "pack", "Pack", "resourcepack", 1), java.util.Map.of()).join();
        assertEquals("https://cdn.modrinth.com/a.zip", installs.all().get("A").url());
        assertEquals("Pack", installs.all().get("A").name());
        assertTrue(!URLDecoder.decode(http.requests.getFirst(), StandardCharsets.UTF_8).contains("loaders"), http.requests.getFirst());

        http.down(true);
        installs.refresh(rules, "fabric", "26.3", id -> null, java.util.Map.of()).join();
        assertEquals("v1", installs.all().get("A").version(), "kept while Modrinth is down");
        assertTrue(installs.lastProblem().contains("can't be reached"), installs.lastProblem());
    }

    @Test
    void theModpacksVersionIsOfferedWithoutAskingModrinth() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(500, ""));
        final Installs installs = new Installs(new ModrinthClient(http), new RecordingLogger().logger());
        final de.drhadrian.oModControl.storage.PackFileRecord inPack = new de.drhadrian.oModControl.storage.PackFileRecord("A", "Sodium", "mods",
            "packVer", "0.7.1", "sodium.jar", "https://cdn.modrinth.com/s.jar", "6".repeat(40), HASH, 5, "required", true, 1);
        installs.refresh(RuleSet.of(1, List.of(rule("project:A", Decision.REQUIRED, 0))), "fabric", "26.3", id -> null,
            java.util.Map.of("A", inPack)).join();
        assertEquals("packVer", installs.all().get("A").version());
        assertEquals(List.of(), http.requests);
        assertEquals("", installs.lastProblem());
    }

    @Test
    void projectsWithoutAFittingVersionAreReported() {
        final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200, "[]"));
        final Installs installs = new Installs(new ModrinthClient(http), new RecordingLogger().logger());
        installs.refresh(RuleSet.of(1, List.of(rule("project:A", Decision.REQUIRED, 0))), "fabric", "26.3", id -> null, java.util.Map.of()).join();
        assertEquals(0, installs.all().size());
        assertTrue(installs.lastProblem().contains("no version for fabric 26.3"), installs.lastProblem());
    }
}
