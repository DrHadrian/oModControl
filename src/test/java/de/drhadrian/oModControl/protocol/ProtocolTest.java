package de.drhadrian.oModControl.protocol;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The wire format: every message survives a round trip, and malformed or hostile input is rejected. */
class ProtocolTest {

    private static final String HASH = "ab".repeat(64);
    private static final byte[] NONCE = new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};

    private static Entry mod(final String id) {
        return new Entry(Entry.Kind.MOD, id, "1.2.3+build", id + "-1.2.3.jar", HASH, "");
    }

    @Test
    void helloRoundTrip() throws ProtocolException {
        final Protocol.Hello hello = new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3");
        assertEquals(hello, Protocol.decode(Protocol.encode(hello)));
    }

    @Test
    void challengeRoundTrip() throws ProtocolException {
        final Protocol.Challenge decoded = (Protocol.Challenge) Protocol.decode(Protocol.encode(new Protocol.Challenge(NONCE, 42L)));
        assertArrayEquals(NONCE, decoded.nonce());
        assertEquals(42L, decoded.ruleVersion());
    }

    @Test
    void reportRoundTripWithEveryKindOfEntry() throws ProtocolException {
        final List<Entry> entries = List.of(
            mod("sodium"),
            new Entry(Entry.Kind.MOD, "fabric-api-base", "0.4.0", "", null, "fabric-api"),
            new Entry(Entry.Kind.RESOURCE_PACK, "Faithful 32x.zip", "", "Faithful 32x.zip", HASH, ""),
            new Entry(Entry.Kind.SHADER_PACK, "ComplementaryReimagined_r5.5.zip", "", "ComplementaryReimagined_r5.5.zip", HASH, ""),
            new Entry(Entry.Kind.MOD, "ümlaut-mod", "1", "ümlaut.jar", HASH, ""));
        final Protocol.Report decoded = (Protocol.Report) Protocol.decode(Protocol.encode(new Protocol.Report(NONCE, 1, 3, entries)));
        assertArrayEquals(NONCE, decoded.nonce());
        assertEquals(1, decoded.part());
        assertEquals(3, decoded.parts());
        assertEquals(entries, decoded.entries());
        assertTrue(decoded.entries().get(1).nested());
    }

    @Test
    void verdictRoundTrip() throws ProtocolException {
        final Protocol.Verdict verdict = new Protocol.Verdict(Protocol.Result.FIX, 7L, 1_800_000_000_000L, "https://modrinth.com/modpack/x",
            List.of(new Protocol.Action(Protocol.ActionType.INSTALL, true, "Sodium", "AANobbMI", "abc123", "https://cdn.modrinth.com/x.jar", HASH,
                    "sodium.jar"),
                new Protocol.Action(Protocol.ActionType.DISABLE, true, "Some Cheat", "", "", "", HASH, "cheat.jar")));
        assertEquals(verdict, Protocol.decode(Protocol.encode(verdict)));
    }

    @Test
    void aFullPartFitsIntoOneClientMessage() {
        final List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < Protocol.MAX_ENTRIES_PER_PART; i++) {
            entries.add(mod("some-typical-mod-id-" + i));
        }
        final int size = Protocol.encode(new Protocol.Report(NONCE, 0, 1, entries)).length;
        assertTrue(size <= Protocol.MAX_CLIENT_MESSAGE, size + " bytes");
    }

    @Test
    void otherVersionsAreRejected() {
        final byte[] data = Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3"));
        data[2] = 9; // version low byte
        final ProtocolException e = assertThrows(ProtocolException.class, () -> Protocol.decode(data));
        assertTrue(e.getMessage().contains("protocol version"), e.getMessage());
    }

    @Test
    void truncatedMessagesAreRejected() {
        final byte[] data = Protocol.encode(new Protocol.Report(NONCE, 0, 1, List.of(mod("sodium"))));
        for (int length = 0; length < data.length; length++) {
            final byte[] cut = Arrays.copyOf(data, length);
            assertThrows(ProtocolException.class, () -> Protocol.decode(cut), "cut at " + length);
        }
    }

    @Test
    void leftoverBytesAreRejected() {
        final byte[] data = Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3"));
        assertThrows(ProtocolException.class, () -> Protocol.decode(Arrays.copyOf(data, data.length + 1)));
    }

    @Test
    void unknownTypesAndKindsAreRejected() {
        final byte[] data = Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3"));
        data[0] = 99;
        assertThrows(ProtocolException.class, () -> Protocol.decode(data));
        final byte[] report = Protocol.encode(new Protocol.Report(NONCE, 0, 1, List.of(mod("sodium"))));
        report[3 + 16 + 1 + 1 + 2] = 7; // the first entry's kind
        assertThrows(ProtocolException.class, () -> Protocol.decode(report));
    }

    @Test
    void oversizedMessagesAndCountsAreRejected() {
        final byte[] huge = new byte[Protocol.MAX_CLIENT_MESSAGE + 1];
        huge[0] = Protocol.REPORT;
        huge[2] = (byte) Protocol.VERSION;
        assertThrows(ProtocolException.class, () -> Protocol.decode(huge));

        final ByteBuffer tooMany = ByteBuffer.allocate(3 + 16 + 4);
        tooMany.put(Protocol.REPORT).putShort(Protocol.VERSION).put(NONCE).put((byte) 0).put((byte) 1)
            .putShort((short) (Protocol.MAX_ENTRIES_PER_PART + 1));
        assertThrows(ProtocolException.class, () -> Protocol.decode(tooMany.array()));

        final ByteBuffer badPart = ByteBuffer.allocate(3 + 16 + 4);
        badPart.put(Protocol.REPORT).putShort(Protocol.VERSION).put(NONCE).put((byte) 3).put((byte) 2).putShort((short) 0);
        assertThrows(ProtocolException.class, () -> Protocol.decode(badPart.array()), "part 3 of 2");
    }

    @Test
    void textsOverTheirLimitOrWithControlCharactersAreRejected() {
        final ByteBuffer longText = ByteBuffer.allocate(3 + 2 + 600);
        longText.put(Protocol.HELLO).putShort(Protocol.VERSION).putShort((short) 600).put(new byte[600]);
        assertThrows(ProtocolException.class, () -> Protocol.decode(longText.array()));

        final byte[] data = Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3"));
        data[5] = 0x07; // a control character in the first text
        assertThrows(ProtocolException.class, () -> Protocol.decode(data));
    }

    @Test
    void packsNeedAHashAndEntriesAnId() {
        final ByteBuffer pack = ByteBuffer.allocate(64);
        pack.put(Protocol.REPORT).putShort(Protocol.VERSION).put(NONCE).put((byte) 0).put((byte) 1).putShort((short) 1)
            .put((byte) Entry.Kind.RESOURCE_PACK.ordinal()).putShort((short) 1).put((byte) 'x').putShort((short) 0).putShort((short) 0)
            .put((byte) 0).putShort((short) 0);
        assertThrows(ProtocolException.class, () -> Protocol.decode(Arrays.copyOf(pack.array(), pack.position())));
    }

    @Test
    void invalidHashesCantBeBuilt() {
        assertThrows(IllegalArgumentException.class, () -> new Entry(Entry.Kind.MOD, "x", "1", "x.jar", "not-a-hash", ""));
        assertEquals(HASH, new Entry(Entry.Kind.MOD, "x", "1", "x.jar", HASH.toUpperCase(), "").sha512(), "stored in lower case");
        assertInstanceOf(byte[].class, mod("x").hashBytes());
    }
}
