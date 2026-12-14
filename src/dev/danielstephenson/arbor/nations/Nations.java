package dev.danielstephenson.arbor.nations;

import dev.danielstephenson.arbor.api.ArborMod;
import dev.danielstephenson.arbor.api.ArgType;
import dev.danielstephenson.arbor.api.BossBar;
import dev.danielstephenson.arbor.api.CommandBuilder;
import dev.danielstephenson.arbor.api.ChunkPos;
import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.DataStore;
import dev.danielstephenson.arbor.api.Location;
import dev.danielstephenson.arbor.api.ModConfig;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import dev.danielstephenson.arbor.api.PlayerMove;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * A port of the core of the Spigot plugin Medieval Factions (Dans-Plugins) to Arbor, written from its documented
 * behaviour, under the name "nations": found a nation, invite players, join, leave, kick, roles, disband. All rules live in
 * the pure {@link NationBook}; this class reads the command, hands the player's UUID to the book, writes the
 * returned changes to the data store in one atomic save and delivers the messages. Data is only in
 * {@code arbor-data/nations/}; the world is never touched.
 */
public final class Nations implements ArborMod {
    private ModLogger log;
    private ModContext ctx;
    private DataStore store;
    private NationBook book;
    private DataStore claimStore;
    private DataStore powerStore;
    private Land land;
    private boolean territoryBar;
    /** The boss bar each player sees now (only while standing in a nation's land). */
    private final Map<UUID, BossBar> bars = new HashMap<>();

    @Override
    public String id() {
        return "nations";
    }

    @Override
    public void onLoad(ModContext context) {
        ctx = context;
        log = context.logger();
        store = context.data("nations");
        Map<String, String> stored = new HashMap<>();
        for (String key : store.keys()) {
            stored.put(key, store.get(key, ""));
        }
        book = new NationBook(stored, context.config().getInt("max-members", 50));
        book.problems().forEach(p -> log.warn("kept unreadable nation data untouched: " + p));

        claimStore = context.data("claims");
        powerStore = context.data("power");
        ModConfig cfg = context.config();
        land = new Land(book, readAll(claimStore), readAll(powerStore), cfg.getBoolean("limit-land", true),
                cfg.getInt("power-initial", 5) * 10, cfg.getInt("power-max", 20) * 10, cfg.getInt("power-gain-tenths", 1),
                cfg.getInt("power-death-loss", 1) * 10);
        territoryBar = cfg.getBoolean("territory-bar", true);
        land.problems().forEach(p -> log.warn("kept unreadable land data untouched: " + p));

        context.events().onPlayerJoin(p -> apply(book.seen(p.uuid(), p.name())));
        context.events().onPlayerDeath(d -> {
            apply(land.died(d.player().uuid()));
            refreshBars();
        });
        context.events().onPlayerMove(this::territory);
        context.events().onPlayerLeave(p -> bars.remove(p.uuid()));
        context.scheduler().runEvery(Math.max(1, cfg.getInt("power-gain-seconds", 60)) * 20L,
                () -> {
                    apply(land.gained(ctx.server().players().stream().map(Player::uuid).toList()));
                    refreshBars();
                });

        context.commands().command("nations")
                .literal("create", c -> c.argument("name", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book.create(me.uuid(), me.name(), a.string("name"), UUID.randomUUID()))))
                .literal("invite", c -> c.argument("player", ArgType.PLAYER).executes(s -> player(s, (me, a) -> {
                    Player target = a.player("player");
                    return book.invite(me.uuid(), target.uuid(), target.name());
                })))
                .literal("join", c -> c.argument("nation", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book.join(me.uuid(), me.name(), a.string("nation")))))
                .literal("leave", c -> c.executes(s -> player(s, (me, a) -> book.leave(me.uuid()))))
                .literal("kick", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book.kick(me.uuid(), a.string("player")))))
                .literal("promote", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book.promote(me.uuid(), a.string("player")))))
                .literal("demote", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book.demote(me.uuid(), a.string("player")))))
                .literal("transfer", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book.transfer(me.uuid(), a.string("player")))))
                .literal("disband", c -> c.executes(s -> player(s, (me, a) -> disband(me))))
                .literal("claim", c -> c.executes(s -> player(s, (me, a) -> land.claim(me.uuid(), me.location().chunk()))))
                .literal("unclaim", c -> c.executes(s -> player(s, (me, a) -> land.unclaim(me.uuid(), me.location().chunk()))))
                .literal("unclaimall", c -> c.executes(s -> player(s, (me, a) -> land.unclaimAll(me.uuid()))))
                .literal("map", c -> c.executes(s -> player(s, (me, a) ->
                        land.map(me.uuid(), me.location().chunk(), 10, 5))))
                .literal("power", c -> c.optionalArgument("nation", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        land.power(me.uuid(), a.has("nation") ? a.string("nation") : null))))
                .literal("info", c -> info(c))
                .literal("list", c -> c.executes(s -> reply(s, book.list())))
                .literal("help", c -> c.executes(s -> say(s, HELP)))
                // bare /nations: say what it can do instead of a parse error (executes also registers the tree)
                .executes(s -> say(s, HELP));
        log.info("loaded: /nations (" + book.size() + " nations on record, game " + context.gameVersion() + ")");
    }

    /** What /nations and /nations help print: every subcommand, grouped the way a new player meets them. */
    static final String HELP = "Nations: /nations list | info [nation] | power [nation]\n"
            + " Start or join: create <name> | join <nation> | leave\n"
            + " Land: claim | unclaim | unclaimall | map\n"
            + " Leaders: invite | kick | promote | demote | transfer <player> | disband";

    private static Map<String, String> readAll(DataStore from) {
        Map<String, String> out = new HashMap<>();
        for (String key : from.keys()) {
            out.put(key, from.get(key, ""));
        }
        return out;
    }

    /** Disbanding takes the nation's land with it, in the same operation. */
    private Outcome disband(Player me) {
        Nation n = book.of(me.uuid()).orElse(null);
        Outcome o = book.disband(me.uuid());
        if (!o.ok() || n == null) {
            return o;
        }
        Map<String, String> changes = new LinkedHashMap<>(o.changes());
        changes.putAll(land.dropAll(n.id));
        long freed = changes.keySet().stream().filter(k -> k.startsWith(Land.CLAIM_PREFIX)).count();
        String message = freed == 0 ? o.message()
                : o.message() + " Its " + freed + (freed == 1 ? " chunk" : " chunks") + " of land " + (freed == 1 ? "is" : "are") + " free to claim again.";
        return new Outcome(true, message, changes, o.notices());
    }

    /** The territory title: shown when the owner of the chunk under the player changes. */
    private void territory(PlayerMove e) {
        ChunkPos to = e.to().chunk();
        ChunkPos from = e.from().map(Location::chunk).orElse(null);
        if (to.equals(from)) {
            return;
        }
        showBar(e.player(), to);
        String[] title = land.territoryTitle(e.player().uuid(), from, to);
        if (title != null) {
            e.player().sendTitle(title[0], title[1]);
            log.info("title to " + e.player().name() + ": " + title[0] + " / " + title[1]);
        }
    }

    /** The territory boss bar: nation name, power and land, shown while the player stands in a nation's chunk. */
    private void showBar(Player player, ChunkPos at) {
        if (!territoryBar) {
            return;
        }
        BossBar old = bars.remove(player.uuid());
        Nation owner = land.ownerOf(at).orElse(null);
        if (old != null && (owner == null || !old.id().equals(barId(owner)))) {
            old.hide(player);
        }
        if (owner == null) {
            return;
        }
        BossBar bar = ctx.server().bossBar(barId(owner));
        paint(bar, owner);
        bar.show(player);
        bars.put(player.uuid(), bar);
        log.info("bar to " + player.name() + ": " + bar.id());
    }

    private static String barId(Nation owner) {
        return "nations:" + owner.id;
    }

    private void paint(BossBar bar, Nation owner) {
        float fill = land.barProgress(owner);
        bar.title(land.barTitle(owner)).progress(fill)
                .color(fill < 0.25f ? BossBar.Color.RED : fill < 0.6f ? BossBar.Color.YELLOW : BossBar.Color.GREEN);
    }

    /** Power changes over time and with every death: repaint the bars that are showing. */
    private void refreshBars() {
        for (Map.Entry<UUID, BossBar> e : Map.copyOf(bars).entrySet()) {
            BossBar bar = e.getValue();
            Optional<Nation> owner = book.byId(UUID.fromString(bar.id().substring("nations:".length())));
            if (owner.isPresent()) {
                paint(bar, owner.get());
            } else {
                // The nation was disbanded while the player stood in its land.
                ctx.server().player(e.getKey()).ifPresent(bar::hide);
                bars.remove(e.getKey());
            }
        }
    }

    private void info(CommandBuilder c) {
        c.optionalArgument("nation", ArgType.WORD).executes(s -> {
            UUID viewer = s.player().map(Player::uuid).orElse(new UUID(0, 0));
            reply(s, book.info(viewer, s.args().has("nation") ? s.args().string("nation") : null));
        });
    }

    /** Runs an operation for a player sender; the console has no nation. */
    private void player(CommandSender sender, BiFunction<Player, dev.danielstephenson.arbor.api.CommandArgs, Outcome> op) {
        Player me = sender.player().orElse(null);
        if (me == null) {
            say(sender, "Only a player can do that: the console has no nation. /nations list, info and power <nation> work here.");
            return;
        }
        reply(sender, op.apply(me, sender.args()));
    }

    private void reply(CommandSender sender, Outcome o) {
        apply(o);
        say(sender, o.message());
    }

    /** Writes the changes in one atomic save, then delivers the notices. */
    private void apply(Outcome o) {
        save(store, o.changes(), NationBook.PREFIX);
        save(claimStore, o.changes(), Land.CLAIM_PREFIX);
        save(powerStore, o.changes(), Land.POWER_PREFIX);
        for (Outcome.Notice n : o.notices()) {
            ctx.server().player(n.to()).ifPresent(p -> {
                p.sendMessage(n.message());
                log.info("message to " + p.name() + ": " + n.message());
            });
        }
    }

    /** Writes the changes whose key starts with {@code prefix} to {@code target} in one atomic save. */
    private static void save(DataStore target, Map<String, String> changes, String prefix) {
        Map<String, String> mine = new LinkedHashMap<>();
        changes.forEach((k, v) -> {
            if (k.startsWith(prefix)) {
                mine.put(k, v);
            }
        });
        if (!mine.isEmpty()) {
            target.setAll(mine);
        }
    }

    /** Replies and writes the same line to the server log (the real-server check reads the log). */
    private void say(CommandSender sender, String message) {
        sender.reply(message);
        log.info("reply to " + sender.name() + ": " + message.replace("\n", " | "));
    }
}
