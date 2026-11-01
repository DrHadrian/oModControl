package de.drhadrian.oModControl.text;

import de.drhadrian.oModControl.support.PluginTestBase;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.translation.Argument;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import net.kyori.adventure.translation.Translator;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The translation-store message system: client languages, prefix, admin-edited files. */
class LangTest extends PluginTestBase {

    private static String plain(final Component component, final Locale locale) {
        return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(component, locale));
    }

    private Lang lang() {
        return field(this.plugin, "translations", Lang.class);
    }

    private File langFile(final String name) {
        return new File(this.plugin.getDataFolder(), "lang/" + name);
    }

    private void edit(final String file, final String key, final Object value) throws Exception {
        final YamlConfiguration yaml = YamlConfiguration.loadConfiguration(this.langFile(file));
        yaml.set(key, value);
        yaml.save(this.langFile(file));
    }

    private static long storesNamedOurs() {
        final List<Translator> sources = new ArrayList<>();
        GlobalTranslator.translator().sources().forEach(sources::add);
        return sources.stream().filter(t -> t.name().asString().equals("omodcontrol:lang")).count();
    }

    @Test
    void bundledFilesLoadWithoutProblems() {
        assertEquals(List.of(), this.lang().problems());
        assertTrue(this.lang().locales().containsAll(List.of(Locale.ENGLISH, Locale.GERMAN)));
    }

    @Test
    void messagesRenderInTheClientLanguageWithThePrefix() {
        final Component message = Msg.of("omodcontrol.common.no-permission");
        assertEquals("Mods » You don't have permission to do that.", plain(message, Locale.ENGLISH));
        assertEquals("Mods » Dazu hast du keine Berechtigung.", plain(message, Locale.GERMAN));
        assertEquals("Mods » Dazu hast du keine Berechtigung.", plain(message, Locale.GERMANY), "de_DE uses de");
        assertEquals("Mods » You don't have permission to do that.", plain(message, Locale.FRENCH), "other languages use English");
        assertEquals(Palette.TEXT, message.color(), "base text colour");
    }

    @Test
    void prefixUsesThePaletteAndTheConfiguredName() {
        final Component rendered = GlobalTranslator.render(Msg.of("omodcontrol.common.no-permission"), Locale.ENGLISH);
        final List<TextColor> colors = new ArrayList<>();
        collectColors(rendered, colors);
        assertTrue(colors.containsAll(List.of(Palette.PRIMARY, Palette.SEPARATOR, Palette.ERROR)), colors.toString());

        this.plugin.getConfig().set("prefix-name", "Läden");
        this.plugin.saveConfig();
        this.plugin.reload();
        assertEquals("Läden » Dazu hast du keine Berechtigung.", plain(Msg.of("omodcontrol.common.no-permission"), Locale.GERMAN));
    }

    private static void collectColors(final Component component, final List<TextColor> out) {
        if (component.color() != null) {
            out.add(component.color());
        }
        component.children().forEach(child -> collectColors(child, out));
    }

    @Test
    void argumentsAreInserted() {
        final Component message = Msg.of("omodcontrol.common.player-not-found", Argument.string("player", "Steve"));
        assertEquals("Mods » Spieler Steve wurde nicht gefunden.", plain(message, Locale.GERMAN));
    }

    @Test
    void reloadReplacesTheStoreAndDisableRemovesIt() {
        assertEquals(1, storesNamedOurs());
        this.plugin.reload();
        this.plugin.reload();
        assertEquals(1, storesNamedOurs());
        this.server.getPluginManager().disablePlugin(this.plugin);
        assertEquals(0, storesNamedOurs());
    }

    @Test
    void missingKeysAreAddedToTheAdminFileKeepingEditedValues() throws Exception {
        this.edit("de.yml", "omodcontrol.common.reloaded", null);
        this.edit("de.yml", "omodcontrol.common.no-permission", "<prefix><error>Nö.");
        this.plugin.reload();

        final YamlConfiguration file = YamlConfiguration.loadConfiguration(this.langFile("de.yml"));
        assertEquals("<prefix><success>Konfiguration und Sprachdateien neu geladen.", file.getString("omodcontrol.common.reloaded"));
        assertEquals("<prefix><error>Nö.", file.getString("omodcontrol.common.no-permission"));
        assertEquals("Mods » Nö.", plain(Msg.of("omodcontrol.common.no-permission"), Locale.GERMAN));
        assertEquals(1, this.lang().problems().size(), this.lang().problems().toString());
        assertTrue(this.lang().problems().getFirst().contains("omodcontrol.common.reloaded"));
    }

    @Test
    void unknownTagsFallBackToTheBundledValue() throws Exception {
        this.edit("de.yml", "omodcontrol.common.reloaded", "<prefix><sucess>Neu geladen.");
        this.edit("de.yml", "omodcontrol.common.no-permission", "<prefix><#ff0000>Keine Rechte, <hl><player></hl>.");
        this.edit("de.yml", "omodcontrol.common.player-not-found", "<prefix><#ff0000>Wer ist <hl><player></hl>?");
        this.plugin.reload();

        assertEquals("Mods » Konfiguration und Sprachdateien neu geladen.", plain(Msg.of("omodcontrol.common.reloaded"), Locale.GERMAN));
        assertEquals("Mods » Dazu hast du keine Berechtigung.", plain(Msg.of("omodcontrol.common.no-permission"), Locale.GERMAN),
            "<player> is not an argument of no-permission");
        assertEquals("Mods » Wer ist Alex?", plain(Msg.of("omodcontrol.common.player-not-found", Argument.string("player", "Alex")), Locale.GERMAN),
            "hex colours, palette tags and the message's own arguments are fine");
        final List<String> problems = this.lang().problems();
        assertEquals(2, problems.size(), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("omodcontrol.common.reloaded") && p.contains("<sucess>")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("omodcontrol.common.no-permission") && p.contains("<player>")), problems.toString());
    }

    @Test
    void valuesThatAreNotTextFallBack() throws Exception {
        this.edit("en.yml", "omodcontrol.common.reloaded", List.of("a", "b"));
        this.plugin.reload();
        assertEquals("Mods » Configuration and language files reloaded.", plain(Msg.of("omodcontrol.common.reloaded"), Locale.ENGLISH));
        assertEquals(1, this.lang().problems().size(), this.lang().problems().toString());
    }

    @Test
    void unreadableFileIsReportedAndNeverOverwritten() throws Exception {
        final String broken = "omodcontrol:\n  common: [unclosed\n";
        Files.writeString(this.langFile("de.yml").toPath(), broken, StandardCharsets.UTF_8);
        this.plugin.reload();

        assertEquals(broken, Files.readString(this.langFile("de.yml").toPath(), StandardCharsets.UTF_8));
        assertEquals("Mods » Dazu hast du keine Berechtigung.", plain(Msg.of("omodcontrol.common.no-permission"), Locale.GERMAN));
        assertTrue(this.lang().problems().stream().anyMatch(p -> p.contains("lang/de.yml can't be read")), this.lang().problems().toString());
    }

    @Test
    void extraLanguageFilesAreLoadedAndCompleted() throws Exception {
        final YamlConfiguration french = new YamlConfiguration();
        french.set("omodcontrol.common.no-permission", "<prefix><error>Tu n'as pas la permission.");
        french.save(this.langFile("fr.yml"));
        Files.writeString(this.langFile("german.yml").toPath(), "x: y\n", StandardCharsets.UTF_8);
        this.plugin.reload();

        assertEquals("Mods » Tu n'as pas la permission.", plain(Msg.of("omodcontrol.common.no-permission"), Locale.FRANCE));
        assertTrue(this.lang().locales().contains(Locale.FRENCH));
        assertTrue(YamlConfiguration.loadConfiguration(this.langFile("fr.yml")).contains("omodcontrol.common.reloaded"), "missing keys added from English");
        assertTrue(this.lang().problems().stream().anyMatch(p -> p.contains("german.yml") && p.contains("skipped")), this.lang().problems().toString());
        assertFalse(this.lang().locales().stream().anyMatch(l -> l.getLanguage().equals("german")));
    }
}
