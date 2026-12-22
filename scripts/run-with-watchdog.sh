#!/usr/bin/env bash
# run-with-watchdog.sh <minutes> <command...>
# Runs the command. If it takes longer than <minutes>, prints what every Java process is doing and how much memory is left, then
# stops the command, so that a frozen CI job fails with its cause in the log (CI run 51008775833 hung for an hour without one).
set -u
minutes=$1
shift
# Git Bash on Windows has no process groups to stop; the job's own time limit does it there.
if [ "$(uname -s)" != "Linux" ]; then exec "$@"; fi

setsid "$@" &
command_pid=$!
limit=$((SECONDS + minutes * 60))
while kill -0 "$command_pid" 2>/dev/null; do
  if [ "$SECONDS" -ge "$limit" ]; then
    echo "::error::no end after $minutes minutes; thread dumps and memory follow"
    free -m
    ps -eo pid,rss,etimes,pcpu,args --sort=-rss | cut -c1-200 | head -n 15
    for pid in $(pgrep -x java); do
      echo "=== Java process $pid"
      timeout 30 "${JAVA_HOME:+$JAVA_HOME/bin/}jstack" -l "$pid" 2>&1 || echo "(it does not answer)"
    done
    kill -TERM -- "-$command_pid" 2>/dev/null
    sleep 10
    kill -KILL -- "-$command_pid" 2>/dev/null
    exit 124
  fi
  sleep 2
done
wait "$command_pid"
