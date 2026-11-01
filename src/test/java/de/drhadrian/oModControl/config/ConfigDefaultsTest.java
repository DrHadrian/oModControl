package de.drhadrian.oModControl.config;

import de.drhadrian.oModControl.storage.StorageSettings;
import de.drhadrian.oModControl.storage.StorageType;
import de.drhadrian.oModControl.support.PluginTestBase;
import de.drhadrian.oModControl.support.RecordingLogger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Standard test (guideline §13.1): the bundled config.yml loads without a single warning, with the documented defaults. */
class ConfigDefaultsTest extends PluginTestBase {

    static String bundled() {
        try (InputStream in = ConfigDefaultsTest.class.getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in, "config.yml missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (final java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static YamlConfiguration yaml() throws Exception {
        final YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(bundled());
        return yaml;
    }

    @Test
    void bundledConfigLoadsWithoutWarnings() throws Exception {
        final RecordingLogger log = new RecordingLogger();
        assertEquals(List.of(), PluginConfig.load(yaml(), log.logger()).problems());
        assertEquals(List.of(), StorageSettings.load(yaml(), new File("build/tmp"), log.logger()).problems());
        assertEquals(List.of(), log.messages(RecordingLogger.Level.WARN));
        assertEquals(List.of(), log.messages(RecordingLogger.Level.ERROR));
    }

    @Test
    void defaultsAreTheDocumentedOnes() throws Exception {
        final PluginConfig config = PluginConfig.load(yaml(), new RecordingLogger().logger());
        assertEquals("Mods", config.prefixName());
        final StorageSettings storage = StorageSettings.load(yaml(), new File("build/tmp"), new RecordingLogger().logger());
        assertEquals(StorageType.SQLITE, storage.type());
        assertEquals("omodcontrol_", storage.mysql().tablePrefix());
        assertEquals("omodcontrol.db", storage.sqliteFile().getName());
        assertEquals(de.drhadrian.oModControl.check.CheckSettings.DEFAULTS, config.check(), "the documented check defaults");
        assertTrue(config.check().reportOnly(), "a fresh install refuses nobody");
    }

    @Test
    void invalidValuesFallBackToTheDefaultWithAWarning() throws Exception {
        final YamlConfiguration yaml = yaml();
        yaml.set("prefix-name", "");
        final RecordingLogger log = new RecordingLogger();
        final PluginConfig config = PluginConfig.load(yaml, log.logger());
        assertEquals("Mods", config.prefixName());
        assertEquals(1, config.problems().size(), config.problems().toString());
        assertEquals(1, log.messages(RecordingLogger.Level.WARN).size());

        yaml.set("prefix-name", "x".repeat(PluginConfig.MAX_PREFIX + 1));
        assertEquals("Mods", PluginConfig.load(yaml, new RecordingLogger().logger()).prefixName(), "too long");
    }

    @Test
    void bundledConfigIsAtTheCurrentVersion() throws Exception {
        assertEquals(ConfigFile.CURRENT_VERSION, yaml().getInt(ConfigFile.VERSION_KEY));
    }

    @Test
    void freshCopyNeedsNoUpdate(@TempDir final Path folder) throws Exception {
        final File file = folder.resolve("config.yml").toFile();
        Files.writeString(file.toPath(), bundled());
        final RecordingLogger log = new RecordingLogger();
        final ConfigFile.Result result = new ConfigFile(file, bundled(), log.logger()).update();
        assertTrue(result.readable());
        assertEquals(List.of(), result.problems(), "no unknown or invalid settings");
        assertEquals(List.of(), result.added());
        assertNull(result.backup());
        assertEquals(bundled(), Files.readString(file.toPath()), "the file is not rewritten");
        assertEquals(List.of(), log.messages(RecordingLogger.Level.WARN));
    }

    @Test
    void thePluginStartsWithoutConfigProblems() {
        assertEquals(List.of(), field(this.plugin, "configProblems", List.class));
    }
}
