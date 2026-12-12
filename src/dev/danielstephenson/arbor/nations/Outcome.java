package dev.danielstephenson.arbor.nations;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a {@link NationBook} operation did: whether it worked, the line for the actor, the data-store
 * changes to write in one atomic save (a null value removes the key) and messages for other players.
 */
public record Outcome(boolean ok, String message, Map<String, String> changes, List<Notice> notices) {
    /** A message for another player (delivered only if they are online). */
    public record Notice(UUID to, String message) {
    }

    static Outcome fail(String message) {
        return new Outcome(false, message, Map.of(), List.of());
    }

    static Outcome info(String message) {
        return new Outcome(true, message, Map.of(), List.of());
    }
}
