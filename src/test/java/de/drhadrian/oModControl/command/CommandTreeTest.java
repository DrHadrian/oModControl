package de.drhadrian.oModControl.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import de.drhadrian.oModControl.support.PluginTestBase;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real /mods tree in a Brigadier dispatcher: visibility, help and the standard subcommands. */
class CommandTreeTest extends PluginTestBase {

    /**
     * A command source like the server's: who sent it and as whom it runs. Built as a proxy so it
     * keeps compiling when Paper adds methods to the interface; default methods run as declared.
     */
    private static CommandSourceStack source(final CommandSender sender, final @Nullable Entity executor, final Location location) {
        return (CommandSourceStack) java.lang.reflect.Proxy.newProxyInstance(CommandSourceStack.class.getClassLoader(),
            new Class<?>[]{CommandSourceStack.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getSender" -> sender;
                case "getExecutor" -> executor;
                case "getLocation" -> location;
                case "withLocation" -> source(sender, executor, (Location) args[0]);
                case "withExecutor" -> source(sender, (Entity) args[0], location);
                case "toString" -> "Source[" + sender.getName() + " as " + (executor == null ? "-" : executor.getName()) + "]";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> {
                    if (method.isDefault()) {
                        yield java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args);
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
            });
    }

    private CommandDispatcher<CommandSourceStack> dispatcher;
    private PlayerMock guest;

    @BeforeEach
    void setUpTree() {
        this.dispatcher = new CommandDispatcher<>();
        this.dispatcher.getRoot().addChild(field(this.plugin, "command", ModsCommand.class).build());
        this.guest = this.server.addPlayer("Guest");
    }

    private CommandSourceStack as(final PlayerMock player) {
        return source(player, player, player.getLocation());
    }

    private CommandSourceStack console() {
        return source(this.server.getConsoleSender(), null, new Location(this.world, 0, 64, 0));
    }

    private void grant(final PlayerMock player, final String... permissions) {
        for (final String permission : permissions) {
            player.addAttachment(this.plugin, permission, true);
        }
    }

    private int run(final String command, final CommandSourceStack source) throws CommandSyntaxException {
        return this.dispatcher.execute(command, source);
    }

    private static String plain(final Component component) {
        return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(component, Locale.ENGLISH));
    }

    private static List<String> messages(final PlayerMock player) {
        final List<String> out = new ArrayList<>();
        Component next;
        while ((next = player.nextComponentMessage()) != null) {
            out.add(plain(next));
        }
        return out;
    }

    /** The subcommands this source can see (what the client's command tree and tab completion show). */
    private List<String> visible(final CommandSourceStack source) {
        final CommandNode<CommandSourceStack> node = this.dispatcher.getRoot().getChild(ModsCommand.ROOT);
        if (!node.canUse(source)) {
            return List.of();
        }
        return node.getChildren().stream().filter(child -> child.canUse(source)).map(CommandNode::getName).toList();
    }

    @Test
    void rootIsHiddenWithoutAnyPermission() {
        assertThrows(CommandSyntaxException.class, () -> this.run("mods", this.as(this.guest)));
        assertFalse(this.dispatcher.getRoot().getChild("mods").canUse(this.as(this.guest)));
        this.grant(this.guest, Permissions.INFO);
        assertTrue(this.dispatcher.getRoot().getChild("mods").canUse(this.as(this.guest)));
    }

    @Test
    void rootWithoutHelpPermissionSaysNoPermission() throws CommandSyntaxException {
        this.grant(this.guest, Permissions.INFO);
        this.run("mods", this.as(this.guest));
        assertEquals(List.of("Mods » You don't have permission to do that."), messages(this.guest));
    }

    @Test
    void helpListsOnlyAllowedCommands() throws CommandSyntaxException {
        this.grant(this.guest, Permissions.HELP, Permissions.INFO);
        this.run("mods", this.as(this.guest));
        final List<String> help = messages(this.guest);
        assertEquals("Mods » Commands", help.getFirst());
        assertTrue(help.contains("  • /mods info – Shows what this plugin does."), help.toString());
        assertFalse(help.stream().anyMatch(l -> l.contains("/mods reload")), "only allowed commands are listed");
        assertEquals(help, this.helpAgain(), "/mods help shows the same list");
    }

    private List<String> helpAgain() throws CommandSyntaxException {
        this.run("mods help", this.as(this.guest));
        return messages(this.guest);
    }

    @Test
    void playersOnlySeeTheSubcommandsTheyMayUse() {
        this.grant(this.guest, Permissions.HELP);
        assertEquals(List.of("help"), this.visible(this.as(this.guest)));
    }

    @Test
    void consoleMayUseEverything() {
        final List<String> visible = this.visible(this.console());
        assertTrue(visible.containsAll(List.of("help", "info", "version", "reload", "status", "storage")), visible.toString());
    }

    @Test
    void infoAndVersionReadThePluginMetadata() throws CommandSyntaxException {
        this.grant(this.guest, Permissions.INFO, Permissions.VERSION);
        this.run("mods info", this.as(this.guest));
        final List<String> info = messages(this.guest);
        assertEquals(3, info.size(), info.toString());
        assertTrue(info.getLast().contains(this.plugin.getPluginMeta().getVersion()), info.toString());
        final List<String> authors = this.plugin.getPluginMeta().getAuthors();
        assertTrue(info.getLast().endsWith("by " + (authors == null ? "" : String.join(", ", authors))), "authors come from the metadata: " + info);
        this.run("mods version", this.as(this.guest));
        final List<String> version = messages(this.guest);
        assertTrue(version.getFirst().startsWith("Mods » " + this.plugin.getPluginMeta().getName() + " " + this.plugin.getPluginMeta().getVersion()), version.toString());
    }

    @Test
    void reloadNeedsItsPermission() throws CommandSyntaxException, InterruptedException {
        this.grant(this.guest, Permissions.HELP);
        assertThrows(CommandSyntaxException.class, () -> this.run("mods reload", this.as(this.guest)), "hidden without the permission");
        this.grant(this.guest, Permissions.RELOAD);
        this.run("mods reload", this.as(this.guest));
        final List<String> reply = this.waitFor(this.guest, "eloaded");
        assertTrue(reply.stream().anyMatch(m -> m.startsWith("Mods » ")), reply.toString());
    }

    /** Ticks until a message containing {@code text} arrived (the reload reply comes after the checks ran off the main thread). */
    private List<String> waitFor(final PlayerMock player, final String text) throws InterruptedException {
        final List<String> seen = new ArrayList<>();
        final long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            this.server.getScheduler().performOneTick();
            seen.addAll(messages(player));
            if (seen.stream().anyMatch(m -> m.contains(text))) {
                return seen;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("No message containing '" + text + "', got " + seen);
    }
}
