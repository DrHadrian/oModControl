package de.drhadrian.oModControl.support;

import de.drhadrian.oModControl.Main;
import de.drhadrian.oModControl.check.CheckSettings;
import de.drhadrian.oModControl.modrinth.FakeHttp;
import de.drhadrian.oModControl.modrinth.Http;

/** The real plugin, with a fake Modrinth: tests never reach the internet. */
public class TestMain extends Main {

    /** Answers every Modrinth request; by default Modrinth knows nothing ({} and []). */
    private final FakeHttp http = new FakeHttp((request, body) -> new Http.Response(200, request.startsWith("POST") ? "{}" : "[]"));

    @Override
    protected Http createModrinthHttp(final CheckSettings settings) {
        return this.http;
    }

    public FakeHttp http() {
        return this.http;
    }
}
