package de.drhadrian.oModControl.support;

import de.drhadrian.oModControl.Main;
import de.drhadrian.oModControl.storage.StorageManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.lang.reflect.Field;
import java.util.function.BooleanSupplier;

/**
 * Starts a simulated Paper server with oModControl loaded, and shuts it down after each test.
 */
public abstract class PluginTestBase {

    protected ServerMock server;
    protected TestMain plugin;
    protected WorldMock world;

    @BeforeEach
    void startServer() {
        this.server = MockBukkit.mock();
        this.world = this.server.addSimpleWorld("world");
        this.plugin = MockBukkit.load(TestMain.class);
    }

    @AfterEach
    void stopServer() {
        MockBukkit.unmock();
    }

    /** Waits for queued storage work, then runs the main-thread tasks it scheduled (twice, for chained replies). */
    protected void settle() {
        awaitReopen(this.server, this.plugin.storage());
        if (!this.plugin.storage().locked()) {
            this.plugin.storage().backend().flush().join();
        }
        this.server.getScheduler().performOneTick();
        if (!this.plugin.storage().locked()) {
            this.plugin.storage().backend().flush().join();
        }
        this.server.getScheduler().performOneTick();
    }
    /** Ticks the server until a storage reopen (a reload connecting in the background) is done. */
    public static void awaitReopen(final ServerMock server, final StorageManager storage) {
        final long deadline = System.currentTimeMillis() + 30_000;
        while (storage.reopening()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("the storage was not reopened within 30 s");
            }
            server.getScheduler().performOneTick();
            try {
                Thread.sleep(5);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }


    /**
     * Ticks until {@code done}, for at most ten seconds (async tasks run on real threads, so this
     * also waits), then settles. Fails with {@code what} when it never got done.
     */
    protected void tickUntil(final BooleanSupplier done, final String what) {
        final long end = System.nanoTime() + 10_000_000_000L;
        while (!done.getAsBoolean() && System.nanoTime() < end) {
            this.server.getScheduler().performOneTick();
            if (!done.getAsBoolean()) {
                try {
                    Thread.sleep(2);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(done.getAsBoolean(), what);
        this.settle();
    }

    protected Main main() {
        return this.plugin;
    }

    /** {@link #field} for tests that don't extend this class. */
    public static <T> T fieldOf(final Object owner, final String name, final Class<T> type) {
        return field(owner, name, type);
    }

    protected static <T> T field(final Object owner, final String name, final Class<T> type) {
        // MockBukkit hands out a generated subclass, so walk up the class hierarchy.
        for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
            try {
                final Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return type.cast(field.get(owner));
            } catch (final NoSuchFieldException ignored) {
                // try the superclass
            } catch (final IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("No field " + name + " on " + owner.getClass());
    }
}
