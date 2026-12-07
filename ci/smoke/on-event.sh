#!/usr/bin/env bash
# on-event (FR-82): the exit handlers run at the end of a script, after the error that stops one, and after SIGTERM, before
# the shell ends with 143; SIGINT (Ctrl+C) cancels the line of a script, then its int handlers run and it goes on. The
# runtime of the image has what catching the signals needs (jdk.unsupported, by reflection). The cd and job-end handlers
# run in a script too.
. "$(dirname "$0")/common.sh"

"$PJ" -c 'on-event exit { e -> "bye " + e.exitCode } --name bye; "done"' < /dev/null > "$WORK/exit.txt"
cat "$WORK/exit.txt"
[ "$(cat "$WORK/exit.txt")" = "$(printf 'done\nbye 0')" ] || { echo "the exit handler did not run after the script" >&2; exit 1; }

set +e
"$PJ" -c 'on-event exit { e -> "stopped by " + e.error.getClass().simpleName } --name report; Files.readString(Path.of("absent"))' \
    < /dev/null > "$WORK/error.txt" 2>&1
code=$?
set -e
cat "$WORK/error.txt"
[ "$code" -eq 1 ] || { echo "expected exit code 1 after the error, got $code" >&2; exit 1; }
expect "$WORK/error.txt" "stopped by NoSuchFileException"

# SIGTERM: the handler runs from the shutdown hook, then the shell ends with 128 + 15.
"$PJ" -c "on-event exit { e -> \"cleanup \" + e.signal + \" \" + e.exitCode } --name cleanup; Files.writeString(Path.of(\"$WORK/ready\"), \"\"); Thread.sleep(60000)" \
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

# SIGINT: the line is cancelled, the int handler runs, then the next line. Job control (set -m): without it, bash starts
# a background command with SIGINT ignored, and the shell keeps ignoring it.
cat > "$WORK/int.pj" <<PJ
on-event int { e -> "int " + e.line.endsWith("sleep(60000)") } --name notice
\$ready = Files.writeString(Path.of("$WORK/int-ready"), ""); Thread.sleep(60000)
"next"
PJ
set -m
"$PJ" "$WORK/int.pj" < /dev/null > "$WORK/int.txt" 2>&1 &
pid=$!
set +m
for _ in $(seq 1 600); do
    [ -f "$WORK/int-ready" ] && break
    sleep 0.1
done
[ -f "$WORK/int-ready" ] || { cat "$WORK/int.txt"; kill -9 "$pid"; echo "the script did not start" >&2; exit 1; }
kill -INT "$pid"
set +e
wait "$pid"
code=$?
set -e
cat "$WORK/int.txt"
[ "$code" -eq 0 ] || { echo "expected exit code 0 after SIGINT and the int handler, got $code" >&2; exit 1; }
expect "$WORK/int.txt" "int true" "next"
# cd and job-end: the cd handler runs before the rest of the line; the job-end handler runs between two lines, and at the
# latest before the exit handlers: here the job often ends during the last line (the review of #268 saw it lost on macOS).
mkdir -p "$WORK/cd-demo"
cat > "$WORK/events.pj" <<PJ
on-event cd { e -> "cd " + e.directory.fileName } --name where
on-event job-end { e -> "job-end " + e.job.exitCode } --name jobs
cd "$WORK/cd-demo" && "after cd"
sh -c "exit 3" &
Thread.sleep(3000)
PJ
"$PJ" "$WORK/events.pj" < /dev/null > "$WORK/events.txt" 2>&1
cat "$WORK/events.txt"
expect "$WORK/events.txt" "cd cd-demo" "after cd" "job-end 3"
[ "$(grep -n "cd cd-demo" "$WORK/events.txt" | cut -d: -f1)" -lt "$(grep -n "after cd" "$WORK/events.txt" | cut -d: -f1)" ] \
    || { echo "the cd handler did not run before the rest of the line" >&2; exit 1; }
echo "on-event: OK"
