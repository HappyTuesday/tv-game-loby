#!/bin/sh
set -eu
cd "$(dirname "$0")"
editor=${GODOT:-godot}
case "$("$editor" --version)" in
    4.4.1.stable.*) ;;
    *) echo 'Use the Godot 4.4.1 stable editor.' >&2; exit 1 ;;
esac
"$editor" --headless --path . --import
"$editor" --headless --path . --export-pack Android ../../app/src/main/assets/workshop.pck
