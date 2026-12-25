package de.drhadrian.oModControl.storage.yaml;

import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.storage.RuleRecord;
import de.drhadrian.oModControl.storage.StateRecord;
import de.drhadrian.oModControl.storage.StorageBackend;
import de.drhadrian.oModControl.storage.TestStorage;
import de.drhadrian.oModControl.storage.TestStorage.Variant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Importing into YAML (the target of a storage migration): a commit writes every table's file, and
 * when one of those writes fails, every table is back as it was before the import, in memory and on
 * disk, also after the plugin stops.
 */
class YamlImportTest {

    @TempDir
    File folder;

    private final String prefix = TestStorage.uniquePrefix();
    private Path data;

    private static final StateRecord OLD_STATE = new StateRecord("rule.version", "7");
    private static final StateRecord NEW_STATE = new StateRecord("rule.version", "8");
    private static final RuleRecord NEW_RULE = new RuleRecord("project:AANobbMI", "Sodium", "required", null, 0, 0, null, "#oModControl", 1L);

    @BeforeEach
    void setUp() {
        this.data = TestStorage.settings(Variant.YAML, this.folder, this.prefix).yamlFolder().toPath();
    }

    private StorageBackend open() {
        return TestStorage.open(Variant.YAML, this.folder, this.prefix);
    }

    /** Before the import: one state value, and no rules (so rules.yml doesn't exist). */
    private void writeOldData() {
        try (StorageBackend backend = this.open()) {
            backend.table(RecordType.STATE).put(OLD_STATE).join();
            backend.flush().join();
        }
    }

    /**
     * Makes writing files.yml fail: a folder with a file in it can't be replaced by a file. The
     * tables are written in the order of RecordType.ALL (state, rules, files, ...), so state.yml and
     * rules.yml are written before the commit fails.
     */
    private void blockFilesTable() throws IOException {
        Files.createDirectories(this.data.resolve("files.yml"));
        Files.writeString(this.data.resolve("files.yml/blocker.txt"), "x", StandardCharsets.UTF_8);
    }

    private void unblockFilesTable() throws IOException {
        Files.delete(this.data.resolve("files.yml/blocker.txt"));
        Files.delete(this.data.resolve("files.yml"));
    }

    private static void importNewData(final StorageBackend backend) {
        backend.beginImport().join();
        backend.importBatch(RecordType.STATE, List.of(NEW_STATE)).join();
        backend.importBatch(RecordType.RULES, List.of(NEW_RULE)).join();
    }

    private static void assertOldData(final StorageBackend backend) {
        final List<StateRecord> state = backend.table(RecordType.STATE).all().join();
        assertEquals(1, state.size(), "state values: " + state);
        TestStorage.assertSameRecord(RecordType.STATE, OLD_STATE, state.getFirst());
        assertEquals(List.of(), backend.table(RecordType.RULES).all().join(), "no rules, as before the import");
        assertEquals(1L, backend.countAll().join());
    }

    @Test
    void aFailedCommitPutsEveryTableBackInMemoryAndOnDisk() throws Exception {
        this.writeOldData();
        final byte[] stateBefore = Files.readAllBytes(this.data.resolve("state.yml"));
        assertFalse(Files.exists(this.data.resolve("rules.yml")));
        this.blockFilesTable();
        try (StorageBackend backend = this.open()) {
            importNewData(backend);
            assertThrows(CompletionException.class, () -> backend.commitImport().join(), "files.yml can't be written");
            // What StorageMigrator does after a failed commit.
            backend.rollbackImport().join();

            assertOldData(backend);
            assertArrayEquals(stateBefore, Files.readAllBytes(this.data.resolve("state.yml")), "state.yml is the old file again");
            assertFalse(Files.exists(this.data.resolve("rules.yml")), "rules.yml didn't exist before the import");
        }
    }

    @Test
    void stoppingAfterAFailedCommitKeepsTheOldData() throws Exception {
        this.writeOldData();
        this.blockFilesTable();
        try (StorageBackend backend = this.open()) {
            importNewData(backend);
            assertThrows(CompletionException.class, () -> backend.commitImport().join());
            // No rollback: the plugin is stopped right away.
        }
        this.unblockFilesTable();
        try (StorageBackend backend = this.open()) {
            assertOldData(backend);
        }
    }

    @Test
    void stoppingDuringAnImportKeepsTheOldData() {
        this.writeOldData();
        try (StorageBackend backend = this.open()) {
            importNewData(backend);
            // Never committed: closing rolls it back.
        }
        try (StorageBackend backend = this.open()) {
            assertOldData(backend);
        }
    }

    @Test
    void aCommittedImportIsWrittenAndLaterChangesAreSavedAgain() {
        this.writeOldData();
        try (StorageBackend backend = this.open()) {
            importNewData(backend);
            backend.commitImport().join();
            assertEquals(2L, backend.countAll().join());
            // A rollback after the commit changes nothing.
            backend.rollbackImport().join();
            assertEquals(2L, backend.countAll().join());
            // The import is over: changes are written to disk again.
            backend.table(RecordType.STATE).put(new StateRecord("after.import", "yes")).join();
            backend.flush().join();
        }
        try (StorageBackend backend = this.open()) {
            final List<StateRecord> state = backend.table(RecordType.STATE).all().join();
            assertEquals(2, state.size(), "state values: " + state);
            assertTrue(backend.table(RecordType.STATE).find("rule.version").join().map(s -> s.value().equals("8")).orElse(false));
            assertTrue(backend.table(RecordType.STATE).find("after.import").join().isPresent());
            final List<RuleRecord> rules = backend.table(RecordType.RULES).all().join();
            assertEquals(1, rules.size());
            TestStorage.assertSameRecord(RecordType.RULES, NEW_RULE, rules.getFirst());
        }
    }
}
