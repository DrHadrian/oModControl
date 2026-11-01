package de.drhadrian.oModControl.modrinth;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;

/** Answers requests with a function of (method + path, body); records every request. */
public final class FakeHttp implements Http {

    public final List<String> requests = new ArrayList<>();
    public final List<String> bodies = new ArrayList<>();
    private volatile BiFunction<String, String, Response> answer;
    private volatile boolean down;

    public FakeHttp(final BiFunction<String, String, Response> answer) {
        this.answer = answer;
    }

    public void answer(final BiFunction<String, String, Response> newAnswer) {
        this.answer = newAnswer;
    }

    /** Modrinth unreachable: every request fails. */
    public void down(final boolean isDown) {
        this.down = isDown;
    }

    private CompletableFuture<Response> handle(final String request, final String body) {
        synchronized (this) {
            this.requests.add(request);
            this.bodies.add(body);
        }
        if (this.down) {
            return CompletableFuture.failedFuture(new CompletionException(new ModrinthException("Modrinth can't be reached")));
        }
        return CompletableFuture.completedFuture(this.answer.apply(request, body));
    }

    @Override
    public CompletableFuture<Response> get(final String path) {
        return this.handle("GET " + path, "");
    }

    @Override
    public CompletableFuture<Response> post(final String path, final String json) {
        return this.handle("POST " + path, json);
    }

    @Override
    public void close() {
    }
}
