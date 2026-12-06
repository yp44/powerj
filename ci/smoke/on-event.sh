#!/usr/bin/env bash
# on-event (FR-82): the exit handlers run at the end of a script, after the error that stops one, and after SIGTERM, before
# the shell ends with 143. The runtime of the image has what catching the signal needs (jdk.unsupported, by reflection).
. "$(dirname "$0")/common.sh"

"$PJ" -c 'on-event exit { e -> "bye " + e.exitCode }; "done"' < /dev/null > "$WORK/exit.txt"
cat "$WORK/exit.txt"
[ "$(cat "$WORK/exit.txt")" = "$(printf 'done\nbye 0')" ] || { echo "the exit handler did not run after the script" >&2; exit 1; }

set +e
"$PJ" -c 'on-event exit { e -> "stopped by " + e.error.getClass().simpleName }; Files.readString(Path.of("absent"))' \
    < /dev/null > "$WORK/error.txt" 2>&1
code=$?
set -e
cat "$WORK/error.txt"
[ "$code" -eq 1 ] || { echo "expected exit code 1 after the error, got $code" >&2; exit 1; }
expect "$WORK/error.txt" "stopped by NoSuchFileException"

# SIGTERM: the handler runs from the shutdown hook, then the shell ends with 128 + 15.
"$PJ" -c "on-event exit { e -> \"cleanup \" + e.signal + \" \" + e.exitCode }; Files.writeString(Path.of(\"$WORK/ready\"), \"\"); Thread.sleep(60000)" \
    < /dev/null > "$WORK/term.txt" 2>&1 &
pid=$!
for _ in $(seq 1 600); do
    [ -f "$WORK/ready" ] && break
    sleep 0.1
done
[ -f "$WORK/ready" ] || { cat "$WORK/term.txt"; kill -9 "$pid"; echo "the script did not start" >&2; exit 1; }
kill -TERM "$pid"
set +e
wait "$pid"
code=$?
set -e
cat "$WORK/term.txt"
[ "$code" -eq 143 ] || { echo "expected exit code 143 after SIGTERM, got $code" >&2; exit 1; }
expect "$WORK/term.txt" "cleanup TERM 143"
echo "on-event: OK"
