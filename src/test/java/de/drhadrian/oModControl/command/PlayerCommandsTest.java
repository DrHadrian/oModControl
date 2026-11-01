package de.drhadrian.oModControl.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.storage.ExemptionRecord;
import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.support.PluginTestBase;
import de.drhadrian.oModControl.support.Sources;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exemptions and inspecting players, through the real command tree. */
class PlayerCommandsTest extends PluginTestBase {

    private static final String OTHER = "9".repeat(128);

    private CommandDispatcher<CommandSourceStack> dispatcher;
    private PlayerMock moderator;
    private final UUID refused = UUID.randomUUID();

    @BeforeEach
    void setUpTree() {
        this.dispatcher = new CommandDispatcher<>();
        this.dispatcher.getRoot().addChild(field(this.plugin, "command", ModsCommand.class).build());
        this.moderator = this.server.addPlayer("Moderator");
        this.moderator.addAttachment(this.plugin, Permissions.EXEMPT, true);
        this.moderator.addAttachment(this.plugin, Permissions.INSPECT, true);
        // A player the check refused: never joined, only known from their check.
        this.plugin.checks().check(this.refused, "Refused", "0.1.0",
            List.of(new Entry(Entry.Kind.MOD, "homemade", "1", "homemade.jar", OTHER, ""),
                new Entry(Entry.Kind.MOD, "minecraft", "26.3", "", null, ""))).join();
        this.settle();
    }

    private void run(final String command) throws CommandSyntaxException {
        this.dispatcher.execute(command, Sources.source(this.moderator, this.moderator, this.moderator.getLocation()));
    }

    @Test
    void moderatorsExemptForUpToAnHour() throws Exception {
        this.run("mods exempt Refused 61 too long");
        assertEquals(List.of("Mods » You can exempt players for at most 60 minutes."), Sources.messages(this.moderator));
        assertNull(this.plugin.checks().exemption(this.refused));

        this.run("mods exempt refused 60 lost his \"mods\" folder");
        final List<String> reply = Sources.messages(this.moderator);
        assertTrue(reply.getFirst().startsWith("Mods » Refused can join without being refused until "), reply.toString());
        final ExemptionRecord exemption = this.plugin.checks().exemption(this.refused);
        assertNotNull(exemption, "players are found by name in any case");
        assertEquals("lost his \"mods\" folder", exemption.reason());
        assertEquals("Moderator", exemption.byName());
        assertTrue(exemption.until() > System.currentTimeMillis() + 59 * 60_000L);
        this.settle();
        assertEquals(exemption, this.plugin.storage().table(RecordType.EXEMPTIONS).find(this.refused).join().orElseThrow(), "saved");
        final HistoryRecord logged = this.plugin.storage().table(RecordType.HISTORY).all().join().getFirst();
        assertEquals("EXEMPT_ADDED", logged.action());
        assertEquals(this.refused, logged.targetId());
        assertTrue(logged.details().contains("minutes=60"), logged.details());
    }

    @Test
    void longerExemptionsNeedTheirOwnPermission() throws Exception {
        this.moderator.addAttachment(this.plugin, Permissions.EXEMPT_LONG, true);
        this.run("mods exempt Refused 1440");
        assertTrue(this.plugin.checks().exemption(this.refused).until() > System.currentTimeMillis() + 23 * 3_600_000L);
    }

    @Test
    void unexemptEndsIt() throws Exception {
        this.run("mods exempt Refused 10");
        Sources.messages(this.moderator);
        this.run("mods unexempt Refused");
        assertEquals(List.of("Mods » Refused is checked normally again from their next login."), Sources.messages(this.moderator));
        assertNull(this.plugin.checks().exemption(this.refused));
        this.run("mods unexempt Refused");
        assertEquals(List.of("Mods » Refused isn't exempt."), Sources.messages(this.moderator));
        this.settle();
        assertTrue(this.plugin.storage().table(RecordType.EXEMPTIONS).find(this.refused).join().isEmpty(), "deleted");
    }

    @Test
    void exemptionsSurviveARestart() throws Exception {
        this.run("mods exempt Refused 30");
        this.settle();
        this.plugin.checks().load();
        assertNotNull(this.plugin.checks().exemption(this.refused));
        assertTrue(this.plugin.checks().known("refused").isPresent(), "names too");
    }

    @Test
    void unknownPlayersAreRefusedByTheArgument() {
        assertThrows(CommandSyntaxException.class, () -> this.run("mods exempt Nobody 10"));
    }

    @Test
    void inspectShowsTheLastCheckUnderTheCurrentRules() throws Exception {
        this.run("mods inspect Refused");
        this.settle();
        final List<String> lines = Sources.messages(this.moderator);
        assertTrue(lines.get(0).startsWith("Mods » Refused · last check "), lines.toString());
        assertEquals("  • Result: had to change something", lines.get(1));
        assertEquals("  • Client mod: 0.1.0", lines.get(2));
        assertEquals("  • remove homemade 1 · homemade.jar", lines.get(3), "unlisted mods are blocked by default");
        assertEquals("  1 more are fine", lines.get(4), "the built-in mod");

        this.plugin.ruleService().set(de.drhadrian.oModControl.log.Actor.PLUGIN, "file:" + OTHER, "Homemade",
            de.drhadrian.oModControl.check.Decision.ALLOWED);
        this.run("mods inspect Refused");
        this.settle();
        final List<String> after = Sources.messages(this.moderator);
        assertEquals("  2 more are fine", after.getLast(), "the rule change shows at once: " + after);
    }

    @Test
    void inspectingSomeoneNeverChecked() throws Exception {
        this.server.addPlayer("Fresh");
        this.run("mods inspect Fresh");
        this.settle();
        assertEquals(List.of("Mods » Fresh hasn't been checked yet."), Sources.messages(this.moderator));
    }

    @Test
    void exemptPlayersAreShownInInspect() throws Exception {
        this.run("mods exempt Refused 10 support case");
        Sources.messages(this.moderator);
        this.run("mods inspect Refused");
        this.settle();
        assertTrue(Sources.messages(this.moderator).stream().anyMatch(l -> l.contains("Exempt until") && l.contains("(Moderator: support case)")));
    }
}
