package de.drhadrian.oModControl.check;

import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.protocol.Protocol;
import de.drhadrian.oModControl.protocol.ProtocolException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One connection's conversation: the happy path and every way a client can break it. */
class SessionTest {

    private static final byte[] HELLO = Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3"));
    private static final String HASH = "c".repeat(128);

    private static Entry mod(final String id) {
        return new Entry(Entry.Kind.MOD, id, "1", id + ".jar", HASH, "");
    }

    private static byte[] nonceOf(final Optional<Protocol.Message> answer) {
        return assertInstanceOf(Protocol.Challenge.class, answer.orElseThrow()).nonce();
    }

    @Test
    void helloChallengeAndAReportInParts() throws Exception {
        final Session session = new Session(0);
        final Optional<Protocol.Message> challenge = session.receive(HELLO, 7);
        assertEquals(7, ((Protocol.Challenge) challenge.orElseThrow()).ruleVersion());
        final byte[] nonce = nonceOf(challenge);
        assertTrue(session.receive(Protocol.encode(new Protocol.Report(nonce, 1, 2, List.of(mod("b")))), 7).isEmpty());
        assertFalse(session.report().isDone(), "waits for every part, in any order");
        session.receive(Protocol.encode(new Protocol.Report(nonce, 0, 2, List.of(mod("a")))), 7);
        assertEquals(List.of(mod("a"), mod("b")), session.report().get(), "parts in part order");
        assertEquals("0.1.0", session.hello().companion());
    }

    @Test
    void eachChallengeIsNew() {
        assertFalse(java.util.Arrays.equals(nonceOf(new Session(0).receive(HELLO, 1)), nonceOf(new Session(0).receive(HELLO, 1))));
    }

    private static String failure(final Session session) {
        final ExecutionException e = assertThrows(ExecutionException.class, () -> session.report().get());
        return assertInstanceOf(ProtocolException.class, e.getCause()).getMessage();
    }

    @Test
    void aReportWithTheWrongCodeFails() {
        final Session session = new Session(0);
        session.receive(HELLO, 1);
        session.receive(Protocol.encode(new Protocol.Report(new byte[16], 0, 1, List.of())), 1);
        assertTrue(failure(session).contains("wrong code"));
    }

    @Test
    void aReportBeforeTheHelloFails() {
        final Session session = new Session(0);
        session.receive(Protocol.encode(new Protocol.Report(new byte[16], 0, 1, List.of())), 1);
        assertTrue(failure(session).contains("before the hello"));
    }

    @Test
    void duplicatePartsAndMixedReportsFail() {
        Session session = new Session(0);
        byte[] nonce = nonceOf(session.receive(HELLO, 1));
        session.receive(Protocol.encode(new Protocol.Report(nonce, 0, 2, List.of())), 1);
        session.receive(Protocol.encode(new Protocol.Report(nonce, 0, 2, List.of())), 1);
        assertTrue(failure(session).contains("twice"));

        session = new Session(0);
        nonce = nonceOf(session.receive(HELLO, 1));
        session.receive(Protocol.encode(new Protocol.Report(nonce, 0, 2, List.of())), 1);
        session.receive(Protocol.encode(new Protocol.Report(nonce, 0, 3, List.of())), 1);
        assertTrue(failure(session).contains("different reports"));
    }

    @Test
    void serverMessagesFromTheClientAndGarbageFail() {
        final Session session = new Session(0);
        session.receive(Protocol.encode(new Protocol.Challenge(new byte[16], 1)), 1);
        assertTrue(failure(session).contains("challenge"));
        final Session garbage = new Session(0);
        garbage.receive(new byte[]{1, 2, 3, 4}, 1);
        assertTrue(garbage.report().isCompletedExceptionally());
    }

    @Test
    void aSecondHelloFails() {
        final Session session = new Session(0);
        session.receive(HELLO, 1);
        assertTrue(session.receive(HELLO, 1).isEmpty());
        assertTrue(failure(session).contains("second hello"));
    }

    @Test
    void tooManyEntriesOverAllPartsFail() {
        final Session session = new Session(0);
        final byte[] nonce = nonceOf(session.receive(HELLO, 1));
        final List<Entry> full = java.util.stream.IntStream.range(0, Protocol.MAX_ENTRIES_PER_PART).mapToObj(i -> mod("m" + i)).toList();
        for (int part = 0; part < Protocol.MAX_PARTS; part++) {
            session.receive(Protocol.encode(new Protocol.Report(nonce, part, Protocol.MAX_PARTS, full)), 1);
        }
        assertTrue(failure(session).contains("entries"), "at most " + Session.MAX_ENTRIES + " entries");
    }

    @Test
    void afterTheEndEverythingIsIgnored() throws Exception {
        final Session session = new Session(0);
        final byte[] nonce = nonceOf(session.receive(HELLO, 1));
        session.receive(Protocol.encode(new Protocol.Report(nonce, 0, 1, List.of(mod("a")))), 1);
        assertTrue(session.receive(HELLO, 1).isEmpty());
        assertEquals(List.of(mod("a")), session.report().get(), "still the finished report");
    }
}
