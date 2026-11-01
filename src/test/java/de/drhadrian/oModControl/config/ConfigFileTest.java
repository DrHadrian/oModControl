package de.drhadrian.oModControl.config;

import de.drhadrian.oModControl.support.RecordingLogger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Updating an admin's config.yml: new settings, older layouts, typos and broken files. */
class ConfigFileTest {

    @TempDir
    Path folder;
    private final RecordingLogger log = new RecordingLogger();

    private File file() {
        return this.folder.resolve("config.yml").toFile();
    }

    private ConfigFile.Result update() {
        return new ConfigFile(this.file(), ConfigDefaultsTest.bundled(), this.log.logger()).update();
    }

    private void write(final String text) throws Exception {
        Files.writeString(this.file().toPath(), text);
    }

    private String read() throws Exception {
        return Files.readString(this.file().toPath());
    }

    private YamlConfiguration yaml() throws Exception {
        final YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(this.read());
        return yaml;
    }

    @Test
    void missingFileIsCreatedFromTheBundledOne() throws Exception {
        final ConfigFile.Result result = this.update();
        assertTrue(result.readable());
        assertEquals(ConfigDefaultsTest.bundled(), this.read());
        assertEquals(List.of(), result.problems());
    }

    @Test
    void missingSettingsAreAddedWithTheirCommentAndValuesStay() throws Exception {
        this.write("""
            # my own note
            config-version: 1
            prefix-name: Spielmods # inline
            storage:
              mysql:
                port: 3307
            """);
        final ConfigFile.Result result = this.update();
        assertTrue(result.added().contains("storage.type"), result.added().toString());
        assertTrue(result.added().contains("storage.mysql.properties"), "empty sections are added too");
        assertFalse(result.added().contains("prefix-name"));
        assertNull(result.backup(), "nothing was migrated, so no backup");
        final YamlConfiguration yaml = this.yaml();
        assertEquals("Spielmods", yaml.getString("prefix-name"));
        assertEquals(3307, yaml.getInt("storage.mysql.port"));
        assertEquals("localhost", yaml.getString("storage.mysql.host"), "added next to the admin's value");
        assertTrue(yaml.isConfigurationSection("storage.mysql.properties"));
        final String text = this.read();
        assertTrue(text.contains("# my own note"), text);
        assertTrue(text.contains("# inline"), text);
        assertTrue(text.contains("# yaml, sqlite or mysql"), "the bundled comment comes with the new setting:\n" + text);

        assertEquals(List.of(), this.update().added(), "a second run finds nothing to add");
    }

    @Test
    void unknownSettingsAreReportedButKept() throws Exception {
        this.write(ConfigDefaultsTest.bundled() + "\nafk-time:\n  hours: 5\n");
        final ConfigFile.Result result = this.update();
        assertEquals(1, result.problems().size(), "only the top unknown key is reported: " + result.problems());
        final ConfigProblem problem = result.problems().getFirst();
        assertEquals(ConfigProblem.Kind.UNKNOWN, problem.kind());
        assertEquals("afk-time", problem.key());
        assertEquals(List.of(problem.message()), this.log.messages(RecordingLogger.Level.WARN));
        assertEquals(5, this.yaml().getInt("afk-time.hours"), "the admin's text is left alone");
    }

    @Test
    void driverOptionsAreNotSettings() throws Exception {
        this.write(ConfigDefaultsTest.bundled().replace("properties: {}", "properties:\n      characterEncoding: utf8"));
        assertEquals(List.of(), this.update().problems());
    }

    @Test
    void unreadableFileIsNeverOverwritten() throws Exception {
        final String broken = "prefix-name: [unclosed\nstorage: : :\n";
        this.write(broken);
        final ConfigFile.Result result = this.update();
        assertFalse(result.readable());
        assertEquals(ConfigProblem.Kind.UNREADABLE, result.problems().getFirst().kind());
        assertEquals(broken, this.read());
        assertThrows(InvalidConfigurationException.class, () ->
            new ConfigFile(this.file(), ConfigDefaultsTest.bundled(), this.log.logger()).set("storage.type", "yaml"));
        assertEquals(broken, this.read(), "set() doesn't overwrite it either");
    }

    @Test
    void newerFileIsReadButReported() throws Exception {
        this.write(ConfigDefaultsTest.bundled().replace("config-version: 1", "config-version: 7"));
        final ConfigFile.Result result = this.update();
        assertTrue(result.readable());
        assertEquals(ConfigProblem.Kind.NEWER, result.problems().getFirst().kind());
        assertEquals(7, this.yaml().getInt(ConfigFile.VERSION_KEY), "never downgraded");
    }

    @Test
    void invalidVersionIsReportedAndNotMigrated() throws Exception {
        this.write(ConfigDefaultsTest.bundled().replace("config-version: 1", "config-version: latest"));
        final ConfigFile.Result result = this.update();
        assertEquals(ConfigProblem.Kind.INVALID, result.problems().getFirst().kind());
        assertNull(result.backup());
    }

    /** A hand-made file without config-version: backed up, stamped with the current version, values kept. */
    @Test
    void fileWithoutVersionIsBackedUpAndStamped() throws Exception {
        this.write("prefix-name: Spielmods\nstorage:\n  type: yaml\n");
        final ConfigFile.Result result = this.update();
        assertTrue(result.readable());
        assertNotNull(result.backup(), "backed up before the update");
        assertTrue(this.folder.resolve(result.backup()).toFile().isFile());
        final YamlConfiguration yaml = this.yaml();
        assertEquals(ConfigFile.CURRENT_VERSION, yaml.getInt(ConfigFile.VERSION_KEY));
        assertEquals("Spielmods", yaml.getString("prefix-name"));
        assertEquals("yaml", yaml.getString("storage.type"));
        assertEquals("localhost", yaml.getString("storage.mysql.host"), "missing settings added");
    }

    @Test
    void setKeepsComments() throws Exception {
        this.update();
        new ConfigFile(this.file(), ConfigDefaultsTest.bundled(), this.log.logger()).set("storage.type", "yaml");
        assertEquals("yaml", this.yaml().getString("storage.type"));
        assertTrue(this.read().contains("# yaml, sqlite or mysql"));
    }
}
