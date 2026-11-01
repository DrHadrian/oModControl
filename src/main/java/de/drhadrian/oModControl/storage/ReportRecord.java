package de.drhadrian.oModControl.storage;

import java.util.UUID;

/**
 * The last check of a player, for {@code /mods inspect}.
 *
 * @param player      the player
 * @param name        their name
 * @param at          when (epoch ms)
 * @param result      {@code ok}, {@code fix}, {@code blocked}, {@code missing} (no client mod) or {@code error}
 * @param ruleVersion the rules it was checked against
 * @param companion   the client mod's version, or ""
 * @param entries     what the client reported, one entry per line (see {@code ReportCodec})
 * @param actions     what the player was told to do, one action per line
 */
public record ReportRecord(UUID player, String name, long at, String result, long ruleVersion, String companion, String entries,
                           String actions) {
}
