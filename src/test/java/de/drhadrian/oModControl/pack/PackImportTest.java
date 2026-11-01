package de.drhadrian.oModControl.pack;

import de.drhadrian.oModControl.check.Decision;
import de.drhadrian.oModControl.check.RuleSet;
import de.drhadrian.oModControl.command.ModsCommand;
import de.drhadrian.oModControl.log.Actor;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.PackFileRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.support.PluginTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Importing a Modrinth modpack: exact versions, rules, and what is left out. */
class PackImportTest extends PluginTestBase {

    private static String hash(final int n) {
        return String.format("%0128x", n);
    }

    @BeforeEach
    void modrinth() {
        this.plugin.http().answer((request, body) -> {
            if (request.equals("POST /version_files")) {
                final StringBuilder out = new StringBuilder("{");
                if (body.contains(hash(0x101))) {
                    out.append('"').append(hash(0x101)).append("\":")
                        .append(PackServiceTest.version("ModA-old", "ModA", "1.0", "release", "2026-01-01T00:00:00Z", 0x101));
                }
                if (body.contains(hash(0x102))) {
                    out.append(out.length() > 1 ? "," : "").append('"').append(hash(0x102)).append("\":")
                        .append(PackServiceTest.version("ModB-old", "ModB", "1.0", "release", "2026-01-01T00:00:00Z", 0x102));
                }
                return new Http.Response(200, out.append('}').toString());
            }
            if (request.startsWith("GET /project/") && request.contains("/version")) {
                final String project = request.substring("GET /project/".length(), request.indexOf("/version"));
                return new Http.Response(200, "[" + PackServiceTest.version(project + "-new", project, "2.0", "release", "2026-10-01T00:00:00Z", 0x900)
                    + "]");
            }
            if (request.startsWith("GET /project/")) {
                final String project = request.substring("GET /project/".length());
                return new Http.Response(200, "{\"id\":\"" + project + "\",\"slug\":\"" + project.toLowerCase() + "\",\"title\":\"Title " + project
                    + "\",\"project_type\":\"mod\"}");
            }
            return new Http.Response(200, request.startsWith("POST") ? "{}" : "[]");
        });
    }

    private static String entry(final String path, final int n, final String client) {
        return """
            {"path":"%s","hashes":{"sha1":"%s","sha512":"%s"},"env":{"client":"%s","server":"optional"},
             "downloads":["https://cdn.modrinth.com/data/x/%s"],"fileSize":10}
            """.formatted(path, String.format("%040x", n), hash(n), client, path);
    }

    private File pack(final String name) throws Exception {
        final String index = """
            {"formatVersion":1,"game":"minecraft","versionId":"3.1","name":"Their Pack",
             "dependencies":{"minecraft":"26.3","fabric-loader":"0.17.2"},"files":[%s,%s,%s,%s]}
            """.formatted(entry("mods/a.jar", 0x101, "required"), entry("mods/b.jar", 0x102, "optional"),
            entry("mods/unknown.jar", 0x103, "required"), entry("mods/server.jar", 0x104, "unsupported"));
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(Mrpack.INDEX));
            zip.write(index.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("overrides/config/a.toml"));
            zip.write("x=1".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        final File folder = new File(this.plugin.getDataFolder(), "import");
        Files.createDirectories(folder.toPath());
        final File file = new File(folder, name);
        Files.write(file.toPath(), bytes.toByteArray());
        return file;
    }

    private PackCommands commands() {
        return field(field(this.plugin, "command", ModsCommand.class), "pack", PackCommands.class);
    }

    private void tickUntil(final BooleanSupplier done, final String what) {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
            this.server.getScheduler().performOneTick();
        }
        assertTrue(done.getAsBoolean(), what);
        this.settle();
    }

    @Test
    void importsExactVersionsAndRules() throws Exception {
        final File file = this.pack("their-pack.mrpack");
        assertEquals(List.of("their-pack.mrpack"), this.commands().importable());
        final CompletableFuture<PackImport.Result> running = field(this.commands(), "importer", PackImport.class).run(Actor.PLUGIN, file);
        this.tickUntil(running::isDone, "imported");
        final PackImport.Result result = running.join();
        assertEquals(1, result.required());
        assertEquals(1, result.recommended());
        assertEquals(1, result.notOnModrinth());
        assertEquals(1, result.serverOnly());
        assertEquals(1, result.overrides());
        assertEquals("26.3", result.packGame());
        assertEquals("0.17.2", result.packLoader());

        // Let the sync that follows the rule changes run; it must keep the imported versions.
        for (int i = 0; i < 20; i++) {
            this.server.getScheduler().performOneTick();
        }
        this.settle();
        final PackFileRecord a = this.plugin.packs().files().get("ModA");
        assertEquals("ModA-old", a.version(), "exactly the pack's version, not the newest");
        assertEquals(PackFileRecord.REQUIRED, a.client());
        assertEquals("ModA-1.0.jar", a.fileName(), "the name Modrinth gives the file");
        assertEquals(PackFileRecord.OPTIONAL, this.plugin.packs().files().get("ModB").client());
        assertEquals(2, this.plugin.packs().files().size());
        final RuleSet rules = this.plugin.checks().rules();
        assertEquals(Decision.REQUIRED, RuleSet.decision(rules.project("ModA")));
        assertEquals(Decision.RECOMMENDED, RuleSet.decision(rules.project("ModB")));
        assertEquals(2, rules.size());
        final List<String> actions = this.plugin.storage().table(RecordType.HISTORY).all().join().stream().map(HistoryRecord::action).toList();
        assertTrue(actions.contains("PACK_IMPORTED") && actions.contains("PACK_IMPORT_FILE"), actions.toString());
        assertEquals(2, actions.stream().filter("RULE_SET"::equals).count(), actions.toString());
    }

    @Test
    void importingAgainChangesNothing() throws Exception {
        final File file = this.pack("their-pack.mrpack");
        final PackImport importer = field(this.commands(), "importer", PackImport.class);
        final CompletableFuture<PackImport.Result> first = importer.run(Actor.PLUGIN, file);
        this.tickUntil(first::isDone, "imported");
        for (int i = 0; i < 20; i++) {
            this.server.getScheduler().performOneTick();
        }
        this.settle();
        final String version = this.plugin.packs().version();
        final long rules = this.plugin.checks().rules().version();
        final CompletableFuture<PackImport.Result> second = importer.run(Actor.PLUGIN, file);
        this.tickUntil(second::isDone, "imported again");
        assertEquals(version, this.plugin.packs().version(), "no new pack version");
        assertEquals(rules, this.plugin.checks().rules().version(), "no rule change");
    }

    @Test
    void aFileThatIsntAPackIsRefused() throws Exception {
        final File folder = new File(this.plugin.getDataFolder(), "import");
        Files.createDirectories(folder.toPath());
        final File file = new File(folder, "broken.mrpack");
        Files.writeString(file.toPath(), "not a zip");
        final CompletableFuture<PackImport.Result> running = field(this.commands(), "importer", PackImport.class).run(Actor.PLUGIN, file);
        this.tickUntil(running::isDone, "done");
        assertTrue(running.isCompletedExceptionally());
        final Throwable cause = PackCommands.cause(org.junit.jupiter.api.Assertions.assertThrows(Exception.class, running::join));
        assertTrue(cause instanceof Mrpack.PackException, String.valueOf(cause));
        assertNull(this.plugin.packs().files().get("ModA"));
        assertEquals(0, this.plugin.checks().rules().size());
    }

    @Test
    void namesOutsideThePatternAreNotOffered() throws Exception {
        this.pack("ok.mrpack");
        final File folder = new File(this.plugin.getDataFolder(), "import");
        Files.writeString(new File(folder, "with space.mrpack").toPath(), "x");
        Files.writeString(new File(folder, "notes.txt").toPath(), "x");
        assertEquals(List.of("ok.mrpack"), this.commands().importable());
        assertEquals(0, this.commands().importPack(this.server.getConsoleSender(), "../config.yml"));
        assertEquals(0, this.commands().importPack(this.server.getConsoleSender(), "missing.mrpack"));
    }
}
