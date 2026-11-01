package de.drhadrian.oModControl.storage;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Assumptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Test backends: YAML and SQLite in a temp folder; MariaDB and MySQL when CI provides them
 * (OMODCONTROL_TEST_MARIADB / OMODCONTROL_TEST_MYSQL = host:port, user root, password "test",
 * database omodcontrol_test). Without them the MySQL variants are skipped with a message. Every
 * MySQL test uses its own random table prefix, so tests never see each other's data.
 */
public final class TestStorage {

    public enum Variant {
        YAML(StorageType.YAML, null),
        SQLITE(StorageType.SQLITE, null),
        MARIADB(StorageType.MYSQL, "OMODCONTROL_TEST_MARIADB"),
        MYSQL(StorageType.MYSQL, "OMODCONTROL_TEST_MYSQL");

        final StorageType type;
        final String env;

        Variant(final StorageType type, final String env) {
            this.type = type;
            this.env = env;
        }

        public StorageType type() {
            return this.type;
        }
    }

    public static final String DATABASE = "omodcontrol_test";
    public static final String JDBC_OPTIONS = "sslMode=DISABLED&allowPublicKeyRetrieval=true";
    private static final AtomicLong COUNTER = new AtomicLong(System.nanoTime());

    private TestStorage() {
    }

    public static Logger logger() {
        return LoggerFactory.getLogger("oModControl-test");
    }

    /** host:port of a MySQL variant; skips the test when the server isn't configured. */
    public static String hostPort(final Variant variant) {
        final String value = variant.env == null ? null : System.getenv(variant.env);
        Assumptions.assumeTrue(value != null && !value.isBlank(),
            "Skipped: no " + variant + " server. Set " + variant.env + "=host:port to run the MySQL/MariaDB variant (CI does).");
        return value;
    }

    public static String uniquePrefix() {
        return "t" + Long.toString(COUNTER.incrementAndGet(), 36) + "_";
    }

    /** Settings with {@code active} as storage.type; {@code mysqlServer} picks the server for the MySQL type. */
    public static StorageSettings settings(final StorageType active, final File folder, final Variant mysqlServer, final String prefix) {
        final YamlConfiguration config = new YamlConfiguration();
        config.set("storage.type", active.configName());
        if (mysqlServer == Variant.MARIADB || mysqlServer == Variant.MYSQL) {
            final String[] hp = hostPort(mysqlServer).split(":");
            config.set("storage.mysql.host", hp[0]);
            config.set("storage.mysql.port", Integer.parseInt(hp[1]));
            config.set("storage.mysql.database", DATABASE);
            config.set("storage.mysql.username", "root");
            config.set("storage.mysql.password", "test");
            config.set("storage.mysql.table-prefix", prefix);
            config.set("storage.mysql.pool-size", 3);
        }
        return StorageSettings.load(config, folder, logger());
    }

    public static StorageSettings settings(final Variant variant, final File folder, final String prefix) {
        return settings(variant.type, folder, variant, prefix);
    }

    public static StorageBackend create(final Variant variant, final File folder, final String prefix, final boolean readOnly) {
        return StorageBackends.create(variant.type, settings(variant, folder, prefix), logger(), readOnly);
    }

    public static StorageBackend open(final Variant variant, final File folder, final String prefix) {
        final StorageBackend backend = create(variant, folder, prefix, false);
        backend.open().join();
        return backend;
    }

    public static Connection mysql(final Variant variant) throws SQLException {
        final String hp = hostPort(variant);
        return DriverManager.getConnection("jdbc:mysql://" + hp + "/" + DATABASE + "?" + JDBC_OPTIONS, "root", "test");
    }

    public static <R> void assertSameRecord(final RecordType<R> type, final R expected, final R actual) {
        assertArrayEquals(type.checksum(expected), type.checksum(actual), () -> type + " " + type.key(expected) + " changed");
    }
}
