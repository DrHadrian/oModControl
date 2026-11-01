package de.drhadrian.oModControl.check;

import de.drhadrian.oModControl.storage.FileRecord;
import de.drhadrian.oModControl.storage.RuleRecord;
import de.drhadrian.oModControl.storage.SightingRecord;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which sightings end up in the approval queue, under which subject, and in which order. */
class QueueTest {

    private final List<SightingRecord> sightings = new ArrayList<>();
    private final Map<String, FileRecord> files = new HashMap<>();
    private final List<RuleRecord> rules = new ArrayList<>();
    private final Map<String, String> modrinthVersions = new HashMap<>();

    private static String hash(final int n) {
        return String.format("%0128x", n);
    }

    private void seen(final UUID player, final int file, final String modId, final String version, final String kind, final long at) {
        this.sightings.add(new SightingRecord("file:" + hash(file), player, "P", kind, modId, version, modId + ".jar", at, at));
    }

    private void onModrinth(final int file, final String project, final String modId) {
        this.files.put(hash(file), new FileRecord(hash(file), true, project, "v", "1", "release", 1, modId, "1", modId + ".jar", 1));
    }

    private void notOnModrinth(final int file, final String modId) {
        this.files.put(hash(file), new FileRecord(hash(file), false, null, null, "", "", 0, modId, "1", modId + ".jar", 1));
    }

    private List<Queue.Item> build() {
        return Queue.build(this.sightings, RuleSet.of(1, this.rules), this.files::get, Map.of("AANobbMI", "Sodium"), this.modrinthVersions);
    }

    @Test
    void modrinthFilesCountAsTheirProjectAcrossVersions() {
        final UUID a = UUID.randomUUID();
        final UUID b = UUID.randomUUID();
        this.onModrinth(1, "AANobbMI", "sodium");
        this.onModrinth(2, "AANobbMI", "sodium");
        this.seen(a, 1, "sodium", "0.7.1", "mod", 10);
        this.seen(b, 2, "sodium", "0.7.2", "mod", 20);
        this.seen(a, 2, "sodium", "0.7.2", "mod", 30);
        final List<Queue.Item> queue = this.build();
        assertEquals(1, queue.size());
        final Queue.Item item = queue.getFirst();
        assertEquals("project:AANobbMI", item.subject());
        assertEquals("Sodium", item.name());
        assertEquals(2, item.players(), "distinct players");
        assertEquals(30, item.lastSeen());
        assertEquals("0.7.2", item.version(), "the newest sighting's version");
    }

    @Test
    void decidedThingsAreLeftOut() {
        final UUID p = UUID.randomUUID();
        this.onModrinth(1, "AANobbMI", "sodium");
        this.notOnModrinth(2, "homemade");
        this.notOnModrinth(3, "nrc-core");
        this.seen(p, 1, "sodium", "1", "mod", 1);
        this.seen(p, 2, "homemade", "1", "mod", 1);
        this.seen(p, 3, "nrc-core", "1", "mod", 1);
        this.sightings.add(new SightingRecord("mod:loose", p, "P", "mod", "loose", "1", "", 1, 1));
        assertEquals(4, this.build().size());
        this.rules.add(new RuleRecord("project:AANobbMI", "Sodium", "allowed", null, 0, 0, null, "x", 1));
        this.rules.add(new RuleRecord("file:" + hash(2), "homemade", "blocked", null, 0, 0, null, "x", 1));
        this.rules.add(new RuleRecord("mod:nrc-core", "nrc", "allowed", null, 0, 0, null, "x", 1));
        this.rules.add(new RuleRecord("mod:loose", "loose", "allowed", null, 0, 0, null, "x", 1));
        assertEquals(List.of(), this.build());
    }

    @Test
    void unresolvedFilesAndModifiedCopiesAreLeftOut() {
        final UUID p = UUID.randomUUID();
        this.seen(p, 1, "pending", "1", "mod", 1);
        this.notOnModrinth(2, "sodium");
        this.modrinthVersions.put("sodium@0.7.2", "AANobbMI");
        this.seen(p, 2, "sodium", "0.7.2", "mod", 1);
        assertEquals(List.of(), this.build());
    }

    @Test
    void packsAreQueuedByFileAndMostUsedComesFirst() {
        final UUID a = UUID.randomUUID();
        final UUID b = UUID.randomUUID();
        this.notOnModrinth(1, "");
        this.notOnModrinth(2, "rare");
        this.seen(a, 1, "Faithful.zip", "", "resource_pack", 5);
        this.seen(b, 1, "Faithful.zip", "", "resource_pack", 6);
        this.seen(a, 2, "rare", "1", "mod", 99);
        final List<Queue.Item> queue = this.build();
        assertEquals(List.of("file:" + hash(1), "file:" + hash(2)), queue.stream().map(Queue.Item::subject).toList(), "two players before one");
        assertEquals(Queue.Kind.RESOURCE_PACK, queue.getFirst().kind());
        assertEquals("Faithful.zip.jar", queue.getFirst().name(), "the reported file name");
        assertEquals("resource-pack", queue.getFirst().kind().key());
    }
}
