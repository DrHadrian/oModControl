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
    /** The tokens forms were sent with. */
    public final List<String> tokens = new ArrayList<>();
    /** The parts of every form sent. */
    public final List<List<Part>> forms = new ArrayList<>();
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

    /** Recorded as "POST path" with the text of the {@code data} part as body. */
    @Override
    public CompletableFuture<Response> postForm(final String path, final String token, final List<Part> parts) {
        synchronized (this) {
            this.tokens.add(token);
            this.forms.add(List.copyOf(parts));
        }
        final String data = parts.stream().filter(p -> p.name().equals("data")).findFirst()
            .map(p -> new String(p.body(), java.nio.charset.StandardCharsets.UTF_8)).orElse("");
        return this.handle("POST " + path, data);
    }

    @Override
    public void close() {
    }
}
