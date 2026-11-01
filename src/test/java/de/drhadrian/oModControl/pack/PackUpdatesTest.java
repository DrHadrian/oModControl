package de.drhadrian.oModControl.pack;

import de.drhadrian.oModControl.check.Decision;
import de.drhadrian.oModControl.command.ModsCommand;
import de.drhadrian.oModControl.log.Actor;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.PackSnapshotRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.storage.RuleRecord;
import de.drhadrian.oModControl.support.PluginTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Updating the modpack: what is outdated, strictness, uploads, rollback and another Minecraft version. */
class PackUpdatesTest extends PluginTestBase {

    private final AtomicBoolean newer = new AtomicBoolean();
    private final AtomicInteger uploadStatus = new AtomicInteger(200);

    @BeforeEach
    void modrinth() {
        this.plugin.http().answer((request, body) -> {
            if (request.equals("POST /version")) {
                return new Http.Response(this.uploadStatus.get(), this.uploadStatus.get() == 200
                    ? "{\"id\":\"PackV\",\"project_id\":\"PackProject\",\"version_number\":\"x\",\"files\":[]}"
                    : "{\"error\":\"unauthorized\",\"description\":\"bad token\"}");
            }
            if (request.startsWith("GET /project/") && request.contains("/version")) {
                final String project = request.substring("GET /project/".length(), request.indexOf("/version"));
                if (request.contains("26.4")) {
                    return new Http.Response(200, "[" + PackServiceTest.version(project + "-264", project, "4.0", "release", "2026-10-20T00:00:00Z", 0x264)
                        + "]");
                }
                final String old = PackServiceTest.version(project + "-1", project, "1.0", "release", "2026-01-01T00:00:00Z", 0x1);
                return new Http.Response(200, this.newer.get()
                    ? "[" + PackServiceTest.version(project + "-2", project, "2.0", "release", "2026-10-01T00:00:00Z", 0x2) + "," + old + "]"
                    : "[" + old + "]");
            }
            if (request.startsWith("GET /project/")) {
                final String project = request.substring("GET /project/".length());
                final String type = project.equals("ourpack") ? "modpack" : "mod";
                return new Http.Response(200, "{\"id\":\"" + (project.equals("ourpack") ? "PackProject" : project) + "\",\"slug\":\""
                    + project.toLowerCase() + "\",\"title\":\"Title " + project + "\",\"project_type\":\"" + type + "\"}");
            }
            return new Http.Response(200, request.startsWith("POST") ? "{}" : "[]");
        });
    }

    private PackUpdates updates() {
        final UpdateCommands commands = field(field(this.plugin, "command", ModsCommand.class), "updates", UpdateCommands.class);
        return field(commands, "updates", PackUpdates.class);
    }

    private <T> T await(final CompletableFuture<T> future) {
        this.tickUntil(future::isDone, "done");
        return future.join();
    }

    private @org.jspecify.annotations.Nullable RuleRecord rule() {
        return this.plugin.checks().rules().project("ModA");
    }

    /** ModA at 1.0 in the pack, then Modrinth gets 2.0. */
    private List<PackUpdates.Found> outdated() {
        this.plugin.ruleService().set(Actor.PLUGIN, "project:ModA", "Mod A", Decision.REQUIRED);
        this.tickUntil(() -> this.plugin.packs().files().containsKey("ModA"), "in the pack");
        assertEquals("ModA-1", this.plugin.packs().files().get("ModA").version());
        this.newer.set(true);
        final List<PackUpdates.Found> found = this.await(this.updates().look("26.3"));
        assertEquals(1, found.size());
        assertTrue(found.getFirst().outdated());
        assertEquals("ModA-2", found.getFirst().newest().version());
        return found;
    }

    private void publishing() throws Exception {
        this.plugin.configFile().set("pack.fabric-loader", "0.17.2");
        this.plugin.configFile().set("pack.modrinth.project", "ourpack");
        this.plugin.configFile().set("pack.modrinth.token", "mrp_secret");
        this.plugin.reload();
        this.settle();
    }

    private List<String> actions() {
        return this.plugin.storage().table(RecordType.HISTORY).all().join().stream().map(HistoryRecord::action).toList();
    }

    @Test
    void anUpToDateFileIsntOutdated() {
        this.plugin.ruleService().set(Actor.PLUGIN, "project:ModA", "Mod A", Decision.REQUIRED);
        this.tickUntil(() -> this.plugin.packs().files().containsKey("ModA"), "in the pack");
        final List<PackUpdates.Found> found = this.await(this.updates().look("26.3"));
        assertFalse(found.getFirst().outdated());
    }

    @Test
    void optionalUpdatesSetNoMinimum() {
        final PackUpdates.Applied applied = this.updates().update(Actor.PLUGIN, this.outdated(), PackUpdates.Strictness.OPTIONAL, 0);
        assertNotNull(applied);
        assertEquals("ModA-2", this.plugin.packs().files().get("ModA").version());
        assertEquals(0, applied.minimums());
        assertNull(this.rule().minVersion());
        assertNull(applied.published().join(), "uploading isn't set up");
    }

    @Test
    void updatingRightAwaySetsTheMinimumAtOnceWithoutUploads() {
        final PackUpdates.Applied applied = this.updates().update(Actor.PLUGIN, this.outdated(), PackUpdates.Strictness.NOW, 0);
        assertNotNull(applied);
        assertEquals(1, applied.minimums());
        assertEquals("ModA-2", this.rule().minVersion());
        assertEquals(0, this.rule().graceUntil());
        assertTrue(this.actions().contains("PACK_UPDATED"), this.actions().toString());
    }

    @Test
    void updatingTheSameFoundTwiceChangesNothing() {
        final List<PackUpdates.Found> found = this.outdated();
        this.updates().update(Actor.PLUGIN, found, PackUpdates.Strictness.OPTIONAL, 0);
        final String version = this.plugin.packs().version();
        final PackUpdates.Applied again = this.updates().update(Actor.PLUGIN, found, PackUpdates.Strictness.OPTIONAL, 0);
        assertTrue(again.change().empty());
        assertEquals(version, this.plugin.packs().version());
    }

    @Test
    void withUploadsTheMinimumWaitsForTheUpload() throws Exception {
        this.publishing();
        final List<PackUpdates.Found> found = this.outdated();
        final long before = System.currentTimeMillis();
        final PackUpdates.Applied applied = this.updates().update(Actor.PLUGIN, found, PackUpdates.Strictness.GRACE, 3);
        assertNotNull(applied);
        assertNull(this.rule().minVersion(), "not before the upload");
        assertEquals(this.plugin.packs().version(), this.await(applied.published()));
        this.settle();
        assertEquals("ModA-2", this.rule().minVersion());
        final long grace = this.rule().graceUntil() - before;
        assertTrue(grace >= 3 * PackUpdates.DAY && grace < 3 * PackUpdates.DAY + 60_000, Long.toString(grace));

        final List<String> tokens = this.plugin.http().tokens;
        assertEquals(List.of("mrp_secret"), tokens);
        final List<Http.Part> form = this.plugin.http().forms.getFirst();
        final String data = new String(form.getFirst().body(), StandardCharsets.UTF_8);
        assertTrue(data.contains("\"project_id\":\"PackProject\""), data);
        assertTrue(data.contains("\"version_number\":\"" + this.plugin.packs().version() + "\""), data);
        assertTrue(data.contains("\"game_versions\":[\"26.3\"]"), data);
        assertTrue(data.contains("Mod A") || data.contains("Title ModA"), "the changelog names the update: " + data);
        assertTrue(form.get(1).fileName().endsWith(".mrpack"));
        assertTrue(this.actions().contains("PACK_PUBLISHED"), this.actions().toString());
        final String history = this.plugin.storage().table(RecordType.HISTORY).all().join().toString();
        assertFalse(history.contains("mrp_secret"), "the token is never logged");
        assertEquals(this.plugin.packs().version(), this.await(this.updates().lastPublished()));
    }

    @Test
    void aFailedUploadSetsNoMinimum() throws Exception {
        this.publishing();
        this.uploadStatus.set(401);
        final PackUpdates.Applied applied = this.updates().update(Actor.PLUGIN, this.outdated(), PackUpdates.Strictness.NOW, 0);
        assertNotNull(applied);
        this.tickUntil(applied.published()::isDone, "upload answered");
        assertTrue(applied.published().isCompletedExceptionally());
        this.settle();
        assertNull(this.rule().minVersion(), "players aren't asked for a version they can't get");
        assertTrue(this.actions().contains("PACK_PUBLISH_FAILED"), this.actions().toString());
    }

    @Test
    void rollbackClearsMinimumsNewerThanThePack() {
        this.updates().update(Actor.PLUGIN, this.outdated(), PackUpdates.Strictness.NOW, 0);
        assertEquals("ModA-2", this.rule().minVersion());
        this.settle();
        final PackSnapshotRecord snapshot = this.await(this.plugin.packs().lastSnapshot()).orElseThrow();
        final PackUpdates.RolledBack done = this.updates().rollback(Actor.PLUGIN, snapshot);
        assertNotNull(done);
        assertEquals("ModA-1", this.plugin.packs().files().get("ModA").version());
        assertEquals(1, done.minimumsCleared());
        assertNull(this.rule().minVersion());
    }

    @Test
    void movingToAnotherMinecraftVersion() {
        this.plugin.ruleService().set(Actor.PLUGIN, "project:ModA", "Mod A", Decision.REQUIRED);
        this.tickUntil(() -> this.plugin.packs().files().containsKey("ModA"), "in the pack");
        final List<PackUpdates.Found> found = this.await(this.updates().look("26.4"));
        assertEquals("ModA-264", found.getFirst().newest().version());
        final PackUpdates.Moved moved = this.await(this.updates().moveTo(Actor.PLUGIN, "26.4", found));
        assertTrue(moved.leftOut().isEmpty());
        assertEquals("26.4", this.plugin.checks().settings().gameVersion());
        assertEquals("ModA-264", this.plugin.packs().files().get("ModA").version());
        assertTrue(this.actions().contains("GAME_VERSION_SET"), this.actions().toString());
    }

    @Test
    void theChangelogListsTheChanges() {
        assertEquals("**Updated**\n- A 1.0 → 2.0", PackUpdates.changelog(new PackService.Change("1.0.0", "1.0.1", List.of(), List.of(),
            List.of("A 1.0 -> 2.0"))));
        assertEquals("Rebuilt the pack.", PackUpdates.changelog(null));
    }
}
