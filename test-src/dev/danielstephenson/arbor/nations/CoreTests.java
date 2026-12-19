package dev.danielstephenson.arbor.nations;

import dev.danielstephenson.arbor.api.ChunkPos;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/** Plain-Java tests of the pure core (no arbor classes, no server). Exit code 1 on any failure. */
public final class CoreTests {
    private static int failures;
    private static int passed;

    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID BOB = UUID.nameUUIDFromBytes("bob".getBytes());
    private static final UUID CARA = UUID.nameUUIDFromBytes("cara".getBytes());
    private static final UUID DAN = UUID.nameUUIDFromBytes("dan".getBytes());

    private static void check(boolean ok, String what) {
        if (ok) {
            passed++;
        } else {
            failures++;
            System.err.println("FAIL: " + what);
        }
    }

    private static void ok(Outcome o, String what) {
        check(o.ok(), what + " (" + o.message() + ")");
    }

    private static void refused(Outcome o, String what, String contains) {
        check(!o.ok() && o.message().contains(contains) && o.changes().isEmpty(), what + " (" + o.message() + ")");
    }

    private static NationBook fresh() {
        return new NationBook(Map.of(), 50);
    }

    private static Map<String, String> store = new HashMap<>();

    private static void write(Outcome o) {
        o.changes().forEach((k, v) -> {
            if (v == null) {
                store.remove(k);
            } else {
                store.put(k, v);
            }
        });
    }

    private static Outcome run(Outcome o) {
        write(o);
        return o;
    }

    private static NationBook camelot() {
        store = new HashMap<>();
        NationBook b = fresh();
        run(b.create(ALICE, "Alice", "Camelot", UUID.randomUUID()));
        run(b.invite(ALICE, BOB, "Bob"));
        run(b.join(BOB, "Bob", "camelot"));
        return b;
    }

    public static void main(String[] args) {
        names();
        create();
        inviteJoin();
        leaveKick();
        roles();
        disbandAndInfo();
        confirmations();
        persistence();
        claims();
        power();
        landPersistence();
        requiredArbor();
        System.out.println("core tests: " + passed + " passed, " + failures + " failed");
        if (failures > 0) {
            System.exit(1);
        }
    }

    /** {@link Confirm} uses Arbor's {@code Text}, new in 0.7.0: an older Arbor must refuse the jar, not fail at the question. */
    static void requiredArbor() {
        Properties p = new Properties();
        try (InputStream in = CoreTests.class.getResourceAsStream("/arbor-mod.properties")) {
            p.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String[] v = p.getProperty("requires-arbor", "0.0").split("\\.");
        check(Integer.parseInt(v[0]) > 0 || Integer.parseInt(v[1]) >= 7, "requires-arbor is at least 0.7.0: " + String.join(".", v));
    }

    static void names() {
        check(Names.problem("Camelot") == null, "plain name ok");
        check(Names.problem("a_b-9") == null, "underscore, hyphen, digit ok");
        check(Names.problem("ab") != null, "too short");
        check(Names.problem("x".repeat(21)) != null, "too long");
        check(Names.problem("x".repeat(20)) == null, "exactly 20 ok");
        check(Names.problem("Two Words") != null, "space refused");
        check(Names.problem("Bad§Name") != null, "section sign refused");
        check(Names.problem("line\nbreak") != null, "newline refused (would corrupt a record)");
        check(Names.problem(null) != null, "null refused");
        check(Names.playerName("a=b\nc").equals("a?b?c"), "stored player names cannot break the record format");
    }

    static void create() {
        NationBook b = fresh();
        Outcome o = run(b.create(ALICE, "Alice", "Camelot", UUID.randomUUID()));
        ok(o, "create");
        check(o.changes().size() == 1 && o.changes().keySet().iterator().next().startsWith("n."), "create writes one n.<uuid> key");
        check(b.of(ALICE).get().ownerName().equals("Alice"), "founder is the owner");
        refused(b.create(ALICE, "Alice", "Other", UUID.randomUUID()), "second nation for a member", "already in");
        refused(b.create(BOB, "Bob", "CAMELOT", UUID.randomUUID()), "name unique case-insensitively", "already exists");
        refused(b.create(BOB, "Bob", "x", UUID.randomUUID()), "invalid name", "characters");
        check(b.size() == 1, "refused creates leave one nation");
    }

    static void inviteJoin() {
        NationBook b = camelot();
        check(b.of(BOB).get().name.equals("Camelot"), "invited player joined");
        check(b.of(BOB).get().members().get(BOB).role == Role.MEMBER, "joiner is a member");
        refused(b.join(CARA, "Cara", "Camelot"), "join without invite", "not invited");
        refused(b.join(CARA, "Cara", "Nowhere"), "join unknown nation", "no nation");
        refused(b.invite(BOB, CARA, "Cara"), "a plain member cannot invite", "Only officers");
        refused(b.invite(ALICE, BOB, "Bob"), "invite someone already in", "already in a nation");
        ok(run(b.invite(ALICE, CARA, "Cara")), "owner invites");
        refused(b.invite(ALICE, CARA, "Cara"), "double invite", "already invited");
        refused(b.invite(DAN, CARA, "Cara"), "invite without a nation", "not in a nation");
        Outcome o = b.invite(ALICE, DAN, "Dan");
        check(o.notices().size() == 1 && o.notices().get(0).to().equals(DAN), "the invited player gets a notice");
        NationBook small = new NationBook(Map.of(), 2);
        run(small.create(ALICE, "Alice", "Tiny", UUID.randomUUID()));
        run(small.invite(ALICE, BOB, "Bob"));
        run(small.join(BOB, "Bob", "Tiny"));
        refused(small.invite(ALICE, CARA, "Cara"), "full nation takes no invite", "full");
    }

    static void leaveKick() {
        NationBook b = camelot();
        refused(b.leave(ALICE), "owner cannot leave", "owner cannot leave");
        refused(b.kick(BOB, "Alice"), "member cannot kick", "Only officers");
        refused(b.kick(ALICE, "Alice"), "owner cannot kick self", "leave");
        refused(b.kick(ALICE, "Zed"), "kick a stranger", "not in");
        ok(run(b.leave(BOB)), "member leaves");
        check(b.of(BOB).isEmpty() && b.of(ALICE).isPresent(), "left player is out, owner stays");
        refused(b.leave(BOB), "leave again", "not in a nation");
        run(b.invite(ALICE, BOB, "Bob"));
        run(b.join(BOB, "Bob", "Camelot"));
        Outcome k = run(b.kick(ALICE, "bob"));
        ok(k, "owner kicks (name case-insensitive)");
        check(k.notices().stream().anyMatch(n -> n.to().equals(BOB)), "kicked player is told");
        check(b.of(BOB).isEmpty(), "kicked player is out");
    }

    static void roles() {
        NationBook b = camelot();
        run(b.invite(ALICE, CARA, "Cara"));
        run(b.join(CARA, "Cara", "Camelot"));
        refused(b.promote(BOB, "Cara"), "member cannot promote", "Only the owner");
        ok(run(b.promote(ALICE, "Bob")), "owner promotes");
        check(b.of(BOB).get().members().get(BOB).role == Role.OFFICER, "now officer");
        refused(b.promote(ALICE, "Bob"), "officer cannot be promoted", "officer already");
        ok(run(b.invite(BOB, DAN, "Dan")), "officer invites");
        refused(b.kick(BOB, "Alice"), "officer cannot kick the owner", "below your rank");
        ok(run(b.kick(BOB, "Cara")), "officer kicks a member");
        run(b.invite(ALICE, CARA, "Cara"));
        run(b.join(CARA, "Cara", "Camelot"));
        run(b.promote(ALICE, "Cara"));
        refused(b.kick(BOB, "Cara"), "officer cannot kick an officer", "below your rank");
        ok(run(b.kick(ALICE, "Cara")), "owner kicks an officer");
        refused(b.demote(BOB, "Bob"), "officer cannot demote", "Only the owner");
        ok(run(b.demote(ALICE, "Bob")), "owner demotes");
        refused(b.demote(ALICE, "Bob"), "member cannot be demoted", "member already");
        refused(b.demote(ALICE, "Alice"), "owner cannot be demoted", "top rank");
        ok(run(b.transfer(ALICE, "Bob")), "owner transfers");
        check(b.of(BOB).get().owner().equals(BOB) && b.of(ALICE).get().members().get(ALICE).role == Role.OFFICER,
                "new owner, old owner officer");
        refused(b.transfer(ALICE, "Bob"), "old owner cannot transfer again", "Only the owner");
        ok(run(b.leave(ALICE)), "the former owner can now leave");
    }

    static void confirmations() {
        long[] now = {1_000};
        Confirm c = new Confirm(() -> now[0]);
        check(!c.take(ALICE, "disband"), "confirm without a request does nothing");
        c.ask(ALICE, "disband");
        check(!c.take(BOB, "disband"), "a request is per player");
        check(!c.take(ALICE, "unclaimall"), "a request is per target");
        check(c.take(ALICE, "disband"), "the asked player confirms");
        check(!c.take(ALICE, "disband"), "a request is used once");
        c.ask(ALICE, "disband");
        now[0] += 29_999;
        check(c.take(ALICE, "disband"), "still valid just before 30 seconds");
        c.ask(ALICE, "disband");
        now[0] += 30_000;
        check(!c.take(ALICE, "disband"), "expired after 30 seconds");
    }

    static void disbandAndInfo() {
        NationBook b = camelot();
        refused(b.disband(BOB), "member cannot disband", "Only the owner");
        refused(b.disband(CARA), "no nation, no disband", "not in a nation");
        String info = b.info(ALICE, null).message();
        check(info.contains("Camelot (2 members, owner Alice)") && info.contains("owner: Alice") && info.contains("member: Bob"), "info of own nation: " + info);
        check(b.info(CARA, "camelot").ok(), "info by name, case-insensitive");
        refused(b.info(CARA, null), "info without a nation", "not in a nation");
        refused(b.info(CARA, "Nowhere"), "info of unknown", "no nation");
        check(b.list().message().contains("Camelot (2 members, owner Alice)"), "list shows the nation");
        check(fresh().list().message().contains("no nations"), "empty list says so");
        Outcome o = run(b.disband(ALICE));
        ok(o, "owner disbands");
        check(o.changes().size() == 1 && o.changes().values().iterator().next() == null, "disband removes the key");
        check(b.of(ALICE).isEmpty() && b.of(BOB).isEmpty() && b.size() == 0, "everyone is free");
        check(o.notices().size() == 1 && o.notices().get(0).to().equals(BOB), "members are told");
        ok(run(b.create(BOB, "Bob", "Camelot", UUID.randomUUID())), "the name is free again");
    }

    static void persistence() {
        NationBook b = camelot();
        run(b.invite(ALICE, CARA, "Cara"));
        run(b.promote(ALICE, "Bob"));
        store.put("other.key", "kept");
        store.put("n.not-a-uuid", "name=Bad\n");
        UUID badId = UUID.randomUUID();
        store.put("n." + badId, "garbage without equals");
        NationBook again = new NationBook(store, 50);
        check(again.size() == 1, "one nation reloaded");
        Nation n = again.of(BOB).orElseThrow();
        check(n.name.equals("Camelot") && n.ownerName().equals("Alice") && n.members().get(BOB).role == Role.OFFICER, "roles survive a reload");
        check(n.invited(CARA), "pending invite survives a reload");
        check(again.problems().size() == 2, "two unreadable entries reported, not fatal: " + again.problems());
        check(store.containsKey("n." + badId), "unreadable entries are never deleted");
        ok(run(again.join(CARA, "Cara", "Camelot")), "a reloaded invite can be used");
        Map<String, String> clash = new HashMap<>(store);
        clash.put("n." + UUID.randomUUID(), "name=camelot\nmember." + DAN + "=owner,Dan\n");
        NationBook c = new NationBook(clash, 50);
        check(c.size() == 1 && c.problems().size() == 3, "a duplicate name on disk is refused, not merged: " + c.problems());
        Outcome seen = run(again.seen(BOB, "Robert"));
        check(seen.changes().size() == 1 && again.of(BOB).get().members().get(BOB).name.equals("Robert"), "a renamed player is updated");
        check(again.seen(BOB, "Robert").changes().isEmpty(), "no write when the name is unchanged");
        check(again.seen(DAN, "Dan").changes().isEmpty(), "no write for a player in no nation");
    }

    // ---- land (claims, power, map, titles) ----

    private static final String OW = "minecraft:overworld";
    private static Map<String, String> claimStore = new HashMap<>();
    private static Map<String, String> powerStore = new HashMap<>();

    private static ChunkPos at(int x, int z) {
        return new ChunkPos(OW, x, z);
    }

    private static Outcome land(Outcome o) {
        o.changes().forEach((k, v) -> {
            Map<String, String> target = k.startsWith(Land.CLAIM_PREFIX) ? claimStore : powerStore;
            if (v == null) {
                target.remove(k);
            } else {
                target.put(k, v);
            }
        });
        return o;
    }

    /** Camelot (Alice owner, Bob officer, Cara member) and Mercia (Dan), initial power 5 each, max 20, loss 1, gain 0.1. */
    private static Land world(boolean limit) {
        NationBook b = camelot();
        run(b.invite(ALICE, CARA, "Cara"));
        run(b.join(CARA, "Cara", "Camelot"));
        run(b.promote(ALICE, "Bob"));
        run(b.create(DAN, "Dan", "Mercia", UUID.randomUUID()));
        claimStore = new HashMap<>();
        powerStore = new HashMap<>();
        LAST_BOOK = b;
        return new Land(b, claimStore, powerStore, limit, 50, 200, 1, 10);
    }

    static void claims() {
        Land l = world(true);
        ok(land(l.claim(ALICE, at(0, 0))), "owner claims");
        check(claimStore.size() == 1 && claimStore.containsKey("c|minecraft:overworld|0|0"), "claim stored under its key");
        refused(l.claim(ALICE, at(0, 0)), "claiming it twice", "already claimed by Camelot");
        refused(l.claim(DAN, at(0, 0)), "another nation's land can not be claimed", "belongs to Camelot");
        refused(l.claim(CARA, at(1, 0)), "a member can not claim", "Only officers and the owner");
        refused(l.claim(UUID.randomUUID(), at(1, 0)), "no nation, no claim", "not in a nation");
        ok(land(l.claim(BOB, at(1, 0))), "an officer claims");
        ok(land(l.claim(ALICE, new ChunkPos("minecraft:the_nether", 0, 0))), "the same coordinates in another dimension are other land");
        check(l.ownerOf(at(0, 0)).get().name.equals("Camelot") && l.ownerOf(at(5, 5)).isEmpty(), "ownerOf");
        refused(l.unclaim(DAN, at(0, 0)), "unclaiming another nation's land", "belongs to Camelot");
        refused(l.unclaim(CARA, at(0, 0)), "a member can not unclaim", "Only officers");
        refused(l.unclaim(ALICE, at(9, 9)), "unclaiming wilderness", "not claimed");
        ok(land(l.unclaim(BOB, at(1, 0))), "an officer unclaims");
        check(l.ownerOf(at(1, 0)).isEmpty() && claimStore.size() == 2, "unclaim removes the key");
        refused(l.unclaimAll(BOB), "only the owner unclaims all", "Only the owner");
        Outcome all = land(l.unclaimAll(ALICE));
        check(all.ok() && all.message().contains("2 chunks") && claimStore.isEmpty(), "unclaimall removes every key: " + all.message());
        ok(land(l.claim(DAN, at(0, 0))), "freed land can be claimed by another nation");
        Map<String, String> dropped = l.dropAll(l.ownerOf(at(0, 0)).get().id);
        check(dropped.size() == 1 && dropped.containsValue(null) && l.ownerOf(at(0, 0)).isEmpty(), "dropAll (disband) frees the land");
    }

    static void power() {
        Land l = world(true);
        // Camelot has 3 members at 5.0 = 15.0 power, so 15 chunks; Mercia has 1 member = 5 chunks.
        for (int i = 0; i < 5; i++) {
            ok(land(l.claim(DAN, at(i, 0))), "Mercia claim " + i);
        }
        refused(l.claim(DAN, at(5, 0)), "limitLand refuses the sixth chunk", "no power for more land: 5 chunks, power 5.0 allows 5");
        ok(land(l.died(DAN)), "death");
        check(l.powerOf(DAN) == 40 && powerStore.get("p." + DAN).equals("40"), "death costs 1.0 power and is stored");
        refused(l.claim(DAN, at(5, 0)), "over the limit after losing power, claims stay", "allows 4");
        check(l.claimCount(l.ownerOf(at(0, 0)).get().id) == 5, "losing power removes no claims");
        for (int i = 0; i < 10; i++) {
            land(l.died(DAN));
        }
        check(l.powerOf(DAN) == 0, "power never goes below 0");
        check(l.died(DAN).changes().isEmpty(), "no write when nothing changed");
        land(l.gained(java.util.List.of(DAN, ALICE)));
        check(l.powerOf(DAN) == 1 && l.powerOf(ALICE) == 51, "online players gain 0.1");
        for (int i = 0; i < 2000; i++) {
            land(l.gained(java.util.List.of(ALICE)));
        }
        check(l.powerOf(ALICE) == 200, "power is capped at the maximum");
        check(l.gained(java.util.List.of(ALICE)).changes().isEmpty(), "no write at the cap");
        Nation cam = l.ownerOf(at(0, 0)).get();
        check(l.nationMaxPower(cam) == 200, "nation max power is members x max");
        Land unlimited = world(false);
        for (int i = 0; i < 40; i++) {
            ok(land(unlimited.claim(DAN, at(i, 1))), "no limit " + i);
        }
        check(unlimited.power(DAN, null).message().contains("Mercia: power 5.0/20.0, land 40 chunks."), "power text without a limit: " + unlimited.power(DAN, null).message());
        Land fresh = world(true);
        check(fresh.power(ALICE, null).message().equals("Your power: 5.0/20.0. Camelot: power 15.0/60.0, land 0/15 chunks."), fresh.power(ALICE, null).message());
        refused(fresh.power(ALICE, "Nowhere"), "power of an unknown nation", "no nation called");
        String[] t = fresh.territoryTitle(ALICE, null, at(0, 0));
        check(t[0].equals("Wilderness"), "title in the wilderness on first sight");
        land(fresh.claim(ALICE, at(1, 0)));
        check(fresh.territoryTitle(ALICE, at(0, 0), at(0, 1)) == null, "no title inside the wilderness");
        t = fresh.territoryTitle(DAN, at(0, 0), at(1, 0));
        check(t != null && t[0].equals("Camelot") && t[1].equals("Territory of Camelot"), "entering another nation's land");
        t = fresh.territoryTitle(ALICE, at(0, 0), at(1, 0));
        check(t != null && t[1].equals("Your nation"), "entering your own land");
        land(fresh.claim(ALICE, at(2, 0)));
        check(fresh.territoryTitle(ALICE, at(1, 0), at(2, 0)) == null, "no title between two chunks of one nation");
        t = fresh.territoryTitle(ALICE, at(2, 0), at(3, 0));
        check(t != null && t[0].equals("Wilderness"), "leaving into the wilderness");
        String m = fresh.map(DAN, at(0, 0), 3, 1).message();
        check(m.equals("Map around chunk 0, 0 (north is up)\n.......\n...+aa.\n.......\n+ you  # your nation  . wilderness  a = Camelot"), "map: " + m);
        String mine = fresh.map(ALICE, at(1, 0), 2, 0).message();
        check(mine.equals("Map around chunk 1, 0 (north is up)\n..+#.\n+ you  # your nation  . wilderness"), "own land is #: " + mine);
    }

    static void landPersistence() {
        Land l = world(true);
        land(l.claim(ALICE, at(-3, 7)));
        land(l.claim(ALICE, new ChunkPos("mod:odd|dim", 2, -1)));
        land(l.died(ALICE));
        Land again = new Land(LAST_BOOK, claimStore, powerStore, true, 50, 200, 1, 10);
        check(again.problems().isEmpty(), "reload without problems: " + again.problems());
        check(again.ownerOf(at(-3, 7)).isPresent() && again.ownerOf(new ChunkPos("mod:odd|dim", 2, -1)).isPresent(),
                "negative coordinates and an odd dimension id survive a reload");
        check(again.powerOf(ALICE) == 40, "power survives a reload");
        Map<String, String> bad = new HashMap<>(claimStore);
        bad.put("c|minecraft:overworld|x|1", UUID.randomUUID().toString());
        bad.put("c|minecraft:overworld|1|1", UUID.randomUUID().toString());
        bad.put("c|nodim", "x");
        Map<String, String> badPower = new HashMap<>(powerStore);
        badPower.put("p.not-a-uuid", "5");
        Land tolerant = new Land(LAST_BOOK, bad, badPower, true, 50, 200, 1, 10);
        check(tolerant.problems().size() == 4 && tolerant.ownerOf(at(-3, 7)).isPresent(), "unreadable or orphaned entries are reported, not fatal: " + tolerant.problems());
        check(bad.size() == claimStore.size() + 3, "and never deleted");
    }

    private static NationBook LAST_BOOK;
}
