#!/usr/bin/env bash
# Proves nations on a real 26.3 server with the arbor agent, a fresh flat world and arbor's scripted client
# (scripts/join_bot.py there, --events mode), using arbor's own test-server helpers. Two bots, Alice and
# Bob, are online so commands can run as them (execute as <bot> run nations ...).
#
#   JAVA_HOME=<jdk 25> MC_SERVER_JAR=<official server.jar> ARBOR_REPO=<arbor checkout> \
#     ARBOR_SERVER_DIR=<empty folder with the accepted eula.txt> scripts/run-nations-test.sh
#
# 1. create, name rules, invite/join, info, list, roles, kick, leave, disband (each reply read from the log).
# 2. Same world after a restart: the nation, its roles and members survived; data is only in arbor-data/nations/.
# 3. The mod removed (the plain game): the world loads with no ERROR line.
# Loopback only (127.0.0.1), offline mode; the server is stopped by its own PID every time.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
: "${MC_SERVER_JAR:?set MC_SERVER_JAR to the official server jar}"
: "${ARBOR_SERVER_DIR:?set ARBOR_SERVER_DIR to the test server folder}"
if [ -z "${ARBOR_REPO:-}" ]; then ARBOR_REPO="$HERE/../arbor"; fi
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
DIR="$ARBOR_SERVER_DIR"
PORT="${ARBOR_PORT:-25640}"
source "$ARBOR_REPO/scripts/test-server-lib.sh"

arbor_port_free "$PORT" || { echo "port $PORT is in use; set ARBOR_PORT" >&2; exit 1; }
arbor_prepare_dir "$DIR" "$PORT" 1
rm -f "$DIR"/mods/*.jar
cp "$HERE/build/libs/nations.jar" "$DIR/mods/"
# An Arbor checkout between releases may report an older version than requires-arbor and refuse the mod: ARBOR_TEST_REQUIRES=<that version> rewrites requires-arbor in the COPY under test only.
if [ -n "${ARBOR_TEST_REQUIRES:-}" ]; then
  python3 -I - "$DIR/mods/nations.jar" "$ARBOR_TEST_REQUIRES" <<'PY'
import sys, zipfile, shutil, re
jar, ver = sys.argv[1], sys.argv[2]
tmp = jar + ".tmp"
with zipfile.ZipFile(jar) as zin, zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as zout:
    for i in zin.infolist():
        data = zin.read(i.filename)
        if i.filename == "arbor-mod.properties":
            data = re.sub(rb"(?m)^requires-arbor=.*$", b"requires-arbor=" + ver.encode(), data)
        zout.writestr(i, data)
shutil.move(tmp, jar)
PY
fi
export ARBOR_AGENT="$ARBOR_REPO/build/jars/arbor-agent.jar"
BOT="$ARBOR_REPO/scripts/join_bot.py"
as() { echo "execute as $1 run ${*:2}" >&3; }
cue() { echo "tellraw $1 \"arbor-cue $2\"" >&3; }
wait_in() { for _ in $(seq 1 "$3"); do grep -q -- "$2" "$1" && return 0; sleep 1; done; echo "timed out waiting in $1 for: $2" >&2; exit 1; }
cd "$DIR"
trap arbor_cleanup EXIT

join_bots() { # log suffix
  python3 -I "$BOT" "$PORT" Alice 150 --events > "alice$1.log" 2>&1 &
  ALICE_PID=$!
  python3 -I "$BOT" "$PORT" Bob 150 --events > "bob$1.log" 2>&1 &
  BOB_PID=$!
  wait_for 'Alice joined the game' 40
  wait_for 'Bob joined the game' 40
  sleep 2
}
bots_leave() {
  cue Alice leave; cue Bob leave
  wait "$ALICE_PID" "$BOB_PID" || true
}
# run a command as a bot and wait for its reply line among the lines logged after the command (a basic regex)
says() { # bot reply-pattern command...
  local who=$1 pat=$2 n; shift 2
  n=$(wc -l < "$LOG")
  as "$who" "$@"
  for _ in $(seq 1 30); do
    tail -n +"$((n + 1))" "$LOG" | grep -q -- "reply to $who: .*$pat" && return 0
    sleep 1
  done
  echo "timed out: no reply to $who matching: $pat (after: $*)" >&2; tail -20 "$LOG" >&2; exit 1
}

# ---- 1. first run ----
start_server console.log
wait_for '1 mod(s) loaded' 60
wait_for 'loaded: /nations (0 nations on record, game 26.3)' 60
wait_for 'Done (' 240
join_bots ""

says Alice 'Nation Camelot founded' nations create Camelot
echo "proof: create"
says Alice 'You are already in Camelot' nations create Other
says Bob 'already exists' nations create camelot
says Bob 'characters' nations create x
says Bob 'letters, digits' nations create 'bad.name'
echo "proof: names are validated and unique case-insensitively; a member cannot found a second nation"
says Bob 'You were not invited' nations join Camelot
says Alice 'Invited Bob to Camelot' nations invite Bob
wait_for 'message to Bob: Alice invited you to Camelot' 20
says Bob 'You joined Camelot' nations join camelot
wait_for 'message to Alice: Bob joined Camelot' 20
echo "proof: invite, notice to the invitee, join (name case-insensitive), notice to the owner"
says Alice 'Camelot (2 members, owner Alice) | .*owner: Alice | .*member: Bob' nations info
says Bob 'Camelot (2 members, owner Alice)' nations info Camelot
says Alice 'Camelot (2 members, owner Alice)' nations list
echo "proof: info and list"
says Bob 'Only officers and the owner can invite' nations invite Alice
says Bob 'Only the owner can promote' nations promote Alice
says Bob 'Only the owner can disband' nations disband
says Alice 'The owner cannot leave' nations leave
echo "proof: permission checks (member cannot invite, promote, disband; owner cannot leave)"
says Alice 'Bob is now officer' nations promote Bob
wait_for 'message to Bob: You are now officer of Camelot' 20
says Alice 'Bob is now member' nations demote Bob
says Bob 'You left Camelot' nations leave
says Alice 'Invited Bob' nations invite Bob
says Bob 'You joined Camelot' nations join Camelot
says Alice 'Kicked Bob' nations kick bob
wait_for 'message to Bob: You were kicked from Camelot' 20
echo "proof: promote, demote, leave, kick"
says Bob 'Nation Mercia founded' nations create Mercia
says Alice 'Camelot (1 member, owner Alice); Mercia (1 member, owner Bob)' nations list
says Bob 'Mercia was disbanded' nations disband
says Alice 'Camelot (1 member, owner Alice)' nations list
echo "proof: a second nation, listed, disbanded"
# leave Bob as an officer of Camelot with a pending invite for the restart check
says Alice 'Invited Bob' nations invite Bob
says Bob 'You joined Camelot' nations join Camelot
says Alice 'Bob is now officer' nations promote Bob
bots_leave
stop_server
grep -E 'nations|arbor' console.log | grep -v hooked | head -40 || true
ls arbor-data/
[ "$(ls arbor-data)" = "nations" ] || { echo "data outside arbor-data/nations/: $(ls arbor-data)" >&2; exit 1; }
[ "$(grep -c '^n\.' arbor-data/nations/nations.properties)" = 1 ] || { echo "expected exactly one saved nation" >&2; cat arbor-data/nations/*; exit 1; }
echo "proof: the data store holds one nation, only under arbor-data/nations/"

# ---- 2. second run, same world ----
start_server console2.log
wait_for 'loaded: /nations (1 nations on record, game 26.3)' 60
wait_for 'Done (' 240
join_bots 2
says Alice 'Camelot (2 members, owner Alice) | .*officer: Bob' nations info
says Bob 'Camelot (2 members, owner Alice)' nations info
echo "proof: after a restart the nation, its members and roles survived (looked up by UUID)"
says Alice 'already in Camelot' nations create Mercia
says Alice 'Camelot was disbanded' nations disband
says Alice 'Nation Mercia founded' nations create Mercia
bots_leave
stop_server
grep -E 'nations|arbor' console2.log | grep -v hooked | head -20 || true

# ---- 3. the mod removed: the plain game, same world ----
rm -f "$DIR"/mods/*.jar
start_server_vanilla console3.log
wait_for 'Done (' 240
sleep 2
stop_server
if grep -E '^\[[0-9:]+\] \[[^]]*/ERROR\]' console3.log; then
  echo "the plain game logged an ERROR" >&2; exit 1
fi
if grep -E '^\[[0-9:]+\] \[[^]]*/WARN\]' console3.log | grep -iE 'nations|arbor'; then
  echo "the plain game warned about the world" >&2; exit 1
fi
echo "proof: mod removed, the plain game loaded the world with no ERROR lines"

trap - EXIT
