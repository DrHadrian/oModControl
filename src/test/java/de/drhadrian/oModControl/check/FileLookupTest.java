package de.drhadrian.oModControl.check;

import de.drhadrian.oModControl.modrinth.FakeHttp;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.modrinth.ModrinthClient;
import de.drhadrian.oModControl.modrinth.ModrinthClientTestJson;
import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.storage.FileRecord;
import de.drhadrian.oModControl.storage.ProjectRecord;
import de.drhadrian.oModControl.support.RecordingLogger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The file cache: asked once per file, saved, re-asked when stale, and harmless when Modrinth is down. */
class FileLookupTest {

    private static final String KNOWN = "1".repeat(128);
    private static final String UNKNOWN = "2".repeat(128);

    private final List<FileRecord> savedFiles = new ArrayList<>();
    private final List<ProjectRecord> savedProjects = new ArrayList<>();
    private final RecordingLogger log = new RecordingLogger();
    private long now = 1_000_000;

    private final FakeHttp http = new FakeHttp((request, body) -> {
        if (request.equals("POST /version_files")) {
            return new Http.Response(200, body.contains(KNOWN)
                ? "{\"" + KNOWN + "\":" + ModrinthClientTestJson.version("ver1", "AANobbMI", "0.7.2", KNOWN) + "}" : "{}");
        }
        return new Http.Response(200, "[{\"id\":\"AANobbMI\",\"slug\":\"sodium\",\"title\":\"Sodium\",\"project_type\":\"mod\"}]");
    });

    private final FileLookup lookup = new FileLookup(new ModrinthClient(this.http), new FileLookup.Sink() {
        @Override
        public void files(final List<FileRecord> records) {
            FileLookupTest.this.savedFiles.addAll(records);
        }

        @Override
        public void projects(final List<ProjectRecord> records) {
            FileLookupTest.this.savedProjects.addAll(records);
        }
    }, () -> this.now, this.log.logger());

    private static Entry mod(final String id, final String hash) {
        return new Entry(Entry.Kind.MOD, id, "0.7.2", id + ".jar", hash, "");
    }

    @Test
    void unknownFilesAreAskedOnceAndRemembered() {
        final Map<String, FileRecord> found = this.lookup.resolve(List.of(mod("sodium", KNOWN), mod("homemade", UNKNOWN))).join();
        assertTrue(found.get(KNOWN).onModrinth());
        assertEquals("AANobbMI", found.get(KNOWN).project());
        assertEquals("0.7.2", found.get(KNOWN).modVersion(), "the version the player's loader reported");
        assertFalse(found.get(UNKNOWN).onModrinth());
        assertEquals(2, this.savedFiles.size());
        assertEquals("Sodium", this.lookup.names().get("AANobbMI"), "project names are fetched for new projects");
        assertEquals(1, this.savedProjects.size());
        assertEquals(Map.of("sodium@0.7.2", "AANobbMI"), this.lookup.modrinthVersions());

        final int requests = this.http.requests.size();
        this.lookup.resolve(List.of(mod("sodium", KNOWN), mod("homemade", UNKNOWN))).join();
        assertEquals(requests, this.http.requests.size(), "nothing is asked twice");
    }

    @Test
    void filesNotOnModrinthAreAskedAgainWhenStale() {
        this.lookup.resolve(List.of(mod("homemade", UNKNOWN))).join();
        final int requests = this.http.requests.size();
        this.now += FileLookup.RECHECK_MILLIS + 1;
        final Map<String, FileRecord> found = this.lookup.resolve(List.of(mod("homemade", UNKNOWN))).join();
        assertEquals(requests + 1, this.http.requests.size());
        assertFalse(found.get(UNKNOWN).onModrinth());
        assertEquals(this.now, this.lookup.file(UNKNOWN).checked());
    }

    @Test
    void whenModrinthIsDownNothingIsRememberedAndTheFailureIsReported() {
        this.http.down(true);
        final Map<String, FileRecord> found = this.lookup.resolve(List.of(mod("sodium", KNOWN))).join();
        assertEquals(Map.of(), found, "the future never fails");
        assertNull(this.lookup.file(KNOWN));
        assertEquals(this.now, this.lookup.lastFailure());
        assertTrue(this.lookup.lastFailureReason().contains("can't be reached"), this.lookup.lastFailureReason());
        assertEquals(1, this.log.messages(RecordingLogger.Level.WARN).size());
        this.lookup.resolve(List.of(mod("sodium", KNOWN))).join();
        assertEquals(1, this.log.messages(RecordingLogger.Level.WARN).size(), "at most one warning per minute");

        this.http.down(false);
        this.lookup.resolve(List.of(mod("sodium", KNOWN))).join();
        assertTrue(this.lookup.file(KNOWN).onModrinth(), "asked again once Modrinth is back");
        assertEquals(0, this.lookup.lastFailure());
    }

    @Test
    void entriesWithoutFilesAreNotAsked() {
        assertEquals(Map.of(), this.lookup.resolve(List.of(new Entry(Entry.Kind.MOD, "minecraft", "26.3", "", null, ""))).join());
        assertEquals(List.of(), this.http.requests);
    }

    @Test
    void storedKnowledgeIsLoaded() {
        this.lookup.load(List.of(new FileRecord(KNOWN, true, "AANobbMI", "v", "0.7.2", "release", 1, "sodium", "0.7.2", "s.jar", 1)),
            List.of(new ProjectRecord("AANobbMI", "sodium", "Sodium", "mod", 1)));
        assertEquals(1, this.lookup.knownFiles());
        assertEquals("Sodium", this.lookup.names().get("AANobbMI"));
        this.lookup.resolve(List.of(mod("sodium", KNOWN))).join();
        assertEquals(List.of(), this.http.requests, "known from the storage");
    }
}
