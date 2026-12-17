package dev.danielstephenson.arbor.nations;

import dev.danielstephenson.arbor.api.DataStore;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The nations in memory ({@link NationBook}, {@link Land}) together with the three data stores they are saved in
 * (nations, claims, power). Pure Java apart from the {@link DataStore} interface, so a test can drive it with a store that
 * dies or fails at any write.
 *
 * <p>The book and the land change their memory first and describe the change in an {@link Outcome}. {@link #run} writes
 * that change and, <b>if the write fails, throws the memory away and rebuilds it from the stores</b> (which a failed save
 * leaves exactly as they were), so the game never shows or later saves something the disk does not have. The player is
 * told "done" only after the save.
 *
 * <p>One action that touches two files (disband: the nation, then its land) saves the nation first. A kill between the two
 * leaves the nation gone and its claims on disk without a nation: those are ignored on load (kept, never deleted), so the
 * chunks are free exactly as after a finished disband.
 */
final class NationsState {
    /** The numbers {@link Land} needs (all in tenths of a power point where Land says so). */
    record Settings(int maxMembers, boolean limitLand, int initialTenths, int maxTenths, int gainTenths, int deathLossTenths) {
    }

    private final DataStore nationStore;
    private final DataStore claimStore;
    private final DataStore powerStore;
    private final Settings settings;
    private NationBook book;
    private Land land;
    private final List<String> problems = new ArrayList<>();

    NationsState(DataStore nationStore, DataStore claimStore, DataStore powerStore, Settings settings) {
        this.nationStore = nationStore;
        this.claimStore = claimStore;
        this.powerStore = powerStore;
        this.settings = settings;
        load();
    }

    NationBook book() {
        return book;
    }

    Land land() {
        return land;
    }

    /** What the last load found unreadable or inconsistent (kept on disk untouched). */
    List<String> problems() {
        return problems;
    }

    private static Map<String, String> readAll(DataStore from) {
        Map<String, String> out = new HashMap<>();
        for (String key : from.keys()) {
            out.put(key, from.get(key, ""));
        }
        return out;
    }

    private void load() {
        NationBook b = new NationBook(readAll(nationStore), settings.maxMembers());
        Land l = new Land(b, readAll(claimStore), readAll(powerStore), settings.limitLand(), settings.initialTenths(),
                settings.maxTenths(), settings.gainTenths(), settings.deathLossTenths());
        book = b;
        land = l;
        problems.clear();
        b.problems().forEach(p -> problems.add("nation data " + p));
        l.problems().forEach(p -> problems.add("land data " + p));
    }

    /**
     * Runs an operation that changes memory and returns its {@link Outcome}, then saves the outcome's changes. A failed
     * save rebuilds the memory from the stores and answers with a refusal that says nothing changed.
     */
    Outcome run(Supplier<Outcome> operation) {
        Outcome o;
        try {
            o = operation.get();
        } catch (RuntimeException e) {
            load();
            throw e;
        }
        if (!o.ok() || o.changes().isEmpty()) {
            return o;
        }
        return save(o);
    }

    /** Disbanding takes the nation's land with it, in the same operation (two files: nation first, then land). */
    Outcome disband(UUID actor) {
        return run(() -> {
            Nation n = book.of(actor).orElse(null);
            Outcome o = book.disband(actor);
            if (!o.ok() || n == null) {
                return o;
            }
            Map<String, String> changes = new LinkedHashMap<>(o.changes());
            changes.putAll(land.dropAll(n.id));
            long freed = changes.keySet().stream().filter(k -> k.startsWith(Land.CLAIM_PREFIX)).count();
            String message = freed == 0 ? o.message()
                    : o.message() + " Its " + freed + (freed == 1 ? " chunk" : " chunks") + " of land " + (freed == 1 ? "is" : "are") + " free to claim again.";
            return new Outcome(true, message, changes, o.notices());
        });
    }

    private Outcome save(Outcome o) {
        Map<String, String> nations = part(o.changes(), NationBook.PREFIX);
        Map<String, String> claims = part(o.changes(), Land.CLAIM_PREFIX);
        Map<String, String> power = part(o.changes(), Land.POWER_PREFIX);
        boolean first = true;
        String failure = null;
        for (var step : List.of(Map.entry(nationStore, nations), Map.entry(claimStore, claims), Map.entry(powerStore, power))) {
            if (step.getValue().isEmpty()) {
                continue;
            }
            try {
                step.getKey().setAll(step.getValue());
            } catch (UncheckedIOException e) {
                if (first) {
                    // nothing reached the disk: forget the in-memory change
                    load();
                    return Outcome.fail("Could not save that: the server could not write its data (disk full or not writable?). "
                            + "Nothing was changed; tell a server admin.");
                }
                // an earlier file is already saved; what is left (claims of a nation that no longer exists) is ignored on load
                failure = e.getMessage();
            }
            first = false;
        }
        if (failure != null) {
            // rebuild from disk: memory then equals what a restart would load
            load();
            return new Outcome(true, o.message() + " (Warning: the server could not finish saving the land: " + failure
                    + ". The nation is gone; its land is free.)", o.changes(), o.notices());
        }
        return o;
    }

    private static Map<String, String> part(Map<String, String> changes, String prefix) {
        Map<String, String> mine = new LinkedHashMap<>();
        changes.forEach((k, v) -> {
            if (k.startsWith(prefix)) {
                mine.put(k, v);
            }
        });
        return mine;
    }
}
