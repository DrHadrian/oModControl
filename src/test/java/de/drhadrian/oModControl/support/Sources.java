package de.drhadrian.oModControl.support;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.jspecify.annotations.Nullable;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Command sources and chat reading for command tests. */
public final class Sources {

    private Sources() {
    }

    /**
     * A command source like the server's: who sent it and as whom it runs. Built as a proxy so it
     * keeps compiling when Paper adds methods to the interface; default methods run as declared.
     */
    public static CommandSourceStack source(final CommandSender sender, final @Nullable Entity executor, final Location location) {
        return (CommandSourceStack) java.lang.reflect.Proxy.newProxyInstance(CommandSourceStack.class.getClassLoader(),
            new Class<?>[]{CommandSourceStack.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getSender" -> sender;
                case "getExecutor" -> executor;
                case "getLocation" -> location;
                case "withLocation" -> source(sender, executor, (Location) args[0]);
                case "withExecutor" -> source(sender, (Entity) args[0], location);
                case "toString" -> "Source[" + sender.getName() + "]";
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

    public static String plain(final Component component) {
        return plain(component, Locale.ENGLISH);
    }

    public static String plain(final Component component, final Locale locale) {
        return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(component, locale));
    }

    /** Every chat message the player got since the last call, as plain English text. */
    public static List<String> messages(final PlayerMock player) {
        final List<String> out = new ArrayList<>();
        Component next;
        while ((next = player.nextComponentMessage()) != null) {
            out.add(plain(next));
        }
        return out;
    }
}
