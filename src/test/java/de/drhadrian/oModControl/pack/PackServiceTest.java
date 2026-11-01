package de.drhadrian.oModControl.pack;

import de.drhadrian.oModControl.check.Decision;
import de.drhadrian.oModControl.log.Actor;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.PackFileRecord;
import de.drhadrian.oModControl.storage.PackSnapshotRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.support.PluginTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.FileInputStream;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The modpack following the rules, its versions, snapshots, rollback, pins and the built file. */
class PackServiceTest extends PluginTestBase {

    /** A version as Modrinth answers it, with both hashes. */
    static String version(final String id, final String project, final String number, final String type, final String date, final int n) {
        return """
            {"id":"%s","project_id":"%s","version_number":"%s","version_type":"%s","date_published":"%s","game_versions":["26.3"],
             "loaders":["fabric"],"files":[{"url":"https://cdn.modrinth.com/data/%s/versions/%s/%s-%s.jar","filename":"%s-%s.jar",
             "primary":true,"size":%d,"hashes":{"sha1":"%s","sha512":"%s"}}]}
            """.formatted(id, project, number, type, date, project, id, project, number, project, number, 1000 + n,
            String.format("%040x", n), String.format("%0128x", n));
    }

    @BeforeEach
    void modrinth() {
        this.plugin.http().answer((request, body) -> {
            if (request.startsWith("GET /project/") && request.contains("/version")) {
                final String project = request.substring("GET /project/".length(), request.indexOf("/version"));
                return new Http.Response(200, "[" + version(project + "-new", project, "2.0", "release", "2026-10-01T00:00:00Z", project.hashCode() & 0xffff)
                    + "," + version(project + "-old", project, "1.0", "release", "2026-01-01T00:00:00Z", 7) + "]");
            }
            if (request.startsWith("GET /project/")) {
                final String project = request.substring("GET /project/".length());
                final String type = project.startsWith("RP") ? "resourcepack" : "mod";
                return new Http.Response(200, "{\"id\":\"" + (project.equals("omodcontrol") ? "CompanionID" : project) + "\",\"slug\":\""
                    + project.toLowerCase() + "\",\"title\":\"Title " + project + "\",\"project_type\":\"" + type + "\"}");
            }
            return new Http.Response(200, request.startsWith("POST") ? "{}" : "[]");
        });
    }

    private PackService packs() {
        return this.plugin.packs();
    }

    private void tickUntil(final BooleanSupplier done, final String what) {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
            this.server.getScheduler().performOneTick();
        }
        assertTrue(done.getAsBoolean(), what);
        this.settle();
    }

    private void rule(final String project, final Decision decision) {
        this.plugin.ruleService().set(Actor.PLUGIN, "project:" + project, "Rule " + project, decision);
    }

    @Test
    void versionsCountUp() {
        assertEquals("1.0.0", PackService.next(""));
        assertEquals("1.0.1", PackService.next("1.0.0"));
        assertEquals("1.0.10", PackService.next("1.0.9"));
        assertEquals("abc.1", PackService.next("abc"));
    }

    @Test
    void requiredAndRecommendedProjectsAreAddedAtTheirNewestVersion() {
        this.rule("ModA", Decision.REQUIRED);
        this.rule("ModB", Decision.RECOMMENDED);
        this.rule("ModC", Decision.ALLOWED);
        this.rule("RPack", Decision.RECOMMENDED);
        this.tickUntil(() -> this.packs().files().size() == 3, "three files in the pack");
        final PackFileRecord a = this.packs().files().get("ModA");
        assertEquals("ModA-new", a.version(), "the newest release");
        assertEquals("2.0", a.versionNumber());
        assertEquals("required", a.client());
        assertEquals("mods", a.folder());
        assertEquals("Title ModA", a.name());
        assertEquals("optional", this.packs().files().get("ModB").client());
        assertEquals("resourcepacks", this.packs().files().get("RPack").folder());
        assertNull(this.packs().files().get("ModC"), "allowed mods stay out");
        assertTrue(this.packs().version().startsWith("1.0."), this.packs().version());
        assertEquals(this.packs().files().values().stream().toList().size(),
            this.plugin.storage().table(RecordType.PACK).count().join().intValue(), "saved");
        assertEquals(this.packs().version(), this.plugin.storage().table(RecordType.STATE).find(PackService.VERSION_STATE).join().orElseThrow()
            .value());
        assertEquals("ModA-new", this.plugin.checks().installs().all().get("ModA").version(), "players are offered the pack's version");
    }

    @Test
    void removingTheRuleRemovesTheFileAndRollbackBringsItBack() {
        this.rule("ModA", Decision.REQUIRED);
        this.tickUntil(() -> this.packs().files().containsKey("ModA"), "added");
        final String withA = this.packs().version();
        this.plugin.ruleService().remove(Actor.PLUGIN, "project:ModA");
        this.tickUntil(() -> this.packs().files().isEmpty(), "removed with its rule");
        final String without = this.packs().version();
        assertEquals(PackService.next(withA), without);
        final PackSnapshotRecord snapshot = this.packs().lastSnapshot().join().orElseThrow();
        assertEquals(withA, snapshot.packVersion());
        assertTrue(PackService.decode(snapshot.files()).containsKey("ModA"));

        assertNotNull(this.packs().rollback(Actor.PLUGIN, snapshot));
        assertTrue(this.packs().files().containsKey("ModA"), "the old contents are back");
        assertEquals(PackService.next(without), this.packs().version(), "as a new version, so launchers update");
        this.settle();
        assertTrue(this.packs().lastSnapshot().join().map(s -> !s.packVersion().equals(withA)).orElse(true), "the snapshot is used up");
        final List<String> actions = this.plugin.storage().table(RecordType.HISTORY).all().join().stream().map(HistoryRecord::action).toList();
        assertTrue(actions.contains("PACK_SYNCED") && actions.contains("PACK_ROLLED_BACK"), actions.toString());
    }

    @Test
    void changingRequiredToRecommendedFollowsWithoutANewDownload() {
        this.rule("ModA", Decision.REQUIRED);
        this.tickUntil(() -> this.packs().files().containsKey("ModA"), "added");
        this.rule("ModA", Decision.RECOMMENDED);
        this.tickUntil(() -> this.packs().files().get("ModA").client().equals("optional"), "now optional");
        assertEquals("ModA-new", this.packs().files().get("ModA").version());
    }

    @Test
    void pinningChangesNoVersion() {
        this.rule("ModA", Decision.REQUIRED);
        this.tickUntil(() -> this.packs().files().containsKey("ModA"), "added");
        final String version = this.packs().version();
        assertTrue(this.packs().pin(Actor.PLUGIN, "ModA", true).pinned());
        assertEquals(version, this.packs().version());
        assertTrue(this.packs().files().get("ModA").pinned());
        assertNull(this.packs().pin(Actor.PLUGIN, "NotInPack", true));
    }

    @Test
    void theClientModIsAddedAsRequired() throws Exception {
        this.plugin.configFile().set("pack.companion-project", "omodcontrol");
        this.plugin.reload();
        this.tickUntil(() -> this.packs().files().containsKey("CompanionID"), "the client mod is in the pack");
        assertEquals("required", this.packs().files().get("CompanionID").client());
        this.plugin.configFile().set("pack.companion-project", "");
        this.plugin.reload();
        this.tickUntil(() -> this.packs().files().isEmpty(), "and leaves it again");
    }

    @Test
    void theBuiltFileIsAModrinthPack() throws Exception {
        this.plugin.configFile().set("pack.fabric-loader", "0.17.2");
        this.plugin.configFile().set("pack.name", "Our SMP");
        this.plugin.reload();
        this.rule("ModA", Decision.REQUIRED);
        this.tickUntil(() -> this.packs().files().containsKey("ModA"), "added");
        final PackCommands commands = field(field(this.plugin, "command", de.drhadrian.oModControl.command.ModsCommand.class), "pack",
            PackCommands.class);
        // MockBukkit starts async tasks on the next tick.
        final java.util.concurrent.CompletableFuture<File> writing = commands.write();
        this.tickUntil(writing::isDone, "written");
        final File written = writing.join();
        assertEquals("our-smp-" + this.packs().version() + ".mrpack", written.getName());
        try (FileInputStream in = new FileInputStream(written)) {
            final Mrpack.Read read = Mrpack.read(in);
            assertEquals("0.17.2", read.header().fabricLoader());
            assertEquals("26.3", read.header().minecraft());
            assertEquals(List.of("mods/ModA-2.0.jar"), read.files().stream().map(Mrpack.IndexFile::path).toList());
        }
    }

    @Test
    void buildingNeedsTheLoaderVersion() {
        this.rule("ModA", Decision.REQUIRED);
        this.tickUntil(() -> this.packs().files().containsKey("ModA"), "added");
        final PackCommands commands = field(field(this.plugin, "command", de.drhadrian.oModControl.command.ModsCommand.class), "pack",
            PackCommands.class);
        final Exception e = org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> commands.write().join());
        assertTrue(String.valueOf(e.getCause()).contains("pack.fabric-loader"), String.valueOf(e.getCause()));
    }

    @Test
    void snapshotsSurviveBeingStored() {
        final PackFileRecord file = MrpackTest.file("A", "mods", "a.jar", "https://cdn.modrinth.com/a.jar", "required");
        assertEquals(Map.of("A", file), PackService.decode(PackService.encode(List.of(file))));
        assertFalse(PackService.decode("[]").containsKey("A"));
    }
}
