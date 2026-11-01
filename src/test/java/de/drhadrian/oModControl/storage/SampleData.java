package de.drhadrian.oModControl.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Records of every stored type with every field set, odd characters, and empty optional fields. */
final class SampleData {

    static final String HASH_A = "a".repeat(128);
    static final String HASH_B = "0123456789abcdef".repeat(8);

    private SampleData() {
    }

    /** {@code count} records of each type (at least one of each with empty optional fields). */
    static List<Object> all(final int count) {
        final List<Object> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.addAll(one(i));
        }
        return out;
    }

    static List<Object> one(final int i) {
        final UUID player = new UUID(42, i);
        final String hash = String.format("%0128x", i + 1);
        final boolean odd = i % 2 == 1;
        return List.of(
            new StateRecord("test.value-" + i, "Wert ä'\"\n" + i),
            new RuleRecord("project:AANobb" + i, "Sodium \"Ümlaut\" " + i, "required", odd ? null : "ver" + i, odd ? 0 : 1_700_000_000_000L + i,
                odd ? 0 : 1_800_000_000_000L, odd ? null : player, odd ? "CONSOLE" : "Stéve", 1_700_000_000_000L + i),
            new RuleRecord("mod:nrc-" + i, "NoRisk part", "blocked", null, 0, 0, null, "#oModControl", i),
            new FileRecord(hash, !odd, odd ? null : "AANobb" + i, odd ? null : "v" + i, odd ? "" : "0.7." + i, odd ? "" : "release",
                odd ? 0 : 1_700_000_000_000L + i, "sodium", "0.7." + i + "+mc26.3", "sodium-" + i + ".jar", 1_700_000_000_000L + i),
            new ProjectRecord("AANobb" + i, "sodium-" + i, "Sodium " + i, "mod", 1_700_000_000_000L + i),
            new SightingRecord("file:" + hash, player, "Stéve_" + i, "mod", "sodium", "0.7." + i, "sodium.jar", 1_000L + i, 2_000L + i),
            new SightingRecord("mod:fabric-api-base", player, "Stéve_" + i, "mod", "fabric-api-base", "0.4", "", 1_000L, 3_000L + i),
            new ReportRecord(player, "Stéve_" + i, 5_000L + i, odd ? "fix" : "ok", 3L, "0.1.0", "mod\tsodium\t0.7\tsodium.jar\t" + hash + "\t\n",
                odd ? "" : "install\tSodium"),
            new HistoryRecord(new UUID(7, i), 9_000L + i, "RULE_SET", odd ? "#oModControl" : "Stéve", odd ? null : player, odd ? "" : "Alex",
                odd ? null : new UUID(8, i), "subject=project:AANobb" + i + " decision=\"required\""),
            new ExemptionRecord(player, "Stéve_" + i, 10_000L + i, odd ? null : new UUID(9, i), odd ? "#oModControl" : "Admin",
                odd ? "" : "lost his \"mods\" folder", 9_000L + i),
            new PlayerRecord(player, "Stéve_" + i, 11_000L + i),
            new PackFileRecord("AANobb" + i, "Sodium " + i, odd ? "resourcepacks" : "mods", "ver" + i, "0.7." + i, "sodium mc26.3-" + i + ".jar",
                "https://cdn.modrinth.com/data/AANobb" + i + "/versions/ver" + i + "/sodium.jar", String.format("%040x", i + 1), hash,
                12_345L + i, odd ? "optional" : "required", odd, 1_700_000_000_000L + i),
            new PackSnapshotRecord("1.0." + i, 13_000L + i, "[{\"project\":\"AANobb" + i + "\"}]"));
    }

    /** Puts every record into its table. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void putAll(final StorageBackend backend, final List<Object> records) {
        for (final RecordType<?> type : RecordType.ALL) {
            final List matching = records.stream().filter(r -> typeOf(r) == type).toList();
            if (!matching.isEmpty()) {
                ((Table) backend.table(type)).putAll(matching).join();
            }
        }
    }

    static RecordType<?> typeOf(final Object record) {
        return switch (record) {
            case StateRecord r -> RecordType.STATE;
            case RuleRecord r -> RecordType.RULES;
            case FileRecord r -> RecordType.FILES;
            case ProjectRecord r -> RecordType.PROJECTS;
            case SightingRecord r -> RecordType.SIGHTINGS;
            case ReportRecord r -> RecordType.REPORTS;
            case HistoryRecord r -> RecordType.HISTORY;
            case ExemptionRecord r -> RecordType.EXEMPTIONS;
            case PlayerRecord r -> RecordType.PLAYERS;
            case PackFileRecord r -> RecordType.PACK;
            case PackSnapshotRecord r -> RecordType.PACK_SNAPSHOTS;
            default -> throw new IllegalArgumentException(record.getClass().getName());
        };
    }
}
