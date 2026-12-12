package dev.danielstephenson.arbor.nations;

import java.util.Locale;

/** A member's rank in a nation. Higher ranks may do more: see {@link NationBook}. */
public enum Role {
    MEMBER, OFFICER, OWNER;

    /** Whether this role is strictly above {@code other}. */
    public boolean outranks(Role other) {
        return ordinal() > other.ordinal();
    }

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}
