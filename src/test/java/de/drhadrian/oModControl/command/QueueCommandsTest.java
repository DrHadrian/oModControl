package de.drhadrian.oModControl.command;

import com.mojang.brigadier.CommandDispatcher;
import de.drhadrian.oModControl.check.Decision;
import de.drhadrian.oModControl.check.Queue;
import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.storage.HistoryRecord;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.support.PluginTestBase;
import de.drhadrian.oModControl.support.Sources;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Location;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The approval queue: from logins to the list, deciding from it, and the notice for staff. */
class QueueCommandsTest extends PluginTestBase {

    private static final String A = "a1".repeat(64);
    private static final String B = "b2".repeat(64);

    private QueueCommands queue() {
        return field(field(this.plugin, "command", ModsCommand.class), "queue", QueueCommands.class);
    }

    @BeforeEach
    void twoPlayersWithUnknownMods() {
        for (final String name : List.of("One", "Two")) {
            final List<Entry> entries = new ArrayList<>(List.of(new Entry(Entry.Kind.MOD, "shared", "1", "shared.jar", A, "")));
            if (name.equals("One")) {
                entries.add(new Entry(Entry.Kind.MOD, "solo", "1", "solo.jar", B, ""));
            }
            this.plugin.checks().check(UUID.randomUUID(), name, "0.1.0", entries).join();
        }
        this.settle();
    }

    @Test
    void theQueueListsWhatNobodyDecidedOnMostUsedFirst() {
        final List<Queue.Item> items = this.queue().compute().join();
        assertEquals(List.of("file:" + A, "file:" + B), items.stream().map(Queue.Item::subject).toList());
        assertEquals(2, items.getFirst().players());
        assertEquals("shared.jar", items.getFirst().name());
    }

    @Test
    void theConsoleGetsTheQueueInChat() throws Exception {
        final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.getRoot().addChild(field(this.plugin, "command", ModsCommand.class).build());
        final ConsoleCommandSenderMock console = (ConsoleCommandSenderMock) this.server.getConsoleSender();
        dispatcher.execute("mods queue", Sources.source(console, null, new Location(this.world, 0, 64, 0)));
        this.settle();
        final List<String> lines = new ArrayList<>();
        net.kyori.adventure.text.Component next;
        while ((next = console.nextComponentMessage()) != null) {
            lines.add(Sources.plain(next));
        }
        // MockBukkit's console keeps messages untranslated (Paper's console translates them): the keys show which were sent.
        assertEquals(List.of("omodcontrol.queue.chat-header", "omodcontrol.queue.chat-line", "omodcontrol.queue.chat-line"), lines);
    }

    @Test
    void decidingFromTheQueueSavesTheRuleAndLeavesTheQueue() {
        final PlayerMock admin = this.server.addPlayer("Admin");
        admin.addAttachment(this.plugin, Permissions.RULES, true);
        Sources.messages(admin);
        final Queue.Item item = this.queue().compute().join().getFirst();
        this.queue().decide(admin, item, Decision.ALLOWED, 0);
        assertEquals(List.of("Mods » shared.jar is now allowed."), Sources.messages(admin));
        assertEquals("allowed", this.plugin.checks().rules().get("file:" + A).decision());
        assertEquals(List.of("file:" + B), this.queue().compute().join().stream().map(Queue.Item::subject).toList());
        this.settle();
        assertEquals("RULE_SET", this.plugin.storage().table(RecordType.HISTORY).all().join().stream().map(HistoryRecord::action)
            .findFirst().orElseThrow());

        this.queue().decide(admin, item, Decision.BLOCKED, 0);
        assertEquals(List.of("Mods » Someone else already decided on shared.jar."), Sources.messages(admin));
        assertEquals("allowed", this.plugin.checks().rules().get("file:" + A).decision(), "a stale dialog never overwrites");
    }

    @Test
    void decidingNeedsThePermissionAtTheClick() {
        final PlayerMock former = this.server.addPlayer("Former");
        Sources.messages(former);
        this.queue().decide(former, this.queue().compute().join().getFirst(), Decision.BLOCKED, 0);
        assertEquals(List.of("Mods » You don't have permission to do that."), Sources.messages(former));
        assertEquals(0, this.plugin.checks().rules().size());
    }

    @Test
    void staffAreToldWhenTheyJoin() {
        final PlayerMock admin = new PlayerMock(this.server, "Staff", UUID.randomUUID());
        admin.addAttachment(this.plugin, Permissions.RULES, true);
        this.server.addPlayer(admin);
        this.settle();
        assertTrue(Sources.messages(admin).contains("Mods » 2 mods are waiting for a decision. /mods queue"));
        final PlayerMock player = this.server.addPlayer("Player");
        this.settle();
        assertEquals(List.of(), Sources.messages(player), "only staff who decide");
    }
}
