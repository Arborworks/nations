package dev.danielstephenson.arbor.nations;

import java.util.HashMap;
import java.util.Map;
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
        persistence();
        System.out.println("core tests: " + passed + " passed, " + failures + " failed");
        if (failures > 0) {
            System.exit(1);
        }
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
}
