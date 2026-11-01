package de.drhadrian.oModControl.pack;

import de.drhadrian.oModControl.storage.PackFileRecord;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The .mrpack format: what is written, what is read back, and what is refused. */
class MrpackTest {

    private static final Mrpack.Header HEADER = new Mrpack.Header("Our SMP", "Mods for the server", "1.0.3", "26.3", "0.17.2");

    static PackFileRecord file(final String project, final String folder, final String fileName, final String url, final String client) {
        return new PackFileRecord(project, project + " name", folder, "v-" + project, "1.2", fileName, url, "1".repeat(40), "2".repeat(128), 4321,
            client, false, 1);
    }

    @Test
    void aWrittenPackReadsBackTheSame() throws Exception {
        final byte[] bytes = Mrpack.write(HEADER, List.of(
            file("AANobbMI", "mods", "sodium.jar", "https://cdn.modrinth.com/data/AANobbMI/versions/x/sodium.jar", "required"),
            file("FaiTh", "resourcepacks", "Faithful 32x.zip", "https://cdn.modrinth.com/data/FaiTh/versions/y/Faithful%2032x.zip", "optional")));
        final Mrpack.Read read = Mrpack.read(new ByteArrayInputStream(bytes));
        assertEquals(new Mrpack.Header("Our SMP", "Mods for the server", "1.0.3", "26.3", "0.17.2"), read.header());
        assertEquals(2, read.files().size());
        final Mrpack.IndexFile sodium = read.files().stream().filter(f -> f.path().equals("mods/sodium.jar")).findFirst().orElseThrow();
        assertEquals("1".repeat(40), sodium.sha1());
        assertEquals("2".repeat(128), sodium.sha512());
        assertEquals(4321, sodium.size());
        assertEquals("required", sodium.client());
        assertEquals(List.of("https://cdn.modrinth.com/data/AANobbMI/versions/x/sodium.jar"), sodium.downloads());
        assertEquals("optional", read.files().stream().filter(f -> f.path().startsWith("resourcepacks/")).findFirst().orElseThrow().client());
        assertEquals(List.of(), read.overrides());
    }

    @Test
    void theIndexHasEveryFieldTheFormatAsksFor() throws Exception {
        final byte[] bytes = Mrpack.write(HEADER, List.of(file("A", "mods", "a.jar", "https://cdn.modrinth.com/a.jar", "required")));
        final String json = indexOf(bytes);
        for (final String field : List.of("\"formatVersion\": 1", "\"game\": \"minecraft\"", "\"versionId\": \"1.0.3\"", "\"name\": \"Our SMP\"",
            "\"fileSize\": 4321", "\"server\": \"unsupported\"", "\"minecraft\": \"26.3\"", "\"fabric-loader\": \"0.17.2\"")) {
            assertTrue(json.contains(field), field + " in " + json);
        }
    }

    private static String indexOf(final byte[] bytes) throws Exception {
        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new ByteArrayInputStream(bytes))) {
            final ZipEntry entry = zip.getNextEntry();
            assertEquals(Mrpack.INDEX, entry.getName());
            return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void theSameContentsGiveTheSameBytes() throws Exception {
        final List<PackFileRecord> files = List.of(file("B", "mods", "b.jar", "https://cdn.modrinth.com/b.jar", "required"),
            file("A", "mods", "a.jar", "https://cdn.modrinth.com/a.jar", "required"));
        assertArrayEquals(Mrpack.write(HEADER, files), Mrpack.write(HEADER, List.of(files.get(1), files.get(0))));
    }

    @Test
    void downloadsMustBeOnAHostModrinthAccepts() {
        final Mrpack.PackException e = assertThrows(Mrpack.PackException.class, () -> Mrpack.write(HEADER,
            List.of(file("A", "mods", "a.jar", "https://example.org/a.jar", "required"))));
        assertTrue(e.getMessage().contains("A name"), e.getMessage());
        assertThrows(Mrpack.PackException.class, () -> Mrpack.write(HEADER,
            List.of(file("A", "mods", "a.jar", "http://cdn.modrinth.com/a.jar", "required"))), "https only");
        assertThrows(Mrpack.PackException.class, () -> Mrpack.write(HEADER,
            List.of(file("A", "mods", "../a.jar", "https://cdn.modrinth.com/a.jar", "required"))), "no escaping the instance");
    }

    @Test
    void aLoaderVersionIsNeeded() {
        final Mrpack.PackException e = assertThrows(Mrpack.PackException.class, () -> Mrpack.write(
            new Mrpack.Header("Our SMP", "", "1.0.0", "26.3", ""), List.of()));
        assertTrue(e.getMessage().contains("pack.fabric-loader"));
    }

    @Test
    void unsafePathsAreRecognised() {
        assertTrue(Mrpack.safePath("mods/sodium.jar"));
        assertTrue(Mrpack.safePath("resourcepacks/Faithful 32x.zip"));
        for (final String bad : List.of("", "/etc/passwd", "\\x", "C:/x", "c:\\x", "mods/../x", "./x", "mods//x", "mods/a:b", "mods/x\n")) {
            assertFalse(Mrpack.safePath(bad), bad);
        }
    }

    private static byte[] zip(final String index, final String... otherEntries) throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            if (index != null) {
                zip.putNextEntry(new ZipEntry(Mrpack.INDEX));
                zip.write(index.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            for (final String name : otherEntries) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(1);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @Test
    void readingRefusesWhatIsntAModrinthPack() throws Exception {
        assertThrows(Mrpack.PackException.class, () -> Mrpack.read(new ByteArrayInputStream("not a zip".getBytes())));
        assertThrows(Mrpack.PackException.class, () -> Mrpack.read(new ByteArrayInputStream(zip(null, "other.txt"))));
        assertThrows(Mrpack.PackException.class, () -> Mrpack.read(new ByteArrayInputStream(zip("{\"formatVersion\":2,\"game\":\"minecraft\",\"files\":[]}"))));
        assertThrows(Mrpack.PackException.class, () -> Mrpack.read(new ByteArrayInputStream(zip("{\"formatVersion\":1,\"game\":\"terraria\",\"files\":[]}"))));
        assertThrows(Mrpack.PackException.class, () -> Mrpack.read(new ByteArrayInputStream(zip("[]"))));
    }

    @Test
    void readingSkipsUnsafeEntriesAndListsOverrides() throws Exception {
        final String hash = "3".repeat(128);
        final String index = "{\"formatVersion\":1,\"game\":\"minecraft\",\"versionId\":\"2\",\"name\":\"X\",\"dependencies\":{\"minecraft\":\"26.3\"},"
            + "\"files\":[{\"path\":\"../../evil.jar\",\"hashes\":{\"sha1\":\"a\",\"sha512\":\"" + hash + "\"},\"downloads\":[],\"fileSize\":1},"
            + "{\"path\":\"mods/ok.jar\",\"hashes\":{\"sha512\":\"" + hash.toUpperCase() + "\"},\"downloads\":[\"https://cdn.modrinth.com/ok.jar\"],"
            + "\"env\":{\"client\":\"unsupported\",\"server\":\"required\"},\"fileSize\":7},"
            + "{\"path\":\"mods/nohash.jar\",\"hashes\":{},\"downloads\":[],\"fileSize\":1}]}";
        final Mrpack.Read read = Mrpack.read(new ByteArrayInputStream(zip(index, "overrides/config/x.json", "client-overrides/mods/extra.jar")));
        assertEquals(1, read.files().size());
        assertEquals("mods/ok.jar", read.files().getFirst().path());
        assertEquals(hash, read.files().getFirst().sha512(), "in lower case");
        assertEquals("unsupported", read.files().getFirst().client());
        assertEquals(List.of("overrides/config/x.json", "client-overrides/mods/extra.jar"), read.overrides());
        assertEquals("", read.header().fabricLoader());
    }

    @Test
    void fileNamesAreSafe() {
        assertEquals("our-smp-1.0.3.mrpack", Mrpack.fileName("Our SMP!", "1.0.3"));
        assertEquals("modpack-1.0.0.mrpack", Mrpack.fileName("???", "1.0.0"));
        assertFalse(Mrpack.fileName("x", "1.0.0/../..").contains("/"), "the version can't add folders");
    }
}
