package de.drhadrian.oModControl.storage;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Holds the active backend and the storage state. Services reach the tables through here and ask
 * {@link #writable()} before changing data:
 * <ul>
 *   <li>{@link State#READY}: everything works.</li>
 *   <li>{@link State#LOCKED}: the configured backend couldn't be opened. Nothing falls back to
 *       another backend (that would split the data); features that need storage are off until the
 *       problem is fixed and the plugin is reloaded.</li>
 *   <li>{@link State#MIGRATING}: a storage migration runs; reads work, writes are refused.</li>
 * </ul>
 * State changes happen on the global thread; the state is volatile so other threads can read it.
 */
public final class StorageManager {

    public enum State { READY, LOCKED, MIGRATING }

    private final Logger logger;
    private volatile @Nullable StorageBackend backend;
    private volatile @Nullable StorageSettings settings;
    private volatile State state = State.LOCKED;
    private volatile String lockReason = "storage not opened yet";

    public StorageManager(final Logger logger) {
        this.logger = logger;
    }

    /** Opens the configured backend (blocking). Returns false and enters {@link State#LOCKED} if it can't. */
    public boolean open(final StorageSettings newSettings) {
        this.settings = newSettings;
        final StorageBackend created = StorageBackends.create(newSettings.type(), newSettings, this.logger, false);
        try {
            created.open().join();
        } catch (final CompletionException e) {
            created.close();
            this.backend = null;
            this.state = State.LOCKED;
            this.lockReason = StorageException.reason(e);
            this.logger.error("Could not open " + newSettings.type().displayName() + " storage: " + this.lockReason
                + ". Mod checks are off until this is fixed and the plugin is reloaded. oModControl does not fall back to"
                + " another storage type, that would split the data.");
            return false;
        }
        this.backend = created;
        this.state = State.READY;
        this.lockReason = "";
        this.logger.info("Using " + newSettings.type().displayName() + " storage"
            + (newSettings.type() == StorageType.MYSQL ? " (" + newSettings.mysql().describe() + ")" : "") + ".");
        return true;
    }

    /**
     * Reload: reconnects if the settings changed or the storage is locked. Returns true if a
     * (re)open happened, so the caller reloads its data from the new backend.
     */
    public boolean reopen(final StorageSettings newSettings) {
        final StorageSettings current = this.settings;
        if (this.state == State.READY && current != null && current.sameConnection(newSettings)) {
            this.settings = newSettings;
            return false;
        }
        this.close();
        this.open(newSettings);
        return true;
    }

    /** Stays locked without opening anything, e.g. when the settings can't be read. */
    public void lock(final String reason) {
        this.close();
        this.lockReason = reason;
        this.logger.error("Storage not opened: " + reason + ". Mod checks are off until this is fixed and the plugin is reloaded.");
    }

    /** Finishes queued writes and closes the backend. */
    public void close() {
        final StorageBackend open = this.backend;
        if (open != null) {
            open.close();
            this.backend = null;
        }
        this.state = State.LOCKED;
        this.lockReason = "storage closed";
    }

    public State state() {
        return this.state;
    }

    /** Why the storage is locked (empty when it isn't). */
    public String lockReason() {
        return this.lockReason;
    }

    public boolean writable() {
        return this.state == State.READY;
    }

    public boolean locked() {
        return this.state == State.LOCKED;
    }

    /** The active settings, or null before the first open. */
    public @Nullable StorageSettings settings() {
        return this.settings;
    }

    /** The active backend. Throws when locked; check {@link #locked()} first. */
    public StorageBackend backend() {
        final StorageBackend open = this.backend;
        if (open == null) {
            throw new IllegalStateException("Storage is locked: " + this.lockReason);
        }
        return open;
    }

    /** Enters the migration write freeze. Only possible while ready. */
    public boolean freeze() {
        if (this.state != State.READY) {
            return false;
        }
        this.state = State.MIGRATING;
        return true;
    }

    public void unfreeze() {
        if (this.state == State.MIGRATING) {
            this.state = State.READY;
        }
    }

    /**
     * The active backend's table for a type. Writes are refused (a failed future) while a migration
     * runs or the storage is locked; services check {@link #writable()} first and tell the player,
     * this is the safety net.
     */
    public <R> Table<R> table(final RecordType<R> type) {
        final Table<R> table = this.backend().table(type);
        final StorageManager manager = this;
        return new Table<>() {
            @Override
            public RecordType<R> type() {
                return type;
            }

            @Override
            public CompletableFuture<Optional<R>> find(final Object... key) {
                return table.find(key);
            }

            @Override
            public CompletableFuture<List<R>> all() {
                return table.all();
            }

            @Override
            public CompletableFuture<List<R>> where(final String field, final Object value) {
                return table.where(field, value);
            }

            @Override
            public CompletableFuture<List<R>> newest(final String timeField, final int offset, final int limit) {
                return table.newest(timeField, offset, limit);
            }

            @Override
            public CompletableFuture<Void> put(final R record) {
                return manager.<Void>refused().orElseGet(() -> table.put(record));
            }

            @Override
            public CompletableFuture<Void> putAll(final List<R> records) {
                return manager.<Void>refused().orElseGet(() -> table.putAll(records));
            }

            @Override
            public CompletableFuture<Integer> remove(final Object... key) {
                return manager.<Integer>refused().orElseGet(() -> table.remove(key));
            }

            @Override
            public CompletableFuture<Integer> removeWhere(final String field, final Object value) {
                return manager.<Integer>refused().orElseGet(() -> table.removeWhere(field, value));
            }

            @Override
            public CompletableFuture<Integer> removeOlderThan(final String timeField, final long cutoff) {
                return manager.<Integer>refused().orElseGet(() -> table.removeOlderThan(timeField, cutoff));
            }

            @Override
            public CompletableFuture<Long> count() {
                return table.count();
            }
        };
    }

    /** A failed future when writes aren't allowed right now, otherwise empty. */
    private <T> Optional<CompletableFuture<T>> refused() {
        if (this.state == State.READY) {
            return Optional.empty();
        }
        return Optional.of(CompletableFuture.failedFuture(new StorageException(this.state == State.MIGRATING
            ? "a storage migration is running" : "the storage is locked: " + this.lockReason)));
    }
}
