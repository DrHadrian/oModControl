package de.drhadrian.oModControl.check;

import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.protocol.Protocol;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Reports and actions survive being stored as text; damaged lines are skipped. */
class ReportCodecTest {

    @Test
    void entriesRoundTrip() {
        final List<Entry> entries = List.of(
            new Entry(Entry.Kind.MOD, "sodium", "0.7.2", "sodium.jar", "a".repeat(128), ""),
            new Entry(Entry.Kind.MOD, "fabric-api-base", "0.4", "", null, "fabric-api"),
            new Entry(Entry.Kind.SHADER_PACK, "Complementary.zip", "", "Complementary.zip", "b".repeat(128), ""));
        assertEquals(entries, ReportCodec.readEntries(ReportCodec.entries(entries)));
    }

    @Test
    void actionsRoundTripWithoutTheirDownloadDetails() {
        final List<Protocol.Action> actions = List.of(
            new Protocol.Action(Protocol.ActionType.INSTALL, true, "Sodium\twith tab", "AANobbMI", "v", "https://x", "c".repeat(128), "s.jar"),
            new Protocol.Action(Protocol.ActionType.RECOMMEND, false, "Iris", "", "", "", "", ""));
        assertEquals(List.of(new ReportCodec.StoredAction(Protocol.ActionType.INSTALL, true, "Sodium with tab", "AANobbMI", "s.jar"),
            new ReportCodec.StoredAction(Protocol.ActionType.RECOMMEND, false, "Iris", "", "")), ReportCodec.readActions(ReportCodec.actions(actions)));
    }

    @Test
    void damagedLinesAreSkipped() {
        assertEquals(List.of(), ReportCodec.readEntries("mod\tonly-two\n\nunknown\ta\tb\tc\t\t\nmod\tx\t1\tx.jar\tnot-a-hash\t\n"));
        assertEquals(List.of(), ReportCodec.readActions("explode\ttrue\tx\t\t\n"));
        assertEquals(List.of(), ReportCodec.readEntries(""));
    }
}
