package de.drhadrian.oModControl.check;

import de.drhadrian.oModControl.protocol.Entry;
import de.drhadrian.oModControl.protocol.Protocol;
import de.drhadrian.oModControl.storage.FileRecord;
import de.drhadrian.oModControl.storage.RuleRecord;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules engine: every path from a reported entry to an outcome, and the overall result. */
class CheckerTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final String SODIUM = "AANobbMI";
    private static final String IRIS = "YL57xq9U";

    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, FileRecord> files = new HashMap<>();
    private final List<RuleRecord> rules = new ArrayList<>();
    private final Map<String, String> modrinthVersions = new HashMap<>();
    private final Map<String, Checker.Install> installs = new HashMap<>();
    private Unlisted unlistedMods = Unlisted.BLOCK;
    private Unlisted unlistedPacks = Unlisted.ALLOW;

    private static String hash(final int n) {
        return String.format("%0128x", n);
    }

    /** A mod file the client reports, known to Modrinth as part of {@code project}, published at {@code published}. */
    private Entry modrinthMod(final int n, final String modId, final String project, final long published) {
        final Entry entry = new Entry(Entry.Kind.MOD, modId, "1." + n, modId + ".jar", hash(n), "");
        this.files.put(hash(n), new FileRecord(hash(n), true, project, "ver" + n, "1." + n, "release", published, modId, "1." + n, modId + ".jar", 1));
        this.entries.add(entry);
        return entry;
    }

    /** A mod file Modrinth doesn't know. */
    private Entry unknownMod(final int n, final String modId, final String version) {
        final Entry entry = new Entry(Entry.Kind.MOD, modId, version, modId + ".jar", hash(n), "");
        this.files.put(hash(n), new FileRecord(hash(n), false, null, null, "", "", 0, modId, version, modId + ".jar", 1));
        this.entries.add(entry);
        return entry;
    }

    private void rule(final String subject, final Decision decision) {
        this.rules.add(new RuleRecord(subject, subject, decision.configName(), null, 0, 0, null, "CONSOLE", 1));
    }

    private Checker.Evaluation evaluate() {
        return Checker.evaluate(new Checker.Input(this.entries, this.files, RuleSet.of(3, this.rules), this.modrinthVersions, this.installs,
            Map.of(SODIUM, "Sodium", IRIS, "Iris Shaders"), this.unlistedMods, this.unlistedPacks, NOW, ""));
    }

    @Test
    void nothingReportedAndNoRulesIsFine() {
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result());
        assertEquals(List.of(), e.actions());
    }

    @Test
    void builtInMods() {
        this.entries.add(new Entry(Entry.Kind.MOD, "minecraft", "26.3", "", null, ""));
        this.entries.add(new Entry(Entry.Kind.MOD, "fabricloader", "0.17.2", "", null, ""));
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result());
        assertEquals(Checker.Source.BUILT_IN, e.findings().getFirst().source());
        assertNull(e.findings().getFirst().subject());
    }

    @Test
    void theClientModItselfIsAlwaysAllowed() {
        this.unknownMod(4, Checker.COMPANION, "0.1.0");
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result(), "never blocked as unlisted, though unlisted mods are blocked");
        assertEquals(Checker.Source.BUILT_IN, e.findings().getFirst().source());
        assertEquals(List.of(), e.unlisted(), "and never queued");
        this.rule("file:" + hash(4), Decision.BLOCKED);
        assertEquals(Protocol.Result.OK, this.evaluate().result(), "no rule can lock players out by blocking it");
    }

    @Test
    void aModWithoutFileThatIsntBuiltInIsUnlisted() {
        this.entries.add(new Entry(Entry.Kind.MOD, "sneaky", "1", "", null, ""));
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        assertEquals(List.of("mod:sneaky"), e.unlisted());
    }

    @Test
    void nestedModsAreCoveredByTheirJarUnlessBlocked() {
        this.modrinthMod(1, "fabric-api", "P7dR8mSH", 1);
        this.rule("project:P7dR8mSH", Decision.ALLOWED);
        this.entries.add(new Entry(Entry.Kind.MOD, "fabric-api-base", "0.4", "", null, "fabric-api"));
        assertEquals(Protocol.Result.OK, this.evaluate().result());
        assertEquals(Checker.Source.NESTED, this.evaluate().findings().get(1).source());

        this.rule("mod:fabric-api-base", Decision.BLOCKED);
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        assertEquals(Checker.Outcome.DISABLE, e.findings().get(1).outcome());
    }

    @Test
    void projectRulesDecide() {
        this.modrinthMod(1, "sodium", SODIUM, 1);
        this.rule("project:" + SODIUM, Decision.ALLOWED);
        assertEquals(Protocol.Result.OK, this.evaluate().result());

        this.rules.clear();
        this.rule("project:" + SODIUM, Decision.BLOCKED);
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        final Protocol.Action action = e.actions().getFirst();
        assertEquals(Protocol.ActionType.DISABLE, action.type());
        assertEquals("Sodium", action.name(), "the project's title");
        assertEquals(hash(1), action.sha512());
        assertEquals("sodium.jar", action.fileName());
    }

    @Test
    void aFileRuleWinsOverTheProjectRule() {
        this.modrinthMod(1, "sodium", SODIUM, 1);
        this.rule("project:" + SODIUM, Decision.BLOCKED);
        this.rule("file:" + hash(1), Decision.ALLOWED);
        assertEquals(Protocol.Result.OK, this.evaluate().result());
    }

    @Test
    void unlistedModsFollowTheSetting() {
        this.modrinthMod(1, "sodium", SODIUM, 1);
        this.unknownMod(2, "homemade", "1.0");
        Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result(), "block is the default");
        assertEquals(List.of("project:" + SODIUM, "file:" + hash(2)), e.unlisted(), "Modrinth files queue by project, others by file");

        this.unlistedMods = Unlisted.ALLOW;
        e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result());
        assertEquals(2, e.unlisted().size(), "still in the queue");
    }

    @Test
    void unlistedPacksHaveTheirOwnSetting() {
        this.entries.add(new Entry(Entry.Kind.RESOURCE_PACK, "Faithful.zip", "", "Faithful.zip", hash(5), ""));
        this.files.put(hash(5), new FileRecord(hash(5), false, null, null, "", "", 0, "", "", "Faithful.zip", 1));
        assertEquals(Protocol.Result.OK, this.evaluate().result(), "packs default to allow");
        this.unlistedPacks = Unlisted.BLOCK;
        assertEquals(Protocol.Result.FIX, this.evaluate().result());
        this.unlistedPacks = Unlisted.ALLOW;
        this.rule("file:" + hash(5), Decision.BLOCKED);
        assertEquals(Protocol.Result.FIX, this.evaluate().result(), "a blocked pack, e.g. an X-ray pack");
    }

    @Test
    void modRulesCoverFilesThatArentOnModrinth() {
        this.unknownMod(2, "nrc-cosmetics", "1.0");
        this.rule("mod:nrc-cosmetics", Decision.ALLOWED);
        assertEquals(Protocol.Result.OK, this.evaluate().result());
    }

    @Test
    void aModifiedCopyOfAModrinthFileIsRefused() {
        this.modrinthVersions.put("sodium@0.7.2", SODIUM);
        this.unknownMod(2, "sodium", "0.7.2");
        this.rule("mod:sodium", Decision.ALLOWED);
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.BLOCKED, e.result(), "same mod id and version as a Modrinth file, but another hash");
        assertEquals(Checker.Source.TAMPERED, e.findings().getFirst().source());

        this.rule("file:" + hash(2), Decision.ALLOWED);
        assertEquals(Protocol.Result.OK, this.evaluate().result(), "staff can allow that exact file");
    }

    @Test
    void aCustomBuildWithAnotherVersionIsOnlyUnlisted() {
        this.modrinthVersions.put("sodium@0.7.2", SODIUM);
        this.unknownMod(2, "sodium", "0.7.2-custom");
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        assertEquals(Checker.Source.UNLISTED, e.findings().getFirst().source());
    }

    @Test
    void filesThatCouldntBeLookedUpAreLetIn() {
        this.entries.add(new Entry(Entry.Kind.MOD, "something", "1", "s.jar", hash(9), ""));
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result());
        assertEquals(Checker.Source.UNRESOLVED, e.findings().getFirst().source());
        assertEquals(List.of(), e.unlisted(), "queued only once it was looked up");
    }

    @Test
    void missingRequiredModsAreInstalled() {
        this.rule("project:" + SODIUM, Decision.REQUIRED);
        this.installs.put(SODIUM, new Checker.Install(SODIUM, "Sodium", "verX", "https://cdn.modrinth.com/sodium.jar", hash(7), "sodium-0.7.3.jar"));
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        assertEquals(List.of("project:" + SODIUM), e.missing());
        final Protocol.Action action = e.actions().getFirst();
        assertEquals(Protocol.ActionType.INSTALL, action.type());
        assertTrue(action.required());
        assertEquals("https://cdn.modrinth.com/sodium.jar", action.url());
        assertEquals(hash(7), action.sha512());

        this.modrinthMod(1, "sodium", SODIUM, 1);
        assertEquals(Protocol.Result.OK, this.evaluate().result(), "any version of the project satisfies it");
    }

    @Test
    void requiredModsWithoutDownloadInfoStillShowUp() {
        this.rule("mod:xaerominimap", Decision.REQUIRED);
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        assertEquals("", e.actions().getFirst().url());
        this.unknownMod(3, "xaerominimap", "25.0");
        this.unlistedMods = Unlisted.ALLOW;
        assertEquals(Protocol.Result.OK, this.evaluate().result());
    }

    @Test
    void recommendedModsAreOnlySuggested() {
        this.rule("project:" + IRIS, Decision.RECOMMENDED);
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result());
        assertEquals(Protocol.ActionType.RECOMMEND, e.actions().getFirst().type());
        assertFalse(e.actions().getFirst().required());
        assertEquals("project:" + IRIS, e.actions().getFirst().name(), "the rule's name");
    }

    @Test
    void tooOldVersionsMustBeUpdated() {
        this.modrinthMod(1, "sodium", SODIUM, 1_000);
        this.rules.add(new RuleRecord("project:" + SODIUM, "Sodium", "allowed", "verNew", 2_000, 0, null, "CONSOLE", 1));
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.FIX, e.result());
        assertEquals(Protocol.ActionType.UPDATE, e.actions().getFirst().type());
        assertTrue(e.actions().getFirst().required());
    }

    @Test
    void duringTheGracePeriodUpdatesAreOptional() {
        this.modrinthMod(1, "sodium", SODIUM, 1_000);
        this.rules.add(new RuleRecord("project:" + SODIUM, "Sodium", "allowed", "verNew", 2_000, NOW + 60_000, null, "CONSOLE", 1));
        final Checker.Evaluation e = this.evaluate();
        assertEquals(Protocol.Result.OK, e.result());
        assertEquals(NOW + 60_000, e.deadline());
        assertFalse(e.actions().getFirst().required());
    }

    @Test
    void newEnoughVersionsAreFine() {
        this.modrinthMod(1, "sodium", SODIUM, 3_000);
        this.rules.add(new RuleRecord("project:" + SODIUM, "Sodium", "required", "verNew", 2_000, 0, null, "CONSOLE", 1));
        assertEquals(Protocol.Result.OK, this.evaluate().result());
    }

    @Test
    void unknownStoredDecisionsCountAsBlocked() {
        this.modrinthMod(1, "sodium", SODIUM, 1);
        this.rules.add(new RuleRecord("project:" + SODIUM, "Sodium", "maybe", null, 0, 0, null, "CONSOLE", 1));
        assertEquals(Protocol.Result.FIX, this.evaluate().result());
    }

    @Test
    void requiredActionsComeBeforeOptionalOnes() {
        this.rule("project:" + IRIS, Decision.RECOMMENDED);
        this.rule("project:" + SODIUM, Decision.REQUIRED);
        final List<Protocol.Action> actions = this.evaluate().actions();
        assertTrue(actions.get(0).required());
        assertFalse(actions.get(1).required());
    }
}
