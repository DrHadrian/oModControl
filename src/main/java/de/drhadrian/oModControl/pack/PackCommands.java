package de.drhadrian.oModControl.pack;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.drhadrian.oModControl.check.CheckService;
import de.drhadrian.oModControl.command.Permissions;
import de.drhadrian.oModControl.storage.PackFileRecord;
import de.drhadrian.oModControl.text.Msg;
import de.drhadrian.oModControl.text.Texts;
import de.drhadrian.oModControl.ui.Sounds;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.translation.Argument;
import org.bukkit.command.CommandSender;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.UnaryOperator;

/** {@code /mods pack}: what is in the modpack, and {@code /mods pack build}: the .mrpack file. */
public final class PackCommands {

    private final PackService packs;
    private final CheckService checks;
    private final File folder;
    private final Texts texts;
    private final Executor async;
    private final Logger logger;

    /** @param folder where built packs are written ({@code plugins/oModControl/packs}) */
    public PackCommands(final PackService packs, final CheckService checks, final File folder, final Texts texts, final Executor async,
                        final Logger logger) {
        this.packs = packs;
        this.checks = checks;
        this.folder = folder;
        this.texts = texts;
        this.async = async;
        this.logger = logger;
    }

    /** The {@code pack} branch; more subcommands are added to it by the caller. */
    public LiteralArgumentBuilder<CommandSourceStack> tree(final UnaryOperator<Command<CommandSourceStack>> safe) {
        return Commands.literal("pack")
            .requires(source -> Permissions.has(source.getSender(), Permissions.PACK))
            .executes(safe.apply(ctx -> this.info(ctx.getSource().getSender())))
            .then(Commands.literal("build").executes(safe.apply(ctx -> this.build(ctx.getSource().getSender()))));
    }

    static boolean deny(final CommandSender sender) {
        if (Permissions.has(sender, Permissions.PACK)) {
            return false;
        }
        Texts.send(sender, Msg.of("omodcontrol.common.no-permission"), Sounds.ERROR);
        return true;
    }

    int info(final CommandSender sender) {
        if (deny(sender)) {
            return 0;
        }
        final Locale locale = Texts.localeOf(sender);
        final PackSettings settings = this.packs.settings();
        final List<PackFileRecord> files = List.copyOf(this.packs.files().values());
        if (files.isEmpty()) {
            sender.sendMessage(Msg.of("omodcontrol.pack.info-empty"));
            return Command.SINGLE_SUCCESS;
        }
        final long required = files.stream().filter(f -> f.client().equals(PackFileRecord.REQUIRED)).count();
        sender.sendMessage(Msg.of("omodcontrol.pack.info-header", Argument.string("name", settings.name()),
            Argument.string("version", this.packs.version())));
        sender.sendMessage(Msg.of("omodcontrol.pack.info-files", Argument.component("required", this.texts.number(required, locale)),
            Argument.component("optional", this.texts.number(files.size() - required, locale))));
        final Component loader = settings.fabricLoader().isEmpty() ? Msg.of("omodcontrol.pack.loader-missing")
            : Component.text(settings.fabricLoader());
        sender.sendMessage(Msg.of("omodcontrol.pack.info-game", Argument.string("game", this.checks.settings().gameVersion()),
            Argument.component("loader", loader)));
        sender.sendMessage(settings.modrinthProject().isEmpty() ? Msg.of("omodcontrol.pack.info-no-publish")
            : Msg.of("omodcontrol.pack.info-publish", Argument.string("project", settings.modrinthProject())));
        if (!this.packs.lastProblem().isEmpty()) {
            sender.sendMessage(Msg.of("omodcontrol.pack.info-problem", Argument.string("problem", this.packs.lastProblem())));
        }
        return Command.SINGLE_SUCCESS;
    }

    /** The pack as it is now, as .mrpack bytes, with the name it is saved under. */
    public record Built(String fileName, byte[] bytes) {
    }

    /** Builds the pack (throws {@link Mrpack.PackException} when it can't be built). */
    public Built bytes() throws Mrpack.PackException {
        final PackSettings settings = this.packs.settings();
        final String version = this.packs.version();
        final List<PackFileRecord> files = List.copyOf(this.packs.files().values());
        if (files.isEmpty()) {
            throw new Mrpack.PackException("the modpack is empty");
        }
        final byte[] bytes = Mrpack.write(new Mrpack.Header(settings.name(), settings.summary(), version, this.checks.settings().gameVersion(),
            settings.fabricLoader()), files);
        return new Built(Mrpack.fileName(settings.name(), version), bytes);
    }

    /** Writes the pack file (atomically, off the game threads); completes with where it went. */
    public CompletableFuture<File> write() {
        final Built built;
        try {
            built = this.bytes();
        } catch (final Mrpack.PackException e) {
            return CompletableFuture.failedFuture(e);
        }
        return CompletableFuture.supplyAsync(() -> {
            final File target = new File(this.folder, built.fileName());
            try {
                Files.createDirectories(this.folder.toPath());
                final Path temp = Files.createTempFile(this.folder.toPath(), built.fileName(), ".tmp");
                try {
                    Files.write(temp, built.bytes());
                    try {
                        Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (final AtomicMoveNotSupportedException e) {
                        Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            } catch (final IOException e) {
                throw new CompletionException(new Mrpack.PackException("could not write " + target.getPath() + ": " + e.getMessage(), e));
            }
            return target;
        }, this.async);
    }

    int build(final CommandSender sender) {
        if (deny(sender)) {
            return 0;
        }
        this.write().whenComplete((file, error) -> {
            // Chat messages are safe from any thread.
            if (error != null) {
                final Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                if (!(cause instanceof Mrpack.PackException)) {
                    this.logger.error("Could not build the modpack for " + sender.getName(), cause);
                }
                Texts.send(sender, Msg.of("omodcontrol.pack.build-failed", Argument.string("reason", cause.getMessage())), Sounds.ERROR);
                return;
            }
            this.logger.info(sender.getName() + " wrote the modpack to " + file.getPath() + ".");
            Texts.send(sender, Msg.of("omodcontrol.pack.built", Argument.string("file", "plugins/oModControl/packs/" + file.getName())), Sounds.SUCCESS);
        });
        return Command.SINGLE_SUCCESS;
    }
}
