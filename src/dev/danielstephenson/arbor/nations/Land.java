package dev.danielstephenson.arbor.nations;

import dev.danielstephenson.arbor.api.ChunkPos;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Land and power, in memory, and the rules for them. Pure Java (arbor's {@link ChunkPos} is a plain record): no game,
 * no files. Like {@link NationBook}, each operation checks, then changes memory and returns an {@link Outcome} whose
 * {@code changes} the caller writes in one atomic save. Two key families, kept in two data files by the caller:
 * claims {@code c|<dimension>|<x>|<z>} = nation uuid (file "claims"), and power {@code p.<player uuid>} = power in
 * tenths (file "power"; a player with no entry has the initial power).
 *
 * <p>Rules: officers and the owner claim and unclaim chunks, only the owner unclaims everything; a chunk belongs to at
 * most one nation and another nation's chunk can not be taken (conquest belongs to relations, a later milestone).
 * With {@code limitLand} a nation holds at most as many chunks as its power in whole points: nation power is the sum of
 * its members' power. Power is lost on death and gained while online, within 0 and the maximum. Losing power never
 * removes claims; the nation is simply over its limit and can not claim more until it is back under it.
 */
public final class Land {
    public static final String CLAIM_PREFIX = "c|";
    public static final String POWER_PREFIX = "p.";

    private final NationBook book;
    private final boolean limitLand;
    private final int initial;
    private final int max;
    private final int gain;
    private final int deathLoss;
    private final Map<ChunkPos, UUID> claims = new HashMap<>();
    /** Chunks whose stored claim could not be loaded (its nation, or the claim itself, is unreadable): not free to claim. */
    private final Set<ChunkPos> unread = new HashSet<>();
    private final Map<UUID, Integer> power = new HashMap<>();
    private final List<String> problems = new ArrayList<>();

    /**
     * All power values are in tenths. Entries that can not be read, or whose nation does not exist, are not loaded and not
     * rewritten (they stay on disk untouched) and are listed in {@link #problems}. A chunk claimed by a nation that is on
     * disk but unreadable cannot be claimed by another one (that would overwrite the stored claim); a claim of a nation
     * that is gone (a disband cut short) is free.
     */
    public Land(NationBook book, Map<String, String> claimData, Map<String, String> powerData, boolean limitLand,
            int initialTenths, int maxTenths, int gainTenths, int deathLossTenths) {
        this.book = book;
        this.limitLand = limitLand;
        this.max = Math.max(0, maxTenths);
        this.initial = Math.min(this.max, Math.max(0, initialTenths));
        this.gain = Math.max(0, gainTenths);
        this.deathLoss = Math.max(0, deathLossTenths);
        for (Map.Entry<String, String> e : claimData.entrySet()) {
            if (!e.getKey().startsWith(CLAIM_PREFIX)) {
                continue;
            }
            try {
                ChunkPos pos = parseKey(e.getKey());
                UUID nation;
                try {
                    nation = UUID.fromString(e.getValue());
                } catch (IllegalArgumentException ex) {
                    unread.add(pos);
                    throw ex;
                }
                if (book.unread(nation)) {
                    unread.add(pos);
                    throw new IllegalArgumentException("its nation " + nation + " could not be read; the chunk stays reserved");
                }
                if (book.byId(nation).isEmpty()) {
                    throw new IllegalArgumentException("no such nation " + nation);
                }
                claims.put(pos, nation);
            } catch (RuntimeException ex) {
                problems.add(e.getKey() + ": " + ex.getMessage());
            }
        }
        for (Map.Entry<String, String> e : powerData.entrySet()) {
            if (!e.getKey().startsWith(POWER_PREFIX)) {
                continue;
            }
            try {
                power.put(UUID.fromString(e.getKey().substring(POWER_PREFIX.length())),
                        Math.min(this.max, Math.max(0, Integer.parseInt(e.getValue().trim()))));
            } catch (RuntimeException ex) {
                problems.add(e.getKey() + ": " + ex.getMessage());
            }
        }
    }

    public List<String> problems() {
        return problems;
    }

    static String claimKey(ChunkPos c) {
        return CLAIM_PREFIX + c.dimension() + "|" + c.x() + "|" + c.z();
    }

    /** Reads the coordinates from the right, so a dimension id may contain any character. */
    static ChunkPos parseKey(String key) {
        String rest = key.substring(CLAIM_PREFIX.length());
        int zAt = rest.lastIndexOf('|');
        int xAt = zAt < 1 ? -1 : rest.lastIndexOf('|', zAt - 1);
        if (xAt < 1) {
            throw new IllegalArgumentException("bad claim key");
        }
        return new ChunkPos(rest.substring(0, xAt), Integer.parseInt(rest.substring(xAt + 1, zAt)),
                Integer.parseInt(rest.substring(zAt + 1)));
    }

    // ---- reading ----

    public Optional<Nation> ownerOf(ChunkPos chunk) {
        return Optional.ofNullable(claims.get(chunk)).flatMap(book::byId);
    }

    public int claimCount(UUID nation) {
        return (int) claims.values().stream().filter(nation::equals).count();
    }

    public int powerOf(UUID player) {
        return power.getOrDefault(player, initial);
    }

    public int nationPower(Nation n) {
        return n.members().keySet().stream().mapToInt(this::powerOf).sum();
    }

    public int nationMaxPower(Nation n) {
        return n.members().size() * max;
    }

    /** How many chunks the nation may hold: its power in whole points (or no limit when limitLand is off). */
    public int landLimit(Nation n) {
        return limitLand ? nationPower(n) / 10 : Integer.MAX_VALUE;
    }

    static String tenths(int v) {
        return (v / 10) + "." + (v % 10);
    }

    /** The title and subtitle for a player who moved from chunk {@code from} (null when unknown) to {@code to}, or null for no title. */
    public String[] territoryTitle(UUID player, ChunkPos from, ChunkPos to) {
        Optional<Nation> now = ownerOf(to);
        if (from != null && ownerOf(from).map(n -> n.id).equals(now.map(n -> n.id))) {
            return null;
        }
        if (now.isEmpty()) {
            return new String[] {"Wilderness", "Unclaimed land"};
        }
        boolean mine = book.of(player).map(n -> n.id.equals(now.get().id)).orElse(false);
        return new String[] {now.get().name, mine ? "Your nation" : "Territory of " + now.get().name};
    }

    /** The boss bar text for a nation's land: its name, power and chunk count. */
    public String barTitle(Nation n) {
        return n.name + "  power " + tenths(nationPower(n)) + "/" + tenths(nationMaxPower(n)) + "  land " + claimCount(n.id)
                + (limitLand ? "/" + landLimit(n) : "") + " chunks";
    }

    /** The boss bar fill for a nation's land: its power as a share of the most it can hold (0 to 1). */
    public float barProgress(Nation n) {
        int most = nationMaxPower(n);
        return most <= 0 ? 0f : Math.min(1f, (float) nationPower(n) / most);
    }

    public Outcome power(UUID viewer, String nationName) {
        Nation n = nationName == null ? book.of(viewer).orElse(null) : book.named(nationName).orElse(null);
        String mine = nationName == null ? "Your power: " + tenths(powerOf(viewer)) + "/" + tenths(max) + "." : "";
        if (n == null) {
            return nationName == null ? Outcome.info(mine + " " + NationBook.NOT_IN_NATION)
                    : Outcome.fail(NationBook.noNation(nationName));
        }
        return Outcome.info((mine.isEmpty() ? "" : mine + " ") + n.name + ": power " + tenths(nationPower(n)) + "/"
                + tenths(nationMaxPower(n)) + ", land " + claimCount(n.id) + (limitLand ? "/" + landLimit(n) : "") + " chunks.");
    }

    /** A text map of the chunks around {@code center}, north up: {@code +} you, {@code #} your nation, a letter another nation, {@code .} wilderness. */
    public Outcome map(UUID viewer, ChunkPos center, int radiusX, int radiusZ) {
        Nation mine = book.of(viewer).orElse(null);
        Map<UUID, Character> letters = new LinkedHashMap<>();
        StringBuilder out = new StringBuilder("Map around chunk " + center.x() + ", " + center.z() + " (north is up)");
        for (int dz = -radiusZ; dz <= radiusZ; dz++) {
            out.append("\n");
            for (int dx = -radiusX; dx <= radiusX; dx++) {
                Optional<Nation> o = ownerOf(new ChunkPos(center.dimension(), center.x() + dx, center.z() + dz));
                if (dx == 0 && dz == 0) {
                    out.append('+');
                } else if (o.isEmpty()) {
                    out.append('.');
                } else if (mine != null && mine.id.equals(o.get().id)) {
                    out.append('#');
                } else {
                    out.append(letters.computeIfAbsent(o.get().id, k -> (char) ('a' + (letters.size() % 26))));
                }
            }
        }
        out.append("\n+ you  # your nation  . wilderness");
        letters.forEach((id, c) -> out.append("  ").append(c).append(" = ").append(book.byId(id).map(n -> n.name).orElse("?")));
        return Outcome.info(out.toString());
    }

    // ---- claims ----

    public Outcome claim(UUID actor, ChunkPos chunk) {
        Nation n = book.of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NationBook.NOT_IN_NATION);
        }
        if (!n.members().get(actor).role.outranks(Role.MEMBER)) {
            return Outcome.fail("Only officers and the owner can claim land.");
        }
        Nation held = ownerOf(chunk).orElse(null);
        if (held != null) {
            return Outcome.fail(held.id.equals(n.id) ? "This chunk is already claimed by " + n.name + "."
                    : "This chunk belongs to " + held.name + ".");
        }
        if (unread.contains(chunk)) {
            return Outcome.fail("This chunk belongs to a nation that " + NationBook.UNREAD);
        }
        int have = claimCount(n.id);
        if (have >= landLimit(n)) {
            return Outcome.fail(n.name + " has no power for more land: " + have + " chunks, power " + tenths(nationPower(n))
                    + " allows " + landLimit(n) + ".");
        }
        claims.put(chunk, n.id);
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put(claimKey(chunk), n.id.toString());
        return new Outcome(true, "Claimed chunk " + chunk.x() + ", " + chunk.z() + " for " + n.name + " (" + (have + 1)
                + (limitLand ? "/" + landLimit(n) : "") + " chunks).", changes, List.of());
    }

    public Outcome unclaim(UUID actor, ChunkPos chunk) {
        Nation n = book.of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NationBook.NOT_IN_NATION);
        }
        if (!n.members().get(actor).role.outranks(Role.MEMBER)) {
            return Outcome.fail("Only officers and the owner can unclaim land.");
        }
        Nation held = ownerOf(chunk).orElse(null);
        if (held == null) {
            return Outcome.fail("This chunk is not claimed.");
        }
        if (!held.id.equals(n.id)) {
            return Outcome.fail("This chunk belongs to " + held.name + ", not " + n.name + ".");
        }
        claims.remove(chunk);
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put(claimKey(chunk), null);
        return new Outcome(true, "Unclaimed chunk " + chunk.x() + ", " + chunk.z() + ".", changes, List.of());
    }

    /** How many chunks the nation holds. */
    public long claimedBy(UUID nation) {
        return claims.values().stream().filter(nation::equals).count();
    }

    public Outcome unclaimAll(UUID actor) {
        Nation n = book.of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NationBook.NOT_IN_NATION);
        }
        if (n.members().get(actor).role != Role.OWNER) {
            return Outcome.fail("Only the owner can unclaim all land.");
        }
        Map<String, String> changes = dropAll(n.id);
        if (changes.isEmpty()) {
            return Outcome.info(n.name + " has no claimed land. /nations claim claims the chunk you stand in.");
        }
        return new Outcome(true, "Unclaimed all " + changes.size() + (changes.size() == 1 ? " chunk" : " chunks") + " of " + n.name + ".", changes, List.of());
    }

    /** Removes every claim of a nation (used when it is disbanded); the returned changes remove the stored keys. */
    public Map<String, String> dropAll(UUID nation) {
        Map<String, String> changes = new LinkedHashMap<>();
        claims.entrySet().removeIf(e -> {
            if (e.getValue().equals(nation)) {
                changes.put(claimKey(e.getKey()), null);
                return true;
            }
            return false;
        });
        return changes;
    }

    // ---- power ----

    /** A player died: they lose the death loss (not below 0). */
    public Outcome died(UUID player) {
        return setPower(Map.of(player, Math.max(0, powerOf(player) - deathLoss)), "");
    }

    /** One power tick: each of these online players gains (not above the maximum). */
    public Outcome gained(Collection<UUID> online) {
        Map<UUID, Integer> next = new LinkedHashMap<>();
        for (UUID p : online) {
            next.put(p, Math.min(max, powerOf(p) + gain));
        }
        return setPower(next, "");
    }

    private Outcome setPower(Map<UUID, Integer> values, String message) {
        Map<String, String> changes = new LinkedHashMap<>();
        values.forEach((p, v) -> {
            if (v != powerOf(p)) {
                power.put(p, v);
                changes.put(POWER_PREFIX + p, Integer.toString(v));
            }
        });
        return new Outcome(true, message, changes, List.of());
    }

    public Set<UUID> nationsWithLand() {
        return Set.copyOf(claims.values());
    }
}
