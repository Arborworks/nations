package dev.danielstephenson.arbor.nations;

import dev.danielstephenson.arbor.api.ArborMod;
import dev.danielstephenson.arbor.api.ArgType;
import dev.danielstephenson.arbor.api.CommandBuilder;
import dev.danielstephenson.arbor.api.CommandSender;
import dev.danielstephenson.arbor.api.DataStore;
import dev.danielstephenson.arbor.api.ModContext;
import dev.danielstephenson.arbor.api.ModLogger;
import dev.danielstephenson.arbor.api.Player;
import java.util.HashMap;
import java.util.Map;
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

        context.events().onPlayerJoin(p -> apply(book.seen(p.uuid(), p.name())));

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
                .literal("disband", c -> c.executes(s -> player(s, (me, a) -> book.disband(me.uuid()))))
                .literal("info", c -> info(c))
                .literal("list", c -> c.executes(s -> reply(s, book.list())))
                .register();
        log.info("loaded: /nations (" + book.size() + " nations on record, game " + context.gameVersion() + ")");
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
            say(sender, "Only a player can do that.");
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
        if (!o.changes().isEmpty()) {
            store.setAll(o.changes());
        }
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
