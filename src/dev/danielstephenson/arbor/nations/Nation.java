package dev.danielstephenson.arbor.nations;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * One nation: a name, its members (by player UUID, with the last name seen and a role) and pending invites.
 * Stored as one line-based text value; parse errors throw {@link IllegalArgumentException}.
 */
public final class Nation {
    /** A member: last known name and role. */
    public static final class Member {
        public String name;
        public Role role;

        Member(String name, Role role) {
            this.name = name;
            this.role = role;
        }
    }

    public final UUID id;
    public final String name;
    final Map<UUID, Member> members = new LinkedHashMap<>();
    /** Invited player id to the name they had when invited. */
    final Map<UUID, String> invites = new LinkedHashMap<>();
    /** Lines this version does not know (a newer version wrote them): kept and written back unchanged, never dropped. */
    final java.util.List<String> unknown = new java.util.ArrayList<>();

    Nation(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public Map<UUID, Member> members() {
        return Collections.unmodifiableMap(members);
    }

    public boolean invited(UUID player) {
        return invites.containsKey(player);
    }

    public Optional<UUID> memberNamed(String playerName) {
        return members.entrySet().stream().filter(e -> e.getValue().name.equalsIgnoreCase(playerName))
                .map(Map.Entry::getKey).findFirst();
    }

    public UUID owner() {
        return members.entrySet().stream().filter(e -> e.getValue().role == Role.OWNER)
                .map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    public String ownerName() {
        return members.get(owner()).name;
    }

    String key() {
        return NationBook.PREFIX + id;
    }

    String serialize() {
        StringBuilder out = new StringBuilder("name=").append(name).append('\n');
        members.forEach((id, m) -> out.append("member.").append(id).append('=').append(m.role.label()).append(',').append(m.name).append('\n'));
        invites.forEach((id, n) -> out.append("invite.").append(id).append('=').append(n).append('\n'));
        unknown.forEach(line -> out.append(line).append('\n'));
        return out.toString();
    }

    static Nation parse(UUID id, String text) {
        String name = null;
        Map<UUID, Member> members = new LinkedHashMap<>();
        Map<UUID, String> invites = new LinkedHashMap<>();
        java.util.List<String> unknown = new java.util.ArrayList<>();
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("bad line: " + line);
            }
            String k = line.substring(0, eq);
            String v = line.substring(eq + 1);
            if (k.equals("name")) {
                name = v;
            } else if (k.startsWith("member.")) {
                int comma = v.indexOf(',');
                if (comma < 0) {
                    throw new IllegalArgumentException("bad member: " + line);
                }
                members.put(UUID.fromString(k.substring(7)),
                        new Member(v.substring(comma + 1), Role.valueOf(v.substring(0, comma).toUpperCase(Locale.ROOT))));
            } else if (k.startsWith("invite.")) {
                invites.put(UUID.fromString(k.substring(7)), v);
            } else {
                unknown.add(line);   // a newer version may add keys: keep them, write them back unchanged
            }
        }
        if (name == null || Names.problem(name) != null) {
            throw new IllegalArgumentException("missing or invalid name");
        }
        if (members.values().stream().filter(m -> m.role == Role.OWNER).count() != 1) {
            throw new IllegalArgumentException("a nation needs exactly one owner");
        }
        Nation nation = new Nation(id, name);
        nation.members.putAll(members);
        nation.invites.putAll(invites);
        nation.unknown.addAll(unknown);
        return nation;
    }
}
