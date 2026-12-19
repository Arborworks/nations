#!/usr/bin/env bash
# Real-server proof that a kill -9 never loses or corrupts a nation, its members, ranks or land: bots found nations,
# invite, join, claim, transfer, disband, the server is killed at several moments (straight after a success message,
# in the middle of a burst, in the middle of a disband), restarted on the same world, and the saved files are compared
# with what the log says was done. Modelled on the economy crash test and run-nations-test.sh.
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout, built: ./gradlew jars> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> /root/scratch/heavy-run.sh scripts/run-nations-crash-test.sh
#   (build/libs/nations.jar must exist: ./gradlew -ParborRepo=<arbor> jar)
#
# Rounds (each with its own bots and nations, one server kill each):
#  A. found, invite, join: kill the moment the join is acknowledged
#  B. a burst without waiting (found, invite, join, promote, 3 claims, unclaim, transfer): kill after 0.2 s
#  C. found, 2 claims, then disband, confirm and kill 0.05 s later: either the nation is whole, or gone (its claims may stay on
#     disk as orphans that the mod ignores and keeps; the server log must say so and nothing else is unreadable)
#  D. unclaimall confirmed and acknowledged, kill at once
#  E. after the restarts: new nations can claim the chunks of the disbanded one, and a clean stop keeps everything.
# After every restart the server log must show the mod loaded with its nations and no unreadable data except orphan claims.
# Loopback only (127.0.0.1), offline mode, our own server PID only.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25652}"
source "$ARBOR_REPO/scripts/test-server-lib.sh"

[ -f "$HERE/build/libs/nations.jar" ] || { echo "no $HERE/build/libs/nations.jar: build it first" >&2; exit 1; }
[ -f "$ARBOR_REPO/build/jars/arbor-agent.jar" ] || { echo "no arbor agent jar: run ./gradlew jars in $ARBOR_REPO" >&2; exit 1; }
arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -f "$DIR"/mods/*.jar
cp "$HERE/build/libs/nations.jar" "$DIR/mods/"
mkdir -p "$DIR/config"
printf 'limit-land=false\npower-gain-seconds=100000\n' > "$DIR/config/nations.properties"
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT_PY="$ARBOR_REPO/scripts/join_bot.py"
cd "$DIR"
BOT_PIDS=()
cleanup() { arbor_cleanup; for p in "${BOT_PIDS[@]:-}"; do [ -n "$p" ] && kill "$p" 2>/dev/null || true; done; }
trap cleanup EXIT

join_bots() { # tag name...   (bots only join; commands come from the console: execute as <name> run ...)
  local tag=$1; shift
  local n
  for n in "$@"; do
    python3 -I "$BOT_PY" "$PORT" "$n" "$(bot_stay 300)" --events > "bot_${n}_$tag.log" 2>&1 &
    BOT_PIDS+=($!)
    wait_for "$n joined the game" 60
  done
  sleep 3
}
as() { echo "execute as $1 run ${*:2}" >&3; }
at_chunk() { echo "tp $1 $(( $2 * 16 + 8 )) -60 $(( $3 * 16 + 8 ))" >&3; } # bot chunk-x chunk-z
claim() { at_chunk "$1" "$2" "$3"; as "$1" nations claim; }
kill_hard() { # kill -9 our own server PID: no save, no shutdown hook; then the bots' own PIDs
  kill -9 "$PID"; wait "$PID" 2>/dev/null || true; exec 3>&-; rm -f console.in; PID=""
  local p; for p in "${BOT_PIDS[@]:-}"; do [ -n "$p" ] && { kill "$p" 2>/dev/null || true; wait "$p" 2>/dev/null || true; }; done
  BOT_PIDS=()
}
restart() { # log: start again and check what the mod says about its data
  start_server "$1"
  wait_for 'loaded: /nations (' 60
  wait_for 'Done (' 240
  # the only data the mod may call unreadable after a kill: claims of a nation that no longer exists (a disband cut in two)
  if grep -E 'kept unreadable' "$1" | grep -v 'no such nation'; then echo "unreadable data after the kill (see $1)" >&2; exit 1; fi
}

# Compares the saved nations and claims with the log. ops: create:P:Nation invite:P:T join:P:Nation promote:P:T transfer:P:T
# leave:P claim:P:cx:cz unclaim:P:cx:cz unclaimall:P disband:P, in the order issued. The files must equal the state after the
# first j ops for some j from (acknowledged ops) to (all issued): a kill loses or keeps only unacknowledged ops, never half of one.
check_nations() { # server-log ops...
  local log=$1; shift
  python3 -I - "$log" "$@" <<'PY'
import os, re, sys
log, ops = sys.argv[1], [o.split(":") + ["", "", ""] for o in sys.argv[2:]]
text = open(log, errors="replace").read()

def pattern(op):
    k, p = op[0], op[1]
    return {
        "create": f"reply to {p}: Nation {op[2]} founded",
        "invite": f"reply to {p}: Invited {op[2]} to",
        "join": f"reply to {p}: You joined {op[2]}",
        "promote": f"reply to {p}: {op[2]} is now officer",
        "transfer": f"reply to {p}: {op[2]} now owns",
        "leave": f"reply to {p}: You left",
        "claim": f"reply to {p}: Claimed chunk {op[2]}, {op[3]} for",
        "unclaim": f"reply to {p}: Unclaimed chunk {op[2]}, {op[3]}.",
        "unclaimall": f"reply to {p}: Unclaimed all",
    }[k]

def acked_disband(p):  # "<Nation> was disbanded." as a reply to p
    return re.findall(rf"reply to {p}: \S+ was disbanded\.", text)

seen, acked = {}, 0
for op in ops:
    if op[0] == "disband":
        seen["d" + op[1]] = seen.get("d" + op[1], 0) + 1
        ok = len(acked_disband(op[1])) >= seen["d" + op[1]]
    else:
        p = pattern(op)
        seen[p] = seen.get(p, 0) + 1
        ok = text.count(p) >= seen[p]
    if ok: acked += 1
    else: break

def replay(n):
    nations, claims, of = {}, {}, {}   # nation -> {player: role}; chunk -> nation; player -> nation
    invites = {}
    for op in ops[:n]:
        k, p = op[0], op[1]
        if k == "create":
            nations[op[2]] = {p: "owner"}; of[p] = op[2]; invites[op[2]] = set()
        elif k == "invite":
            invites[of[p]].add(op[2])
        elif k == "join":
            nations[op[2]][p] = "member"; of[p] = op[2]; invites[op[2]].discard(p)
        elif k == "promote":
            nations[of[p]][op[2]] = "officer"
        elif k == "transfer":
            nations[of[p]][op[2]] = "owner"; nations[of[p]][p] = "officer"
        elif k == "leave":
            del nations[of[p]][p]; del of[p]
        elif k == "claim":
            claims[(int(op[2]), int(op[3]))] = of[p]
        elif k == "unclaim":
            claims.pop((int(op[2]), int(op[3])), None)
        elif k == "unclaimall":
            for c in [c for c, v in claims.items() if v == of[p]]: del claims[c]
        elif k == "disband":
            nn = of[p]
            for m in list(nations[nn]): del of[m]
            del nations[nn]; invites.pop(nn, None)
            for c in [c for c, v in claims.items() if v == nn]: del claims[c]
    return ({n: (dict(m), frozenset(invites.get(n, ()))) for n, m in nations.items()}, claims)

def unesc(s):
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "t": "\t"}.get(m.group(1), m.group(1)), s)

def read(path):
    out = {}
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                k, _, v = line.rstrip("\n").partition("=")
                out[unesc(k)] = unesc(v)
    return out

mine = {op[2] for op in ops if op[0] == "create"}
disk_n, uuid_name = {}, {}
for k, v in read("arbor-data/nations/nations.properties").items():
    if not k.startswith("n."): continue
    name, members, inv = None, {}, set()
    for l in v.split("\n"):
        if l.startswith("name="): name = l[5:]
        elif l.startswith("member."): members[l.split("=", 1)[0][7:]] = l.split("=", 1)[1]
        elif l.startswith("invite."): inv.add(l.split("=", 1)[1])
    uuid_name[k[2:]] = name
    if name in mine:
        owners = [u for u, r in members.items() if r.startswith("owner,")]
        assert len(owners) == 1, f"nation {name} has {len(owners)} owners: {members}"
        disk_n[name] = ({r.split(",", 1)[1]: r.split(",", 1)[0] for r in members.values()}, frozenset(inv))
disk_c = {}
for k, v in read("arbor-data/nations/claims.properties").items():
    if not k.startswith("c|"): continue
    dim, x, z = k[2:].rsplit("|", 2)
    if uuid_name.get(v) in mine:           # claims of a nation that no longer exists are orphans the mod ignores
        disk_c[(int(x), int(z))] = uuid_name[v]
for j in range(acked, len(ops) + 1):
    if replay(j) == (disk_n, disk_c):
        print(f"{acked} of {len(ops)} ops acknowledged; the files are the state after {j}: {sorted(disk_n)} claims {sorted(disk_c)}")
        sys.exit(0)
want = replay(acked)
print(f"FAIL: files nations={disk_n} claims={disk_c} match no state after {acked}..{len(ops)} ops; acknowledged state {want}", file=sys.stderr)
sys.exit(1)
PY
}

echo "== round A: found, invite, join; kill the moment the join is acknowledged"
start_server a1.log
wait_for 'loaded: /nations (' 60
wait_for 'Done (' 240
join_bots a1 NatA NatB
as NatA nations create Aland; wait_for "reply to NatA: Nation Aland founded" 20
as NatA nations invite NatB; wait_for "reply to NatA: Invited NatB to Aland" 20
as NatB nations join Aland; wait_for "reply to NatB: You joined Aland" 20
kill_hard
restart a2.log
check_nations a1.log create:NatA:Aland invite:NatA:NatB join:NatB:Aland

echo "== round B: a burst without waiting, kill after 0.2 s"
join_bots b2 NatC NatD
as NatC nations create Cland
as NatC nations invite NatD
as NatD nations join Cland
as NatC nations promote NatD
claim NatC 20 20
claim NatC 21 20
claim NatD 22 20
as NatC nations unclaim
as NatC nations transfer NatD
sleep 0.2
kill_hard
restart b3.log
# the unclaim runs where NatC stands: the chunk 22,20 is NatD's tp; so tp NatC first to keep ops deterministic
check_nations a2.log create:NatC:Cland invite:NatC:NatD join:NatD:Cland promote:NatC:NatD claim:NatC:20:20 claim:NatC:21:20 claim:NatD:22:20 unclaim:NatC:21:20 transfer:NatC:NatD

echo "== round C: found, 2 claims, then disband and kill 0.05 s later"
join_bots c3 NatE
as NatE nations create Eland; wait_for "reply to NatE: Nation Eland founded" 20
claim NatE 30 30; wait_for "reply to NatE: Claimed chunk 30, 30 for" 20
claim NatE 31 30; wait_for "reply to NatE: Claimed chunk 31, 30 for" 20
as NatE nations disband; wait_for "reply to NatE: Disband Eland" 20      # only asks; the confirm below disbands
as NatE nations disband confirm
sleep 0.05
kill_hard
restart c4.log
check_nations b3.log create:NatE:Eland claim:NatE:30:30 claim:NatE:31:30 disband:NatE

echo "== round D: unclaimall acknowledged, kill at once"
join_bots d4 NatF
as NatF nations create Fland; wait_for "reply to NatF: Nation Fland founded" 20
claim NatF 40 40; wait_for "reply to NatF: Claimed chunk 40, 40 for" 20
claim NatF 41 40; wait_for "reply to NatF: Claimed chunk 41, 40 for" 20
as NatF nations unclaimall; wait_for "reply to NatF: Release all 2 chunks of land of Fland" 20
as NatF nations unclaimall confirm; wait_for "reply to NatF: Unclaimed all 2 chunks of Fland" 20
kill_hard
restart d5.log
check_nations c4.log create:NatF:Fland claim:NatF:40:40 claim:NatF:41:40 unclaimall:NatF

echo "== round E: after the restarts: the disbanded land is free, new land is saved, a clean stop keeps everything"
join_bots e5 NatE NatG    # the server log of this round is d5.log (the last restart); e5 only tags the bots' logs
as NatE nations disband                      # Eland may or may not have survived the cut: the question or a refusal
wait_for "reply to NatE: " 20
as NatE nations disband confirm              # disbands a surviving Eland; refused again when it is already gone
wait_for "reply to NatE: \(Eland was disbanded\|You are not in a nation\)" 20
as NatG nations create Gland; wait_for "reply to NatG: Nation Gland founded" 20
claim NatG 30 30; wait_for "reply to NatG: Claimed chunk 30, 30 for Gland" 20     # Eland's old chunk is free now
claim NatG 50 50; wait_for "reply to NatG: Claimed chunk 50, 50 for Gland" 20
stop_server
for p in "${BOT_PIDS[@]:-}"; do [ -n "$p" ] && kill "$p" 2>/dev/null || true; done; BOT_PIDS=()
check_nations d5.log create:NatG:Gland claim:NatG:30:30 claim:NatG:50:50
check_nations a1.log create:NatA:Aland invite:NatA:NatB join:NatB:Aland
check_nations c4.log create:NatF:Fland claim:NatF:40:40 claim:NatF:41:40 unclaimall:NatF
for f in arbor-data/nations/*.tmp; do
  [ -e "$f" ] && echo "note: a leftover temp file survived (harmless): $f"
done
trap - EXIT
echo "nations crash test: PASS"
