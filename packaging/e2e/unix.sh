#!/usr/bin/env bash
# End-to-end test on Linux: installs the packaged app, updates it in place, then uninstalls it.
# Usage: unix.sh <app folder of version A> <version A> <zip of version B> <version B>
set -euo pipefail
A="$1"; VA="$2"; ZIP="$3"; VB="$4"
T="$(mktemp -d)"; export HOME="$T/home" XDG_DATA_HOME="$T/data"; mkdir -p "$HOME" "$XDG_DATA_HOME"
DIR="$XDG_DATA_HOME/m3e-launcher/app"; EXE="$DIR/bin/M3E Launcher"
fail() { echo "FAIL: $*" >&2; exit 1; }
version() { "$EXE" "--version-file=$T/v" >/dev/null; sed -n 1p "$T/v"; }

"$A/bin/M3E Launcher" --setup --silent
[ "$(version)" = "$VA" ] || fail "installed version is $(version)"
[ "$(sed -n 2p "$T/v")" = "NEW" ] || fail "format is $(sed -n 2p "$T/v")"
[ -f "$XDG_DATA_HOME/applications/m3e-launcher.desktop" ] || fail "no menu entry"
echo "ok install"

"$EXE" "--apply-update=$ZIP" --silent
[ "$(version)" = "$VB" ] || fail "updated version is $(version)"
[ -f "$DIR/lib/app/e2e-added.txt" ] || fail "added file missing"
[ ! -e "$DIR/.update" ] || fail "staging left behind"
echo "ok update"

echo mine > "$DIR/my-file.txt"
"$EXE" --uninstall --silent
[ ! -e "$DIR/lib" ] && [ ! -e "$DIR/bin" ] || fail "app files left"
[ -f "$DIR/my-file.txt" ] || fail "a user's file was deleted"
echo "ok uninstall"
rm -rf "$T"
