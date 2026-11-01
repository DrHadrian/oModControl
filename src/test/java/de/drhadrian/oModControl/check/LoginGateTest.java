package de.drhadrian.oModControl.check;

import com.destroystokyo.paper.ClientOption;
import com.destroystokyo.paper.profile.PlayerProfile;
import de.drhadrian.oModControl.modrinth.Http;
import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.protocol.Protocol;
import de.drhadrian.oModControl.storage.RecordType;
import de.drhadrian.oModControl.storage.ReportRecord;
import de.drhadrian.oModControl.storage.RuleRecord;
import de.drhadrian.oModControl.storage.SightingRecord;
import de.drhadrian.oModControl.storage.StateRecord;
import de.drhadrian.oModControl.support.PluginTestBase;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Logins end to end: the conversation with the client mod, the decision, the verdict and the disconnect. */
class LoginGateTest extends PluginTestBase {

    private static final String SODIUM = "AANobbMI";
    private static final String HASH = "d".repeat(128);
    private static final String OTHER = "e".repeat(128);

    /** A connection in the configuration phase that records what the server does with it. */
    private static final class Connection {
        final UUID id = UUID.randomUUID();
        final PlayerProfile profile;
        final List<Protocol.Message> sent = new ArrayList<>();
        @Nullable Component disconnected;
        String locale = "en_us";
        final PlayerConfigurationConnection proxy;

        Connection(final String name) {
            this.profile = Bukkit.createProfile(this.id, name);
            this.proxy = (PlayerConfigurationConnection) Proxy.newProxyInstance(PlayerConfigurationConnection.class.getClassLoader(),
                new Class<?>[]{PlayerConfigurationConnection.class}, (p, method, args) -> switch (method.getName()) {
                    case "getProfile" -> this.profile;
                    case "sendPluginMessage" -> {
                        assertEquals(Protocol.CHANNEL, args[1]);
                        this.sent.add(Protocol.decode((byte[]) args[2]));
                        yield null;
                    }
                    case "disconnect" -> {
                        this.disconnected = (Component) args[0];
                        yield null;
                    }
                    case "getClientOption" -> args[0] == ClientOption.LOCALE ? this.locale : null;
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == args[0];
                    case "toString" -> "Connection[" + this.profile.getName() + "]";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        }

        String reason() {
            return this.disconnected == null ? "" : PlainTextComponentSerializer.plainText().serialize(this.disconnected);
        }

        Protocol.@Nullable Verdict verdict() {
            return this.sent.stream().filter(Protocol.Verdict.class::isInstance).map(Protocol.Verdict.class::cast).findFirst().orElse(null);
        }
    }

    private LoginGate gate() {
        return this.plugin.gate();
    }

    @BeforeEach
    void quickTimeouts() throws Exception {
        this.plugin.configFile().set("check.timeout-seconds", 1);
        this.plugin.configFile().set("check.lookup-seconds", 1);
        this.plugin.configFile().set("check.report-only", false);
        this.plugin.reload();
    }

    /** The client mod's side: hello, then the report (in one part). */
    private void report(final Connection c, final Entry... entries) {
        this.gate().onPluginMessageReceived(Protocol.CHANNEL, c.proxy, Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3")));
        final Protocol.Challenge challenge = (Protocol.Challenge) c.sent.getLast();
        this.gate().onPluginMessageReceived(Protocol.CHANNEL, c.proxy, Protocol.encode(new Protocol.Report(challenge.nonce(), 0, 1, List.of(entries))));
    }

    private void login(final Connection c) {
        this.gate().onConfigure(new AsyncPlayerConnectionConfigureEvent(c.proxy));
    }

    private void rule(final String subject, final Decision decision) {
        this.plugin.storage().table(RecordType.RULES).put(new RuleRecord(subject, "Sodium", decision.configName(), null, 0, 0, null, "CONSOLE", 1))
            .join();
        this.plugin.storage().table(RecordType.STATE).put(new StateRecord(CheckService.RULE_VERSION, "4")).join();
        this.plugin.checks().load();
    }

    /** Modrinth knows {@link #HASH} as a Sodium file. */
    private void modrinthKnowsSodium() {
        this.plugin.http().answer((request, body) -> {
            if (request.equals("POST /version_files")) {
                return new Http.Response(200, body.contains(HASH) ? "{\"" + HASH + "\":" + de.drhadrian.oModControl.modrinth.ModrinthClientTestJson
                    .version("ver1", SODIUM, "0.7.2", HASH) + "}" : "{}");
            }
            return new Http.Response(200, "[]");
        });
    }

    private static Entry sodium() {
        return new Entry(Entry.Kind.MOD, "sodium", "0.7.2", "sodium.jar", HASH, "");
    }

    @Test
    void aPlayerWithAllowedModsIsLetIn() {
        this.modrinthKnowsSodium();
        this.rule("project:" + SODIUM, Decision.ALLOWED);
        final Connection c = new Connection("Steve");
        this.report(c, sodium(), new Entry(Entry.Kind.MOD, "minecraft", "26.3", "", null, ""));
        this.login(c);
        assertNull(c.disconnected, c.reason());
        assertEquals(Protocol.Result.OK, c.verdict().result());
        assertEquals(4, c.verdict().ruleVersion());
        assertEquals(0, this.gate().open(), "the conversation is cleaned up");
    }

    @Test
    void aPlayerWithoutTheClientModIsRefused() throws Exception {
        this.plugin.configFile().set("check.pack-url", "https://modrinth.com/modpack/our-smp");
        this.plugin.reload();
        final Connection c = new Connection("Vanilla");
        this.login(c);
        assertTrue(c.reason().contains("oModControl client mod"), c.reason());
        assertTrue(c.reason().contains("https://modrinth.com/modpack/our-smp"), c.reason());
        assertNull(c.verdict(), "nobody to send a verdict to");
        this.settle();
        assertEquals("missing", this.plugin.storage().table(RecordType.REPORTS).find(c.id).join().orElseThrow().result());
    }

    @Test
    void unlistedModsAreBlockedByDefaultAndSaidWhatToRemove() {
        this.modrinthKnowsSodium();
        final Connection c = new Connection("Steve");
        this.report(c, sodium());
        this.login(c);
        assertEquals(Protocol.Result.FIX, c.verdict().result());
        assertEquals(Protocol.ActionType.DISABLE, c.verdict().actions().getFirst().type());
        assertTrue(c.reason().contains("Remove sodium"), c.reason());
    }

    @Test
    void theReasonIsInTheClientsLanguage() {
        final Connection c = new Connection("Stefan");
        c.locale = "de_de";
        this.report(c, new Entry(Entry.Kind.MOD, "homemade", "1", "homemade.jar", OTHER, ""));
        this.login(c);
        assertTrue(c.reason().contains("homemade entfernen"), c.reason());
    }

    @Test
    void requiredModsAreListed() {
        this.rule("project:" + SODIUM, Decision.REQUIRED);
        final Connection c = new Connection("Alex");
        this.report(c);
        this.login(c);
        assertEquals(Protocol.ActionType.INSTALL, c.verdict().actions().getFirst().type());
        assertTrue(c.reason().contains("Install Sodium"), c.reason());
    }

    @Test
    void reportOnlyLetsEveryoneInButStillRecords() throws Exception {
        this.plugin.configFile().set("check.report-only", true);
        this.plugin.reload();
        final Connection c = new Connection("Steve");
        this.report(c, new Entry(Entry.Kind.MOD, "homemade", "1", "homemade.jar", OTHER, ""));
        this.login(c);
        assertNull(c.disconnected);
        assertEquals(Protocol.Result.OK, c.verdict().result(), "the client is told it may join");
        assertFalse(c.verdict().actions().getFirst().required(), "and what would be needed, as a suggestion");
        final Connection vanilla = new Connection("Vanilla");
        this.login(vanilla);
        assertNull(vanilla.disconnected);
        this.settle();
        final ReportRecord report = this.plugin.storage().table(RecordType.REPORTS).find(c.id).join().orElseThrow();
        assertEquals("fix", report.result(), "what would have happened");
    }

    @Test
    void whatPlayersAreSeenWithIsSavedForTheQueue() {
        final Connection c = new Connection("Steve");
        this.report(c, new Entry(Entry.Kind.MOD, "homemade", "1", "homemade.jar", OTHER, ""),
            new Entry(Entry.Kind.MOD, "fabricloader", "0.17.2", "", null, ""));
        this.login(c);
        this.settle();
        final List<SightingRecord> seen = this.plugin.storage().table(RecordType.SIGHTINGS).where("player", c.id).join();
        assertEquals(1, seen.size(), "built-in mods aren't saved: " + seen);
        assertEquals("file:" + OTHER, seen.getFirst().subject());
        assertEquals("homemade", seen.getFirst().modId());
        assertNotNull(this.plugin.checks().files().file(OTHER), "what Modrinth said is remembered");
        assertFalse(this.plugin.checks().files().file(OTHER).onModrinth());
    }

    @Test
    void whenModrinthIsDownUnknownFilesAreLetIn() {
        this.plugin.http().down(true);
        final Connection c = new Connection("Steve");
        this.report(c, new Entry(Entry.Kind.MOD, "homemade", "1", "homemade.jar", OTHER, ""));
        this.login(c);
        assertNull(c.disconnected, c.reason());
        assertEquals(Protocol.Result.OK, c.verdict().result());
        assertNull(this.plugin.checks().files().file(OTHER), "asked again next time");
    }

    @Test
    void aBrokenReportIsRefused() {
        final Connection c = new Connection("Cheater");
        this.gate().onPluginMessageReceived(Protocol.CHANNEL, c.proxy, Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3")));
        this.gate().onPluginMessageReceived(Protocol.CHANNEL, c.proxy, Protocol.encode(new Protocol.Report(new byte[16], 0, 1, List.of())));
        this.login(c);
        assertTrue(c.reason().contains("couldn't be checked"), c.reason());
    }

    @Test
    void aClientThatStopsHalfwayIsRefused() {
        final Connection c = new Connection("Slow");
        this.gate().onPluginMessageReceived(Protocol.CHANNEL, c.proxy, Protocol.encode(new Protocol.Hello("0.1.0", "fabric", "0.17.2", "26.3")));
        this.login(c);
        assertTrue(c.reason().contains("couldn't be checked"), c.reason());
    }

    @Test
    void exemptPlayersAreLetInButStillChecked() {
        final Connection c = new Connection("Exempt");
        this.plugin.checks().exemption(c.id, new de.drhadrian.oModControl.storage.ExemptionRecord(c.id, "Exempt", System.currentTimeMillis() + 60_000,
            null, "#oModControl", "", 0));
        this.report(c, new Entry(Entry.Kind.MOD, "homemade", "1", "homemade.jar", OTHER, ""));
        this.login(c);
        assertNull(c.disconnected, c.reason());
        assertFalse(c.verdict().actions().getFirst().required(), "told what would be needed");
        this.settle();
        assertEquals("fix", this.plugin.storage().table(RecordType.REPORTS).find(c.id).join().orElseThrow().result());

        final Connection late = new Connection("Late");
        this.plugin.checks().exemption(late.id, new de.drhadrian.oModControl.storage.ExemptionRecord(late.id, "Late", System.currentTimeMillis() - 1,
            null, "#oModControl", "", 0));
        this.login(late);
        assertTrue(late.reason().contains("oModControl client mod"), "an ended exemption counts for nothing");
    }

    @Test
    void withoutStorageNobodyIsChecked() {
        this.plugin.storage().lock("test");
        this.plugin.checks().load();
        final Connection c = new Connection("Steve");
        this.login(c);
        assertNull(c.disconnected);
    }
}
