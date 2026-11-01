package de.drhadrian.oModControl.modrinth;

/** Modrinth answers in their documented format, for tests in other packages. */
public final class ModrinthClientTestJson {

    private ModrinthClientTestJson() {
    }

    /** A version object of {@code project} whose primary file has {@code sha512}. */
    public static String version(final String id, final String project, final String number, final String sha512) {
        return ModrinthClientTest.versionJson(id, project, number, "2026-10-01T12:00:00Z", sha512);
    }
}
