package de.drhadrian.oModControl.storage;

import de.drhadrian.oModControl.storage.TestStorage.Variant;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.File;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same table contract against every backend: YAML, SQLite, MariaDB and MySQL. */
class StorageContractTest {

    @TempDir
    File folder;

    private final String prefix = TestStorage.uniquePrefix();

    private StorageBackend open(final Variant variant) {
        return TestStorage.open(variant, this.folder, this.prefix);
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void savedRecordsComeBackUnchanged(final Variant variant) {
        final StateRecord odd = new StateRecord("rules.version", "Wert mit ä, 'Anführung' und \"Zeichen\"\nzweite Zeile");
        final StateRecord number = new StateRecord("target.version", "26.3");
        final StateRecord digits = new StateRecord("digits", "12345");
        try (StorageBackend backend = this.open(variant)) {
            final Table<StateRecord> table = backend.table(RecordType.STATE);
            table.putAll(List.of(odd, number, digits)).join();
            assertEquals(Optional.of(odd), table.find("rules.version").join());
            assertEquals(Optional.of(digits), table.find("digits").join(), "text that looks like a number stays text");
            assertEquals(3, table.count().join());
        }
        try (StorageBackend backend = this.open(variant)) {
            final Table<StateRecord> table = backend.table(RecordType.STATE);
            assertEquals(List.of(digits, odd, number).stream().sorted((a, b) -> a.name().compareTo(b.name())).toList(), table.all().join(),
                "everything is still there after reopening, ordered by key");
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void putReplacesTheRecordWithTheSameKey(final Variant variant) {
        try (StorageBackend backend = this.open(variant)) {
            final Table<StateRecord> table = backend.table(RecordType.STATE);
            table.put(new StateRecord("a", "1")).join();
            table.put(new StateRecord("a", "2")).join();
            assertEquals(List.of(new StateRecord("a", "2")), table.all().join());
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void keysAreCaseSensitive(final Variant variant) {
        // Modrinth ids differ only by case (AANobbMI and aanobbmi are different projects).
        try (StorageBackend backend = this.open(variant)) {
            final Table<StateRecord> table = backend.table(RecordType.STATE);
            table.putAll(List.of(new StateRecord("AANobbMI", "upper"), new StateRecord("aanobbmi", "lower"))).join();
            assertEquals(2, table.count().join());
            assertEquals("upper", table.find("AANobbMI").join().orElseThrow().value());
            assertEquals("lower", table.find("aanobbmi").join().orElseThrow().value());
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void findWhereAndRemove(final Variant variant) {
        try (StorageBackend backend = this.open(variant)) {
            final Table<StateRecord> table = backend.table(RecordType.STATE);
            table.putAll(List.of(new StateRecord("a", "same"), new StateRecord("b", "same"), new StateRecord("c", "other"))).join();
            assertEquals(List.of(new StateRecord("a", "same"), new StateRecord("b", "same")), table.where("value", "same").join());
            assertEquals(Optional.empty(), table.find("missing").join());
            assertEquals(1, table.remove("a").join());
            assertEquals(0, table.remove("a").join(), "already gone");
            assertEquals(1, table.removeWhere("value", "same").join());
            assertEquals(List.of(new StateRecord("c", "other")), table.all().join());
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void aMissingStorageReadsAsEmptyWhenOpenedReadOnly(final Variant variant) {
        try (StorageBackend backend = TestStorage.create(variant, new File(this.folder, "never-created"), TestStorage.uniquePrefix(), true)) {
            backend.open().join();
            assertEquals(0, backend.table(RecordType.STATE).count().join());
            assertTrue(backend.isEmpty().join());
            final CompletionException e = assertThrows(CompletionException.class,
                () -> backend.table(RecordType.STATE).put(new StateRecord("a", "b")).join());
            assertInstanceOf(StorageException.class, e.getCause(), "read-only backends never write");
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void pingAndFlushAnswer(final Variant variant) {
        try (StorageBackend backend = this.open(variant)) {
            assertTrue(backend.ping().join().toMillis() >= 0);
            backend.flush().join();
            assertEquals(1, backend.formatVersion());
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void everyTypeKeepsEveryFieldIncludingEmptyOnes(final Variant variant) {
        final java.util.List<Object> records = SampleData.all(3);
        try (StorageBackend backend = this.open(variant)) {
            SampleData.putAll(backend, records);
        }
        try (StorageBackend backend = this.open(variant)) {
            for (final RecordType<?> type : RecordType.ALL) {
                this.assertStored(backend, type, records);
            }
        }
    }

    private <R> void assertStored(final StorageBackend backend, final RecordType<R> type, final java.util.List<Object> records) {
        final java.util.List<R> stored = backend.table(type).all().join();
        final java.util.List<Object> expected = records.stream().filter(r -> SampleData.typeOf(r) == type).toList();
        assertEquals(expected.size(), stored.size(), type.name());
        for (final Object record : expected) {
            @SuppressWarnings("unchecked") final R typed = (R) record;
            assertEquals(Optional.of(typed), backend.table(type).find(type.keyOf(typed)).join(), type + " " + type.key(typed));
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void newestFirstAndOldOnesRemoved(final Variant variant) {
        final java.util.UUID player = java.util.UUID.randomUUID();
        try (StorageBackend backend = this.open(variant)) {
            final Table<SightingRecord> table = backend.table(RecordType.SIGHTINGS);
            final java.util.List<SightingRecord> all = new java.util.ArrayList<>();
            for (int i = 0; i < 5; i++) {
                all.add(new SightingRecord("mod:m" + i, player, "Steve", "mod", "m" + i, "1", "", 0, 100L * i));
            }
            table.putAll(all).join();
            assertEquals(java.util.List.of(all.get(4), all.get(3)), table.newest("last_seen", 0, 2).join());
            assertEquals(java.util.List.of(all.get(2)), table.newest("last_seen", 2, 1).join());
            assertEquals(5, table.where("player", player).join().size());
            assertEquals(5, table.where("player", player.toString()).join().size(), "UUIDs may be given as text");
            assertEquals(2, table.removeOlderThan("last_seen", 200).join());
            assertEquals(java.util.List.of(all.get(2), all.get(3), all.get(4)), table.all().join());
        }
    }

    @ParameterizedTest
    @EnumSource(Variant.class)
    void booleansAndNumbersAreFoundByValue(final Variant variant) {
        try (StorageBackend backend = this.open(variant)) {
            SampleData.putAll(backend, SampleData.all(4));
            assertEquals(2, backend.table(RecordType.FILES).where("on_modrinth", true).join().size());
            assertEquals(2, backend.table(RecordType.FILES).where("on_modrinth", false).join().size());
            assertEquals(4, backend.table(RecordType.REPORTS).where("rule_version", 3L).join().size());
        }
    }
}
