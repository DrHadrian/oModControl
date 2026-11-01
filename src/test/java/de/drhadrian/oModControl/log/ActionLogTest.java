package de.drhadrian.oModControl.log;

import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.storage.StorageManager;
import de.drhadrian.oModControl.storage.TestStorage;
import de.drhadrian.oModControl.support.RecordingLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Log files and history: what is written, each switch, retention, and failures that never undo the action. */
class ActionLogTest {

    private static final long DAY = 86_400_000L;
    private static final long NOW = 20_000 * DAY + 3_600_000L; // 2024-10-04 01:00 UTC

    @TempDir
    File folder;

    private final RecordingLogger log = new RecordingLogger();
    private StorageManager storage;
    private LogFiles files;
    private long now = NOW;

    @BeforeEach
    void open() {
        this.storage = new StorageManager(this.log.logger());
        this.storage.open(TestStorage.settings(TestStorage.Variant.SQLITE, this.folder, "x_"));
        this.files = new LogFiles(new File(this.folder, "logs"), ZoneOffset.UTC, this.log.logger());
    }

    @AfterEach
    void close() {
        this.files.close();
        this.storage.close();
    }

    private ActionLog actions(final LogSettings settings) {
        return new ActionLog(this.files, this.storage, settings, ZoneOffset.UTC, () -> this.now, this.log.logger());
    }

    private List<String> lines(final long at) throws Exception {
        this.files.flush();
        final File file = this.files.fileFor(at);
        return file.isFile() ? Files.readAllLines(file.toPath(), StandardCharsets.UTF_8) : List.of();
    }

    private List<HistoryRecord> history() {
        this.storage.backend().flush().join();
        return this.storage.table(RecordType.HISTORY).all().join();
    }

    @Test
    void anActionGoesToTodaysFileAndTheHistory() throws Exception {
        final UUID alex = UUID.randomUUID();
        this.actions(LogSettings.DEFAULTS).log("RULE_SET", Actor.PLUGIN, new Actor("Alex", alex), LogLine.details("subject", "mod:x"));
        assertEquals(List.of("2024-10-04T01:00:00Z oModControl RULE_SET actor=#oModControl player=Alex player-uuid=" + alex + " subject=mod:x"),
            this.lines(NOW));
        assertEquals("2024-10-04.log", this.files.fileFor(NOW).getName());
        final HistoryRecord entry = this.history().getFirst();
        assertEquals("RULE_SET", entry.action());
        assertEquals("#oModControl", entry.actorName());
        assertEquals(alex, entry.targetId());
        assertEquals("subject=mod:x", entry.details());
    }

    @Test
    void aNewFileAfterMidnight() throws Exception {
        final ActionLog actions = this.actions(LogSettings.DEFAULTS);
        actions.log("A", Actor.PLUGIN, null, LogLine.details());
        this.now += DAY;
        actions.log("B", Actor.PLUGIN, null, LogLine.details());
        assertEquals(1, this.lines(NOW).size());
        assertEquals(1, this.lines(NOW + DAY).size());
    }

    @Test
    void eachSwitchStopsOnlyItsOwnLog() throws Exception {
        this.actions(new LogSettings(false, true, 0)).log("A", Actor.PLUGIN, null, LogLine.details());
        assertEquals(List.of(), this.lines(NOW));
        assertEquals(1, this.history().size());
        this.actions(new LogSettings(true, false, 0)).log("B", Actor.PLUGIN, null, LogLine.details());
        assertEquals(1, this.lines(NOW).size());
        assertEquals(1, this.history().size());
    }

    @Test
    void keepDaysDeletesExactlyTheOldFilesAndEntries() throws Exception {
        final ActionLog actions = this.actions(new LogSettings(true, true, 2));
        for (int day = 5; day >= 0; day--) {
            this.now = NOW - day * DAY;
            actions.log("DAY_" + day, Actor.PLUGIN, null, LogLine.details());
        }
        this.history();
        this.files.flush(); // log files are written in the background
        final File stranger = new File(this.folder, "logs/notes.txt");
        Files.createDirectories(stranger.toPath().getParent());
        Files.writeString(stranger.toPath(), "mine");
        actions.prune();
        this.files.flush();
        assertEquals(List.of("2024-10-02.log", "2024-10-03.log", "2024-10-04.log"),
            java.util.Arrays.stream(new File(this.folder, "logs").list((d, n) -> n.endsWith(".log"))).sorted().toList());
        assertTrue(stranger.isFile(), "nothing else in logs/ is touched");
        assertEquals(List.of("DAY_0", "DAY_1", "DAY_2"), this.history().stream().sorted((a, b) -> Long.compare(b.at(), a.at()))
            .map(HistoryRecord::action).toList(), "entries older than 2 days (48 hours) are deleted");
    }

    @Test
    void zeroKeepsEverything() throws Exception {
        final ActionLog actions = this.actions(LogSettings.DEFAULTS);
        this.now = NOW - 1000 * DAY;
        actions.log("OLD", Actor.PLUGIN, null, LogLine.details());
        this.now = NOW;
        actions.prune();
        assertEquals(1, this.lines(NOW - 1000 * DAY).size());
        assertEquals(1, this.history().size());
    }

    @Test
    void aWriteFailureIsAWarningOnly() throws Exception {
        Files.writeString(new File(this.folder, "logs").toPath(), "a file where the folder should be");
        this.actions(LogSettings.DEFAULTS).log("A", Actor.PLUGIN, null, LogLine.details());
        this.files.flush();
        assertFalse(this.log.messages(RecordingLogger.Level.WARN).isEmpty());
        assertEquals(1, this.history().size(), "the history still has it");
    }

    @Test
    void whileTheStorageIsLockedOnlyTheFileIsWritten() throws Exception {
        this.storage.lock("test");
        this.actions(LogSettings.DEFAULTS).log("A", Actor.PLUGIN, null, LogLine.details());
        assertEquals(1, this.lines(NOW).size());
    }
}
