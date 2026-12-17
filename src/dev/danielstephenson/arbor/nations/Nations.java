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
    private NationsState state;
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
        ModConfig cfg = context.config();
        // Reading the stores throws if a file is unreadable: the mod then does not start, and nothing is overwritten.
        state = new NationsState(context.data("nations"), context.data("claims"), context.data("power"),
                new NationsState.Settings(cfg.getInt("max-members", 50), cfg.getBoolean("limit-land", true),
                        cfg.getInt("power-initial", 5) * 10, cfg.getInt("power-max", 20) * 10, cfg.getInt("power-gain-tenths", 1),
                        cfg.getInt("power-death-loss", 1) * 10));
        territoryBar = cfg.getBoolean("territory-bar", true);
        state.problems().forEach(p -> log.warn("kept unreadable " + p + " (left on disk untouched)"));

        context.events().onPlayerJoin(p -> apply(state.run(() -> book().seen(p.uuid(), p.name()))));
        context.events().onPlayerDeath(d -> {
            apply(state.run(() -> land().died(d.player().uuid())));
            refreshBars();
        });
        context.events().onPlayerMove(this::territory);
        context.events().onPlayerLeave(p -> bars.remove(p.uuid()));
        context.scheduler().runEvery(Math.max(1, cfg.getInt("power-gain-seconds", 60)) * 20L,
                () -> {
                    apply(state.run(() -> land().gained(ctx.server().players().stream().map(Player::uuid).toList())));
                    refreshBars();
                });

        context.commands().command("nations")
                .literal("create", c -> c.argument("name", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book().create(me.uuid(), me.name(), a.string("name"), UUID.randomUUID()))))
                .literal("invite", c -> c.argument("player", ArgType.PLAYER).executes(s -> player(s, (me, a) -> {
                    Player target = a.player("player");
                    return book().invite(me.uuid(), target.uuid(), target.name());
                })))
                .literal("join", c -> c.argument("nation", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book().join(me.uuid(), me.name(), a.string("nation")))))
                .literal("leave", c -> c.executes(s -> player(s, (me, a) -> book().leave(me.uuid()))))
                .literal("kick", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book().kick(me.uuid(), a.string("player")))))
                .literal("promote", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book().promote(me.uuid(), a.string("player")))))
                .literal("demote", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book().demote(me.uuid(), a.string("player")))))
                .literal("transfer", c -> c.argument("player", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        book().transfer(me.uuid(), a.string("player")))))
                .literal("disband", c -> c.optionalArgument("confirm", ArgType.WORD)
                        .executes(s -> guarded(s, "disband", n -> "Disband " + n.name + "? Its " + n.members().size()
                                + (n.members().size() == 1 ? " member is" : " members are") + " set free and its land is released. This cannot be undone.",
                                false, state::disband)))
                .literal("claim", c -> c.executes(s -> player(s, (me, a) -> land().claim(me.uuid(), me.location().chunk()))))
                .literal("unclaim", c -> c.executes(s -> player(s, (me, a) -> land().unclaim(me.uuid(), me.location().chunk()))))
                .literal("unclaimall", c -> c.optionalArgument("confirm", ArgType.WORD)
                        .executes(s -> guarded(s, "unclaimall", n -> {
                            long chunks = land().claimedBy(n.id);
                            return "Release all " + chunks + (chunks == 1 ? " chunk" : " chunks") + " of land of " + n.name
                                    + "? Anyone can claim it afterwards. This cannot be undone.";
                        }, true, who -> state.run(() -> land().unclaimAll(who)))))
                .literal("map", c -> c.executes(s -> player(s, (me, a) ->
                        land().map(me.uuid(), me.location().chunk(), 10, 5))))
                .literal("power", c -> c.optionalArgument("nation", ArgType.WORD).executes(s -> player(s, (me, a) ->
                        land().power(me.uuid(), a.has("nation") ? a.string("nation") : null))))
                .literal("info", c -> info(c))
                .literal("list", c -> c.executes(s -> reply(s, book().list())))
                .literal("help", c -> c.executes(s -> say(s, HELP)))
                // bare /nations: say what it can do instead of a parse error (executes also registers the tree)
                .executes(s -> say(s, HELP));
        log.info("loaded: /nations (" + book().size() + " nations on record, game " + context.gameVersion() + ")");
    }

    /** What /nations and /nations help print: every subcommand, grouped the way a new player meets them. */
    static final String HELP = "Nations: /nations list | info [nation] | power [nation]\n"
            + " Start or join: create <name> | join <nation> | leave\n"
            + " Land: claim | unclaim | unclaimall | map\n"
            + " Leaders: invite | kick | promote | demote | transfer <player> | disband (asks first)";

    private NationBook book() {
        return state.book();
    }

    private Land land() {
        return state.land();
    }

    /** The territory title: shown when the owner of the chunk under the player changes. */
    private void territory(PlayerMove e) {
        ChunkPos to = e.to().chunk();
        ChunkPos from = e.from().map(Location::chunk).orElse(null);
        if (to.equals(from)) {
            return;
        }
        showBar(e.player(), to);
        String[] title = land().territoryTitle(e.player().uuid(), from, to);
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
        Nation owner = land().ownerOf(at).orElse(null);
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
        float fill = land().barProgress(owner);
        bar.title(land().barTitle(owner)).progress(fill)
                .color(fill < 0.25f ? BossBar.Color.RED : fill < 0.6f ? BossBar.Color.YELLOW : BossBar.Color.GREEN);
    }

    /** Power changes over time and with every death: repaint the bars that are showing. */
    private void refreshBars() {
        for (Map.Entry<UUID, BossBar> e : Map.copyOf(bars).entrySet()) {
            BossBar bar = e.getValue();
            Optional<Nation> owner = book().byId(UUID.fromString(bar.id().substring("nations:".length())));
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
            reply(s, book().info(viewer, s.args().has("nation") ? s.args().string("nation") : null));
        });
    }

    private final Confirm confirm = new Confirm();

    /**
     * Destructive owner commands ask first: without {@code confirm} the player gets the question (and a clickable [Confirm]) and
     * nothing changes; with it the request made in the last 30 seconds is taken and {@code act} runs. The question names the nation,
     * its member count and (for land) its chunk count, and the answer only counts if all of them are still the same. A command that
     * the book would refuse anyway (no nation, not the owner, no land to release) runs at once: nothing could change.
     */
    private void guarded(CommandSender sender, String sub, java.util.function.Function<Nation, String> question, boolean needsLand,
            java.util.function.Function<UUID, Outcome> act) {
        Player me = sender.player().orElse(null);
        if (me == null) {
            say(sender, "Only a player can do that: the console has no nation. /nations list, info and power <nation> work here.");
            return;
        }
        Nation n = book().of(me.uuid()).orElse(null);
        long chunks = n == null ? 0 : land().claimedBy(n.id);
        if (n == null || n.members().get(me.uuid()).role != Role.OWNER || needsLand && chunks == 0) {
            reply(sender, act.apply(me.uuid()));
            return;
        }
        String snapshot = sub + "|" + n.id + "|" + n.members().size() + "|" + chunks;
        String command = "nations " + sub + " confirm";
        if (!(sender.args().has("confirm") && sender.args().string("confirm").equalsIgnoreCase("confirm"))) {
            confirm.ask(me.uuid(), snapshot);
            Confirm.prompt(me, question.apply(n), command);
            log.info("reply to " + me.name() + ": " + question.apply(n) + " [Confirm] /" + command);
            return;
        }
        if (!confirm.take(me.uuid(), snapshot)) {
            say(sender, "Nothing to confirm: run /nations " + sub + " first (a request lasts " + Confirm.TTL_SECONDS
                    + " seconds, and is void when the nation's members or land changed). Nothing was changed.");
            return;
        }
        reply(sender, act.apply(me.uuid()));
    }

    /** Runs an operation for a player sender; the console has no nation. */
    private void player(CommandSender sender, BiFunction<Player, dev.danielstephenson.arbor.api.CommandArgs, Outcome> op) {
        Player me = sender.player().orElse(null);
        if (me == null) {
            say(sender, "Only a player can do that: the console has no nation. /nations list, info and power <nation> work here.");
            return;
        }
        reply(sender, state.run(() -> op.apply(me, sender.args())));
    }

    private void reply(CommandSender sender, Outcome o) {
        apply(o);
        say(sender, o.message());
    }

    /** Delivers the notices of an outcome that {@link NationsState#run} has already saved. */
    private void apply(Outcome o) {
        for (Outcome.Notice n : o.notices()) {
            ctx.server().player(n.to()).ifPresent(p -> {
                p.sendMessage(n.message());
                log.info("message to " + p.name() + ": " + n.message());
            });
        }
    }

    /** Replies and writes the same line to the server log (the real-server check reads the log). */
    private void say(CommandSender sender, String message) {
        sender.reply(message);
        log.info("reply to " + sender.name() + ": " + message.replace("\n", " | "));
    }
}
