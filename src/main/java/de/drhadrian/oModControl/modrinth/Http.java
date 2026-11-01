package de.drhadrian.oModControl.modrinth;

import java.util.concurrent.CompletableFuture;

/** Talks to Modrinth's API (HTTPS in the plugin, a fake in tests). */
public interface Http extends AutoCloseable {

    /** An answer: its HTTP status and its body as text. */
    record Response(int status, String body) {
    }

    /** GET {@code path} (below the API base, with its query). Fails with a {@link ModrinthException} when Modrinth can't be reached. */
    CompletableFuture<Response> get(String path);

    /** POST {@code json} to {@code path}. */
    CompletableFuture<Response> post(String path, String json);

    @Override
    void close();
}
