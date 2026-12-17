package dev.danielstephenson.arbor.nations;

import dev.danielstephenson.arbor.api.ChunkPos;
import dev.danielstephenson.arbor.api.DataStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * Kill harness for nations, on arbor's REAL FileDataStore (temp folder): a scripted session (found, invite, join, rank,
 * claim, unclaim, transfer, leave, unclaimall, disband, power) is stopped at its Nth store write for every N, in
 * three ways, then the folder is reloaded the way a restarted server does.
 * KILL_BEFORE: dies just before write N reaches the file. KILL_AFTER: dies just after it, before the player is told.
 * THROW: write N fails (full disk), the mod KEEPS RUNNING and does the remaining actions.
 *
 * Invariants: after a kill, what a player can see (nations, members, ranks, invites, chunk owners, power) is exactly the
 * state before or after the action in progress; after a failed save the running mod shows the state before it, tells
 * the player it failed, and the rest of the session ends where a session without that action ends; nothing is
 * "unreadable" after a reload except claims of a nation that no longer exists. NOT proven: a real kill -9 of a real server
 * or an OS crash (scripts/run-nations-crash-test.sh does the first). Plain main(); needs arbor's agent classes on the class path.
 */
public final class CrashTests {
    static int failures;
    static int checks;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    @SuppressWarnings("serial")
    static final class Killed extends Error {
        Killed(String m) { super(m); }
    }

    enum Mode { KILL_BEFORE, KILL_AFTER, THROW }

    static final class Fault {
        final Mode mode;
        final int at;
        int writes;
        boolean fired;
        Fault(Mode mode, int at) { this.mode = mode; this.at = at; }
        void write(Runnable real) {
            writes++;
            if (writes == at) {
                fired = true;
                switch (mode) {
                    case KILL_BEFORE -> throw new Killed("killed before write " + at);
                    case THROW -> throw new UncheckedIOException("injected: disk full", new IOException("No space left on device"));
                    case KILL_AFTER -> {
                        real.run();
                        throw new Killed("killed after write " + at);
                    }
                }
            }
            real.run();
        }
    }

    static final class FaultStore implements DataStore {
        final DataStore real;
        final Fault fault;
        FaultStore(DataStore real, Fault fault) { this.real = real; this.fault = fault; }
        public Optional<String> get(String key) { return real.get(key); }
        public Set<String> keys() { return real.keys(); }
        public void set(String key, String value) { fault.write(() -> real.set(key, value)); }
        public void remove(String key) { fault.write(() -> real.remove(key)); }
        public void setAll(Map<String, String> changes) { fault.write(() -> real.setAll(changes)); }
        public void removeAll(Collection<String> keys) { fault.write(() -> real.removeAll(keys)); }
    }

    static DataStore realStore(Path file) {
        try {
            Class<?> c = Class.forName("dev.danielstephenson.arbor.agent.FileDataStore");
            Constructor<?> k = c.getDeclaredConstructor(Path.class);
            k.setAccessible(true);
            return (DataStore) k.newInstance(file);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("arbor agent classes are not on the class path (./gradlew :agent:classes in the arbor checkout)", e);
        }
    }

    static final NationsState.Settings SETTINGS = new NationsState.Settings(50, false, 50, 200, 1, 10);

    static NationsState open(Path dir, Fault fault) {
        return new NationsState(new FaultStore(realStore(dir.resolve("nations.properties")), fault),
                new FaultStore(realStore(dir.resolve("claims.properties")), fault),
                new FaultStore(realStore(dir.resolve("power.properties")), fault), SETTINGS);
    }

    static final Fault NEVER = new Fault(Mode.THROW, Integer.MAX_VALUE);

    static final UUID A = UUID.nameUUIDFromBytes("alice".getBytes());
    static final UUID B = UUID.nameUUIDFromBytes("bob".getBytes());
    static final UUID C = UUID.nameUUIDFromBytes("cara".getBytes());
    static final UUID CAMELOT = UUID.nameUUIDFromBytes("camelot".getBytes());
    static final UUID CAMELOT2 = UUID.nameUUIDFromBytes("camelot2".getBytes());
    static final UUID RIVAL = UUID.nameUUIDFromBytes("rival".getBytes());

    static ChunkPos chunk(int x, int z) { return new ChunkPos("minecraft:overworld", x, z); }

    record Step(String label, Function<NationsState, Outcome> run) {}

    static List<Step> script() {
        List<Step> s = new ArrayList<>();
        s.add(new Step("create Camelot", st -> st.run(() -> st.book().create(A, "Alice", "Camelot", CAMELOT))));
        s.add(new Step("invite Bob", st -> st.run(() -> st.book().invite(A, B, "Bob"))));
        s.add(new Step("Bob joins", st -> st.run(() -> st.book().join(B, "Bob", "Camelot"))));
        s.add(new Step("promote Bob", st -> st.run(() -> st.book().promote(A, "Bob"))));
        s.add(new Step("claim 0,0", st -> st.run(() -> st.land().claim(A, chunk(0, 0)))));
        s.add(new Step("claim 1,0", st -> st.run(() -> st.land().claim(A, chunk(1, 0)))));
        s.add(new Step("Bob claims 2,0", st -> st.run(() -> st.land().claim(B, chunk(2, 0)))));
        s.add(new Step("unclaim 1,0", st -> st.run(() -> st.land().unclaim(A, chunk(1, 0)))));
        s.add(new Step("Cara founds Rival", st -> st.run(() -> st.book().create(C, "Cara", "Rival", RIVAL))));
        s.add(new Step("Rival claims 9,9", st -> st.run(() -> st.land().claim(C, chunk(9, 9)))));
        s.add(new Step("Alice dies (power)", st -> st.run(() -> st.land().died(A))));
        s.add(new Step("power tick", st -> st.run(() -> st.land().gained(List.of(A, B, C)))));
        s.add(new Step("transfer to Bob", st -> st.run(() -> st.book().transfer(A, "Bob"))));
        s.add(new Step("Bob demotes Alice", st -> st.run(() -> st.book().demote(B, "Alice"))));
        s.add(new Step("Alice leaves", st -> st.run(() -> st.book().leave(A))));
        s.add(new Step("Bob renamed (seen)", st -> st.run(() -> st.book().seen(B, "Robert"))));
        s.add(new Step("Bob unclaimall", st -> st.run(() -> st.land().unclaimAll(B))));
        s.add(new Step("Bob claims 5,5", st -> st.run(() -> st.land().claim(B, chunk(5, 5)))));
        s.add(new Step("Bob claims 5,6", st -> st.run(() -> st.land().claim(B, chunk(5, 6)))));
        s.add(new Step("Bob disbands Camelot", st -> st.disband(B)));
        s.add(new Step("Alice founds Camelot again", st -> st.run(() -> st.book().create(A, "Alice", "Camelot", CAMELOT2))));
        s.add(new Step("Alice claims 5,5 again", st -> st.run(() -> st.land().claim(A, chunk(5, 5)))));
        return s;
    }

    /** What a player can see: every nation (members, ranks, invites), every chunk's owner, everyone's power. */
    static String view(NationsState st) {
        TreeMap<String, String> lines = new TreeMap<>();
        for (UUID p : new UUID[] {A, B, C}) {
            Optional<Nation> n = st.book().of(p);
            lines.put("player " + p.toString().substring(0, 4), n.map(x -> x.name + "/" + x.members().get(p).role + "/" + x.members().get(p).name).orElse("-")
                    + " power " + st.land().powerOf(p));
        }
        for (UUID nid : new UUID[] {CAMELOT, RIVAL, CAMELOT2}) {
            st.book().byId(nid).ifPresent(n -> lines.put("nation " + n.name + nid.toString().substring(0, 4), n.serialize().replace("\n", ";")));
        }
        for (int x = -1; x < 12; x++) {
            for (int z = -1; z < 12; z++) {
                int fx = x;
                int fz = z;
                st.land().ownerOf(chunk(x, z)).ifPresent(n -> lines.put("chunk " + fx + "," + fz, n.name + n.id.toString().substring(0, 4)));
            }
        }
        StringBuilder out = new StringBuilder();
        lines.forEach((k, v) -> out.append(k).append(" = ").append(v).append('\n'));
        return out.toString();
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var s = Files.walk(p)) { s.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); }
    }

    /** Views after step 0..n of an unfaulted run (index i = before step i); the step {@code skip} is not run when >= 0. */
    static List<String> clean(List<Step> steps, int skip, int[] writes) throws IOException {
        Path dir = Files.createTempDirectory("nations-clean");
        try {
            Fault count = new Fault(Mode.THROW, Integer.MAX_VALUE);
            NationsState st = open(dir, count);
            List<String> views = new ArrayList<>();
            views.add(view(st));
            for (int i = 0; i < steps.size(); i++) {
                int before = count.writes;
                if (i != skip) steps.get(i).run().apply(st);
                if (writes != null) writes[i] = count.writes - before;
                views.add(view(st));
            }
            NationsState again = open(dir, NEVER);
            check(view(again).equals(views.get(views.size() - 1)), "clean run (skip " + skip + "): a restart shows what the running mod showed");
            if (skip < 0) {
                check(again.problems().isEmpty(), "clean run: nothing unreadable after a restart: " + again.problems());
            }
            return views;
        } finally {
            deleteTree(dir);
        }
    }

    public static void main(String[] args) throws Exception {
        List<Step> steps = script();
        int[] per = new int[steps.size()];
        List<String> good = clean(steps, -1, per);
        int total = 0;
        for (int n : per) total += n;
        System.out.println("script: " + steps.size() + " actions, " + total + " store writes");

        for (Mode mode : new Mode[] {Mode.KILL_BEFORE, Mode.KILL_AFTER}) {
            for (int n = 1; n <= total; n++) {
                Path dir = Files.createTempDirectory("nations-kill");
                try {
                    Fault f = new Fault(mode, n);
                    NationsState st = open(dir, f);
                    int died = -1;
                    for (int i = 0; i < steps.size() && died < 0; i++) {
                        try {
                            steps.get(i).run().apply(st);
                        } catch (Killed k) {
                            died = i;
                        }
                    }
                    check(died >= 0, mode + " " + n + ": the kill fired");
                    if (died < 0) continue;
                    NationsState reloaded = open(dir, NEVER);
                    String v = view(reloaded);
                    check(v.equals(good.get(died)) || v.equals(good.get(died + 1)), mode + " write " + n + " during '" + steps.get(died).label()
                            + "': after a restart the state is neither the one before nor the one after:\n" + v);
                    for (String p : reloaded.problems()) {
                        check(steps.get(died).label().contains("disband") && p.startsWith("land data c|") && p.contains("no such nation"),
                                mode + " write " + n + " during '" + steps.get(died).label() + "': unreadable after restart: " + p);
                    }
                    for (int i = died + 1; i < steps.size(); i++) {
                        steps.get(i).run().apply(reloaded);
                    }
                    check(view(open(dir, NEVER)).equals(view(reloaded)), mode + " write " + n + ": a second restart shows something else");
                } finally {
                    deleteTree(dir);
                }
            }
        }

        for (int n = 1; n <= total; n++) {
            Path dir = Files.createTempDirectory("nations-throw");
            try {
                Fault f = new Fault(Mode.THROW, n);
                NationsState st = open(dir, f);
                int failed = -1;
                boolean told = false;
                for (int i = 0; i < steps.size(); i++) {
                    Outcome o;
                    try {
                        o = steps.get(i).run().apply(st);
                    } catch (RuntimeException e) {
                        o = null;
                        check(false, "THROW write " + n + " in '" + steps.get(i).label() + "': the exception reaches the command: " + e);
                    }
                    if (f.fired && failed < 0) {
                        failed = i;
                        boolean refused = o != null && !o.ok();
                        told = refused;
                        String running = view(st);
                        if (refused) {
                            check(running.equals(good.get(i)), "THROW write " + n + " in '" + steps.get(i).label() + "': the failed action is still shown in the running mod:\n" + running);
                            check(o.message().contains("Nothing was changed"), "THROW write " + n + ": the reply says nothing changed: " + o.message());
                        } else {
                            check(o != null && o.ok() && o.message().contains("Warning"), "THROW write " + n + " in '" + steps.get(i).label() + "': told the truth about a half-saved action: " + (o == null ? null : o.message()));
                            check(running.equals(good.get(i + 1)), "THROW write " + n + ": running mod shows the finished action");
                        }
                        String disk = view(open(dir, NEVER));
                        check(disk.equals(running), "THROW write " + n + " in '" + steps.get(i).label() + "': the running mod shows something the disk does not have:\n" + running + "--- disk:\n" + disk);
                    }
                }
                check(failed >= 0, "THROW " + n + ": the failure fired");
                if (failed >= 0) {
                    String expected = told ? clean(steps, failed, null).get(steps.size()) : good.get(steps.size());
                    String running = view(st);
                    check(running.equals(expected), "THROW write " + n + " ('" + steps.get(failed).label() + "' failed): the rest of the session ended somewhere else:\n" + running + "--- expected:\n" + expected);
                    NationsState reloaded = open(dir, NEVER);
                    check(view(reloaded).equals(running), "THROW write " + n + ": final restart differs from the running mod");
                    check(reloaded.problems().stream().allMatch(p -> p.contains("no such nation")), "THROW write " + n + ": unreadable after final restart: " + reloaded.problems());
                }
            } finally {
                deleteTree(dir);
            }
        }

        damagedFiles();

        System.out.println(checks + " checks, " + failures + " failure(s)");
        if (failures > 0) System.exit(1);
        System.out.println("CrashTests: PASS");
    }

    static void put(Path dir, String file, String text) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(file), text);
    }

    static void damagedFiles() throws IOException {
        // leftover .tmp beside good files (a kill between write and rename): ignored, and the next save works
        Path dir = Files.createTempDirectory("nations-damage");
        try {
            NationsState st = open(dir, NEVER);
            st.run(() -> st.book().create(A, "Alice", "Camelot", CAMELOT));
            st.run(() -> st.land().claim(A, chunk(0, 0)));
            put(dir, "nations.properties.tmp", "n." + CAMELOT + "=name=Half\\n");
            put(dir, "claims.properties.tmp", "garbage");
            NationsState again = open(dir, NEVER);
            check(again.problems().isEmpty() && again.book().named("Camelot").isPresent() && again.land().ownerOf(chunk(0, 0)).isPresent(),
                    "leftover .tmp files are ignored");
            check(again.run(() -> again.land().claim(A, chunk(1, 0))).ok(), "saving next to a leftover .tmp works");
        } finally {
            deleteTree(dir);
        }

        // an unreadable file: the mod refuses to start (throws), and the bytes are untouched
        dir = Files.createTempDirectory("nations-damage");
        try {
            String bad = "n." + CAMELOT + "=name=Camelot\\nbad=\\uZZZZ\n";
            put(dir, "nations.properties", bad);
            boolean refused = false;
            try {
                open(dir, NEVER);
            } catch (RuntimeException e) {
                refused = true;
            }
            check(refused, "an unreadable nations file stops the mod from starting instead of looking empty");
            check(Files.readString(dir.resolve("nations.properties")).equals(bad), "the unreadable file is untouched");
        } finally {
            deleteTree(dir);
        }

        // a truncated nation, one with two owners, one in a newer format: kept on disk, reported, the rest works
        dir = Files.createTempDirectory("nations-damage");
        try {
            UUID t = UUID.nameUUIDFromBytes("trunc".getBytes());
            UUID dual = UUID.nameUUIDFromBytes("dual".getBytes());
            UUID newer = UUID.nameUUIDFromBytes("newer".getBytes());
            UUID nia = UUID.nameUUIDFromBytes("n".getBytes());
            String good = "n." + CAMELOT + "=name=Camelot\\nmember." + A + "=owner,Alice\\n";
            String truncated = "n." + t + "=name=Cut\\nmember." + B + "=own";
            String twoOwners = "n." + dual + "=name=Dual\\nmember." + C + "=owner,Cara\\nmember." + UUID.nameUUIDFromBytes("x".getBytes()) + "=owner,Xan\\n";
            String future = "n." + newer + "=name=Newer\\nmember." + nia + "=owner,Nia\\ntreasury=12\\ncolor.hex=ff0000\\n";
            put(dir, "nations.properties", good + "\n" + truncated + "\n" + twoOwners + "\n" + future + "\n");
            put(dir, "claims.properties", "c|minecraft\\:overworld|3|3=" + dual + "\nc|minecraft\\:overworld|4|4=" + newer + "\nc|minecraft\\:overworld|5|5=" + UUID.nameUUIDFromBytes("gone".getBytes()) + "\nc|minecraft\\:overworld|6|6=garbage\nfuture.key=1\n");
            NationsState st = open(dir, NEVER);
            check(st.book().named("Camelot").isPresent() && st.book().named("Newer").isPresent(), "good and newer-format nations load");
            check(st.problems().size() >= 2, "truncated and two-owner nations are reported: " + st.problems());
            check(st.book().named("Cut").isEmpty() && st.book().named("Dual").isEmpty(), "unreadable nations are not guessed at");
            st.run(() -> st.book().invite(nia, B, "Bob"));
            String stored = Files.readString(dir.resolve("nations.properties"));
            check(stored.contains("treasury\\=12") && stored.contains("color.hex\\=ff0000"), "a newer version's extra lines survive a change of that nation:\n" + stored);
            check(stored.contains("name\\=Cut") && stored.contains("name\\=Dual"), "unreadable nations are still on disk after other saves");
            check(Files.readString(dir.resolve("claims.properties")).contains("future.key=1"), "unknown claim keys are kept");
            check(st.land().ownerOf(chunk(3, 3)).isEmpty(), "claims of an unloaded nation do not show");
            check(!st.run(() -> st.land().claim(A, chunk(3, 3))).ok(), "land of an unreadable nation cannot be claimed by another");
            check(!st.run(() -> st.land().claim(A, chunk(6, 6))).ok(), "a chunk whose claim is unreadable cannot be claimed");
            check(Files.readString(dir.resolve("claims.properties")).contains(dual.toString()), "the stored claim of the unreadable nation is still there");
            check(st.run(() -> st.land().claim(A, chunk(5, 5))).ok(), "a chunk of a nation that is gone can be claimed");
            check(!st.run(() -> st.book().create(C, "Cara", "Elsewhere", UUID.randomUUID())).ok(), "a member of an unreadable nation cannot found another");
            check(!st.run(() -> st.book().create(UUID.randomUUID(), "Dan", "dual", UUID.randomUUID())).ok(), "the name of an unreadable nation stays taken");
            check(st.run(() -> st.book().invite(A, C, "Cara")).ok() && !st.run(() -> st.book().join(C, "Cara", "Camelot")).ok(), "a member of an unreadable nation cannot join another");
        } finally {
            deleteTree(dir);
        }
    }
}
