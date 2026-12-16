package dev.danielstephenson.arbor.nations;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Every nation, in memory, and the rules for changing them. Pure Java: no game, no files. Each operation
 * checks first, then changes memory and returns an {@link Outcome} whose {@code changes} the caller writes
 * to its data store in one atomic save (key {@code n.<nation uuid>}, one value per nation, null on disband).
 * Players are found by UUID ({@link #of}); names are only for display and for commands that name a member.
 *
 * <p>Who may do what: anyone founds a nation (if in none); officers and the owner invite; officers kick
 * members, the owner kicks anyone; only the owner promotes, demotes, transfers and disbands; the owner cannot
 * leave (transfer or disband first).
 */
public final class NationBook {
    public static final String PREFIX = "n.";
    /** The refusal for every command that needs a nation: says how to get into one. */
    static final String NOT_IN_NATION = "You are not in a nation. /nations create <name> founds one; /nations list shows the others.";

    private final int maxMembers;
    private final Map<UUID, Nation> nations = new LinkedHashMap<>();
    private final Map<UUID, UUID> nationOf = new HashMap<>();
    private final List<String> problems = new ArrayList<>();
    /** Nations that are on disk but could not be loaded: their land, name and members stay reserved until an admin repairs them. */
    private final Set<UUID> unread = new HashSet<>();
    private final Set<String> unreadNames = new HashSet<>();
    private final Set<UUID> unreadMembers = new HashSet<>();
    static final String UNREAD = "could not be read from the server's files. Ask a server admin: the server log says which one.";

    /** Loads every {@code n.<uuid>} entry; unreadable ones are left alone (not in memory, not rewritten), reserved, and listed in {@link #problems}. */
    public NationBook(Map<String, String> stored, int maxMembers) {
        this.maxMembers = Math.max(2, maxMembers);
        for (Map.Entry<String, String> e : stored.entrySet()) {
            if (!e.getKey().startsWith(PREFIX)) {
                continue;
            }
            try {
                UUID id = UUID.fromString(e.getKey().substring(PREFIX.length()));
                Nation n = Nation.parse(id, e.getValue());
                if (nameTaken(n.name) || n.members.keySet().stream().anyMatch(nationOf::containsKey)) {
                    throw new IllegalArgumentException("clashes with another nation");
                }
                index(n);
            } catch (RuntimeException ex) {
                problems.add(e.getKey() + ": " + ex.getMessage());
                reserve(e.getKey().substring(PREFIX.length()), e.getValue());
            }
        }
    }

    /** Takes what can still be recognised in an unreadable record: its id, its name line and its member ids. */
    private void reserve(String id, String text) {
        uuid(id).ifPresent(unread::add);
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (line.startsWith("name=")) {
                unreadNames.add(line.substring(5).toLowerCase(Locale.ROOT));
            } else if (line.startsWith("member.") && eq > 0) {
                uuid(line.substring(7, eq)).ifPresent(unreadMembers::add);
            }
        }
    }

    private static Optional<UUID> uuid(String s) {
        try {
            return Optional.of(UUID.fromString(s));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Whether this nation is on disk but could not be loaded (its land is not free). */
    boolean unread(UUID id) {
        return unread.contains(id);
    }

    public List<String> problems() {
        return problems;
    }

    public int size() {
        return nations.size();
    }

    public Optional<Nation> of(UUID player) {
        return Optional.ofNullable(nationOf.get(player)).map(nations::get);
    }

    /** The refusal for a nation name that matches none, with the way to see the real names. */
    static String noNation(String name) {
        return "There is no nation called " + name + ". /nations list shows them.";
    }

    public Optional<Nation> byId(UUID id) {
        return Optional.ofNullable(nations.get(id));
    }

    public Optional<Nation> named(String name) {
        return nations.values().stream().filter(n -> n.name.equalsIgnoreCase(name)).findFirst();
    }

    private boolean nameTaken(String name) {
        return named(name).isPresent();
    }

    private void index(Nation n) {
        nations.put(n.id, n);
        n.members.keySet().forEach(p -> nationOf.put(p, n.id));
    }

    private static Map<String, String> save(Nation n) {
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put(n.key(), n.serialize());
        return changes;
    }

    private static Outcome done(String message, Nation n, List<Outcome.Notice> notices) {
        return new Outcome(true, message, save(n), notices);
    }

    private List<Outcome.Notice> toMembers(Nation n, UUID except, String message) {
        List<Outcome.Notice> out = new ArrayList<>();
        n.members.keySet().stream().filter(p -> !p.equals(except)).forEach(p -> out.add(new Outcome.Notice(p, message)));
        return out;
    }

    // ---- operations ----

    public Outcome create(UUID actor, String actorName, String name, UUID id) {
        if (of(actor).isPresent()) {
            return Outcome.fail("You are already in " + of(actor).get().name + ". Leave it first.");
        }
        String problem = Names.problem(name);
        if (problem != null) {
            return Outcome.fail(problem);
        }
        if (unreadMembers.contains(actor)) {
            return Outcome.fail("You are in a nation that " + UNREAD);
        }
        if (unreadNames.contains(name.toLowerCase(Locale.ROOT))) {
            return Outcome.fail("A nation called " + name + " already exists, but it " + UNREAD);
        }
        if (nameTaken(name)) {
            return Outcome.fail("A nation called " + named(name).get().name + " already exists.");
        }
        Nation n = new Nation(id, name);
        n.members.put(actor, new Nation.Member(Names.playerName(actorName), Role.OWNER));
        index(n);
        return done("Nation " + name + " founded. You are its owner. /nations invite <player> adds members; /nations claim takes land.", n, List.of());
    }

    public Outcome invite(UUID actor, UUID target, String targetName) {
        Nation n = of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NOT_IN_NATION);
        }
        if (!n.members.get(actor).role.outranks(Role.MEMBER)) {
            return Outcome.fail("Only officers and the owner can invite.");
        }
        if (target.equals(actor)) {
            return Outcome.fail("You are already in your own nation.");
        }
        if (of(target).isPresent()) {
            return Outcome.fail(targetName + " is already in a nation.");
        }
        if (n.invited(target)) {
            return Outcome.fail(targetName + " is already invited.");
        }
        if (n.members.size() >= maxMembers) {
            return Outcome.fail(n.name + " is full (" + maxMembers + " members).");
        }
        n.invites.put(target, Names.playerName(targetName));
        return done("Invited " + targetName + " to " + n.name + ". They join with /nations join " + n.name + ".", n, List.of(new Outcome.Notice(target,
                n.members.get(actor).name + " invited you to " + n.name + ". Join with /nations join " + n.name)));
    }

    public Outcome join(UUID actor, String actorName, String nationName) {
        if (of(actor).isPresent()) {
            return Outcome.fail("You are already in " + of(actor).get().name + ". Leave it first.");
        }
        if (unreadMembers.contains(actor)) {
            return Outcome.fail("You are in a nation that " + UNREAD);
        }
        Nation n = named(nationName).orElse(null);
        if (n == null) {
            return Outcome.fail(noNation(nationName));
        }
        if (!n.invited(actor)) {
            return Outcome.fail("You were not invited to " + n.name + ". An officer or the owner can /nations invite you.");
        }
        if (n.members.size() >= maxMembers) {
            return Outcome.fail(n.name + " is full (" + maxMembers + " members).");
        }
        n.invites.remove(actor);
        List<Outcome.Notice> notices = toMembers(n, actor, actorName + " joined " + n.name + ".");
        n.members.put(actor, new Nation.Member(Names.playerName(actorName), Role.MEMBER));
        nationOf.put(actor, n.id);
        return done("You joined " + n.name + ".", n, notices);
    }

    public Outcome leave(UUID actor) {
        Nation n = of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NOT_IN_NATION);
        }
        if (n.members.get(actor).role == Role.OWNER) {
            return Outcome.fail("The owner cannot leave: /nations transfer <player> or /nations disband.");
        }
        String name = n.members.remove(actor).name;
        nationOf.remove(actor);
        return done("You left " + n.name + ". Joining again needs a new invite.", n, toMembers(n, actor, name + " left " + n.name + "."));
    }

    public Outcome kick(UUID actor, String targetName) {
        Nation n = of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NOT_IN_NATION);
        }
        Role mine = n.members.get(actor).role;
        if (!mine.outranks(Role.MEMBER)) {
            return Outcome.fail("Only officers and the owner can kick.");
        }
        UUID target = n.memberNamed(targetName).orElse(null);
        if (target == null) {
            return Outcome.fail(targetName + " is not in " + n.name + ". /nations info lists its members.");
        }
        if (target.equals(actor)) {
            return Outcome.fail("Use /nations leave to leave.");
        }
        if (!mine.outranks(n.members.get(target).role)) {
            return Outcome.fail("You can only kick members below your rank.");
        }
        String name = n.members.remove(target).name;
        nationOf.remove(target);
        List<Outcome.Notice> notices = toMembers(n, actor, name + " was kicked from " + n.name + ".");
        notices.add(new Outcome.Notice(target, "You were kicked from " + n.name + "."));
        return done("Kicked " + name + ".", n, notices);
    }

    public Outcome promote(UUID actor, String targetName) {
        return rank(actor, targetName, true);
    }

    public Outcome demote(UUID actor, String targetName) {
        return rank(actor, targetName, false);
    }

    private Outcome rank(UUID actor, String targetName, boolean up) {
        Nation n = of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NOT_IN_NATION);
        }
        if (n.members.get(actor).role != Role.OWNER) {
            return Outcome.fail("Only the owner can " + (up ? "promote" : "demote") + ".");
        }
        UUID target = n.memberNamed(targetName).orElse(null);
        if (target == null) {
            return Outcome.fail(targetName + " is not in " + n.name + ". /nations info lists its members.");
        }
        Nation.Member m = n.members.get(target);
        if (m.role == Role.OWNER) {
            return Outcome.fail("The owner has the top rank already.");
        }
        if (up && m.role == Role.OFFICER) {
            return Outcome.fail(m.name + " is an officer already; /nations transfer " + m.name + " makes them owner.");
        }
        if (!up && m.role == Role.MEMBER) {
            return Outcome.fail(m.name + " is a member already.");
        }
        m.role = up ? Role.OFFICER : Role.MEMBER;
        return done(m.name + " is now " + m.role.label() + ".", n,
                List.of(new Outcome.Notice(target, "You are now " + m.role.label() + " of " + n.name + ".")));
    }

    public Outcome transfer(UUID actor, String targetName) {
        Nation n = of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NOT_IN_NATION);
        }
        if (n.members.get(actor).role != Role.OWNER) {
            return Outcome.fail("Only the owner can hand over the nation.");
        }
        UUID target = n.memberNamed(targetName).orElse(null);
        if (target == null) {
            return Outcome.fail(targetName + " is not in " + n.name + ". /nations info lists its members.");
        }
        if (target.equals(actor)) {
            return Outcome.fail("You are the owner already.");
        }
        n.members.get(target).role = Role.OWNER;
        n.members.get(actor).role = Role.OFFICER;
        String name = n.members.get(target).name;
        return done(name + " now owns " + n.name + ". You are an officer.", n,
                List.of(new Outcome.Notice(target, "You now own " + n.name + ".")));
    }

    public Outcome disband(UUID actor) {
        Nation n = of(actor).orElse(null);
        if (n == null) {
            return Outcome.fail(NOT_IN_NATION);
        }
        if (n.members.get(actor).role != Role.OWNER) {
            return Outcome.fail("Only the owner can disband the nation.");
        }
        List<Outcome.Notice> notices = toMembers(n, actor, n.name + " was disbanded.");
        n.members.keySet().forEach(nationOf::remove);
        nations.remove(n.id);
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put(n.key(), null);
        return new Outcome(true, n.name + " was disbanded.", changes, notices);
    }

    /** Keeps the stored name of a player current (call on join). Writes nothing if it did not change. */
    public Outcome seen(UUID player, String name) {
        Nation n = of(player).orElse(null);
        String clean = Names.playerName(name);
        if (n == null || n.members.get(player).name.equals(clean)) {
            return Outcome.info("");
        }
        n.members.get(player).name = clean;
        return done("", n, List.of());
    }

    // ---- reading ----

    /** The nation called {@code name}, or the viewer's own when null. */
    public Outcome info(UUID viewer, String name) {
        Nation n = name == null ? of(viewer).orElse(null) : named(name).orElse(null);
        if (n == null) {
            return Outcome.fail(name == null ? NOT_IN_NATION : noNation(name));
        }
        StringBuilder out = new StringBuilder(n.name).append(" (").append(n.members.size()).append(n.members.size() == 1 ? " member" : " members")
                .append(", owner ").append(n.ownerName()).append(")");
        for (Role r : new Role[] {Role.OWNER, Role.OFFICER, Role.MEMBER}) {
            List<String> names = n.members.values().stream().filter(m -> m.role == r).map(m -> m.name)
                    .sorted(String.CASE_INSENSITIVE_ORDER).toList();
            if (!names.isEmpty()) {
                out.append("\n  ").append(r.label()).append(": ").append(String.join(", ", names));
            }
        }
        if (n.members.containsKey(viewer) && !n.invites.isEmpty()) {
            out.append("\n  invited: ").append(String.join(", ", n.invites.values()));
        }
        return Outcome.info(out.toString());
    }

    public Outcome list() {
        if (nations.isEmpty()) {
            return Outcome.info("There are no nations yet. /nations create <name> founds one.");
        }
        List<String> lines = nations.values().stream().sorted(Comparator.comparing(n -> n.name.toLowerCase(Locale.ROOT)))
                .map(n -> n.name + " (" + n.members.size() + (n.members.size() == 1 ? " member" : " members") + ", owner " + n.ownerName() + ")").toList();
        return Outcome.info("Nations (" + lines.size() + "): " + String.join("; ", lines));
    }
}
