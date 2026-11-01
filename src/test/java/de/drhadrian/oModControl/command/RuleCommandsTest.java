package de.drhadrian.oModControl.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.drhadrian.oModControl.check.CheckService;
import de.drhadrian.oModControl.check.Decision;
import de.drhadrian.oModControl.check.RuleSet;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.modrinth.ModrinthClientTestJson;
import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.storage.RuleRecord;
import de.drhadrian.oModControl.storage.StateRecord;
import de.drhadrian.oModControl.support.PluginTestBase;
import de.drhadrian.oModControl.support.Sources;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Location;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Changing and listing rules through the real command tree, with a fake Modrinth. */
class RuleCommandsTest extends PluginTestBase {

    private static final String SODIUM = "AANobbMI";
    private static final String HASH = "f".repeat(128);

    private CommandDispatcher<CommandSourceStack> dispatcher;
    private PlayerMock admin;
    private PlayerMock moderator;

    @BeforeEach
    void setUpTree() {
        this.dispatcher = new CommandDispatcher<>();
        this.dispatcher.getRoot().addChild(field(this.plugin, "command", ModsCommand.class).build());
        this.admin = this.server.addPlayer("Admin");
        this.admin.addAttachment(this.plugin, Permissions.RULES, true);
        this.admin.addAttachment(this.plugin, Permissions.INSPECT, true);
        this.moderator = this.server.addPlayer("Moderator");
        this.moderator.addAttachment(this.plugin, Permissions.INSPECT, true);
        this.plugin.http().answer((request, body) -> {
            if (request.equals("GET /project/sodium") || request.equals("GET /project/" + SODIUM)) {
                return new Http.Response(200, "{\"id\":\"" + SODIUM + "\",\"slug\":\"sodium\",\"title\":\"Sodium\",\"project_type\":\"mod\"}");
            }
            if (request.startsWith("GET /project/") && request.contains("/version")) {
                return new Http.Response(200, "[" + ModrinthClientTestJson.version("ver072", SODIUM, "0.7.2", HASH) + "]");
            }
            if (request.startsWith("GET /project/")) {
                return new Http.Response(404, "");
            }
            return new Http.Response(200, request.startsWith("POST") ? "{}" : "[]");
        });
    }

    private void run(final PlayerMock player, final String command) throws CommandSyntaxException {
        this.dispatcher.execute(command, Sources.source(player, player, player.getLocation()));
    }

    private void console(final String command) throws CommandSyntaxException {
        this.dispatcher.execute(command, Sources.source(this.server.getConsoleSender(), null, new Location(this.world, 0, 64, 0)));
    }

    private RuleSet rules() {
        return this.plugin.checks().rules();
    }

    /** Runs the global-thread tasks that replies are handed to. */
    private void tick() {
        this.server.getScheduler().performOneTick();
    }

    private List<HistoryRecord> history() {
        this.plugin.storage().backend().flush().join();
        return this.plugin.storage().table(RecordType.HISTORY).all().join();
    }

    @Test
    void addLooksTheProjectUpAndSavesTheRule() throws Exception {
        this.run(this.admin, "mods add sodium required");
        this.tick();
        assertEquals(List.of("Mods » Sodium is now required."), Sources.messages(this.admin));
        final RuleRecord rule = this.rules().project(SODIUM);
        assertNotNull(rule);
        assertEquals("Sodium", rule.name());
        assertEquals("required", rule.decision());
        assertEquals("Admin", rule.byName());
        assertEquals(this.admin.getUniqueId(), rule.by());
        assertEquals(1, this.rules().version(), "every change raises the rule version");
        this.settle();
        assertEquals(rule, this.plugin.storage().table(RecordType.RULES).find("project:" + SODIUM).join().orElseThrow(), "saved");
        assertEquals("1", this.plugin.storage().table(RecordType.STATE).find(CheckService.RULE_VERSION).join().map(StateRecord::value)
            .orElseThrow());
        final HistoryRecord logged = this.history().getFirst();
        assertEquals("RULE_SET", logged.action());
        assertEquals("Admin", logged.actorName());
        assertTrue(logged.details().contains("decision=required"), logged.details());
        assertEquals("Sodium", this.plugin.checks().files().project(SODIUM).title(), "the name is remembered");
    }

    @Test
    void anUnknownProjectIsReported() throws Exception {
        this.run(this.admin, "mods add nonexistent allowed");
        this.tick();
        assertEquals(List.of("Mods » Modrinth has no project nonexistent."), Sources.messages(this.admin));
        assertEquals(0, this.rules().size());
    }

    @Test
    void modrinthBeingDownIsReported() throws Exception {
        this.plugin.http().down(true);
        this.run(this.admin, "mods add sodium allowed");
        this.tick();
        assertTrue(Sources.messages(this.admin).getFirst().contains("Modrinth couldn't be asked"));
    }

    @Test
    void rulesForModIdsAndFiles() throws Exception {
        this.run(this.admin, "mods rule mod nrc-cosmetics allowed");
        this.run(this.admin, "mods rule file " + HASH.toUpperCase() + " blocked");
        assertEquals(Decision.ALLOWED, RuleSet.decision(this.rules().mod("nrc-cosmetics")));
        assertEquals("blocked", this.rules().file(HASH).decision(), "hashes are stored in lower case");
        assertEquals(2, this.rules().version());
        assertThrows(CommandSyntaxException.class, () -> this.run(this.admin, "mods rule file nothex allowed"));
        assertThrows(CommandSyntaxException.class, () -> this.run(this.admin, "mods rule mod Upper allowed"));
        assertThrows(CommandSyntaxException.class, () -> this.run(this.admin, "mods rule mod x maybe"));
    }

    @Test
    void changingADecisionKeepsTheMinimumVersion() throws Exception {
        this.run(this.admin, "mods rule project " + SODIUM + " allowed");
        this.run(this.admin, "mods minversion " + SODIUM + " 0.7.2 7");
        this.tick();
        final RuleRecord withMin = this.rules().project(SODIUM);
        assertEquals("ver072", withMin.minVersion());
        assertTrue(withMin.minPublished() > 0);
        assertTrue(withMin.graceUntil() > System.currentTimeMillis() + 6 * RuleCommands.DAY, "seven days of grace");
        this.run(this.admin, "mods rule project " + SODIUM + " required");
        assertEquals("ver072", this.rules().project(SODIUM).minVersion());
        Sources.messages(this.admin);
        this.run(this.admin, "mods minversion " + SODIUM + " none");
        assertNull(this.rules().project(SODIUM).minVersion());
        assertEquals(List.of("Mods » " + SODIUM + " has no minimum version any more."), Sources.messages(this.admin));
    }

    @Test
    void minimumVersionsNeedAnAllowedRuleAndAKnownVersion() throws Exception {
        this.run(this.admin, "mods minversion " + SODIUM + " 0.7.2");
        assertTrue(Sources.messages(this.admin).getFirst().contains("Add a rule for"));
        this.run(this.admin, "mods rule project " + SODIUM + " blocked");
        Sources.messages(this.admin);
        this.run(this.admin, "mods minversion " + SODIUM + " 0.7.2");
        assertTrue(Sources.messages(this.admin).getFirst().contains("is blocked"));
        this.run(this.admin, "mods rule project " + SODIUM + " allowed");
        Sources.messages(this.admin);
        this.run(this.admin, "mods minversion " + SODIUM + " 9.9.9");
        this.tick();
        assertTrue(Sources.messages(this.admin).getFirst().contains("has no version 9.9.9 for 26.3"));
    }

    @Test
    void removingAsksForConfirmationOnTheConsole() throws Exception {
        this.run(this.admin, "mods rule mod sneaky blocked");
        this.console("mods remove mod sneaky");
        assertNotNull(this.rules().mod("sneaky"), "not removed without confirm");
        this.console("mods remove mod sneaky confirm");
        assertNull(this.rules().mod("sneaky"));
        assertEquals(java.util.Set.of("RULE_SET", "RULE_REMOVED"), this.history().stream().map(HistoryRecord::action)
            .collect(java.util.stream.Collectors.toSet()));
        assertEquals("#oModControl", this.history().stream().filter(h -> h.action().equals("RULE_REMOVED")).findFirst().orElseThrow().actorName(),
            "the console is logged as the plugin");
        this.console("mods remove mod sneaky confirm");
        assertEquals(2, this.rules().version(), "removing nothing changes nothing");
    }

    @Test
    void moderatorsCanListButNotChange() throws Exception {
        assertThrows(CommandSyntaxException.class, () -> this.run(this.moderator, "mods add sodium allowed"), "hidden");
        this.run(this.admin, "mods rule mod b allowed");
        this.run(this.admin, "mods rule mod a required");
        this.run(this.moderator, "mods rules");
        final List<String> list = Sources.messages(this.moderator);
        assertEquals("Mods » Rules (2, page 1)", list.getFirst());
        assertTrue(list.get(1).contains("a mod:a required"), "required first: " + list);
        assertTrue(list.get(2).contains("b mod:b allowed"), list.toString());
    }

    @Test
    void noChangesDuringAMigration() throws Exception {
        this.plugin.storage().freeze();
        this.run(this.admin, "mods rule mod x allowed");
        assertEquals(List.of("Mods » Data is being migrated right now. Please try again in a moment."), Sources.messages(this.admin));
        assertEquals(0, this.rules().size());
        this.plugin.storage().unfreeze();
    }

    @Test
    void historyShowsTheChangesNewestFirst() throws Exception {
        this.admin.addAttachment(this.plugin, Permissions.HISTORY, true);
        this.run(this.admin, "mods rule mod one allowed");
        this.settle();
        Sources.messages(this.admin);
        this.run(this.admin, "mods history");
        this.settle();
        final List<String> lines = Sources.messages(this.admin);
        assertEquals("Mods » History page 1", lines.getFirst());
        assertTrue(lines.get(1).contains("RULE_SET by Admin") && lines.get(1).contains("subject=mod:one"), lines.toString());
        this.run(this.admin, "mods history 2");
        this.settle();
        assertEquals(List.of("Mods » There is nothing on this page."), Sources.messages(this.admin));
    }

    @Test
    void rulesSurviveARestart() throws Exception {
        this.run(this.admin, "mods rule mod keep-me recommended");
        this.settle();
        this.plugin.checks().load();
        assertEquals(Decision.RECOMMENDED, RuleSet.decision(this.rules().mod("keep-me")));
        assertEquals(1, this.rules().version());
        assertFalse(this.rules().rules().isEmpty());
    }
}
