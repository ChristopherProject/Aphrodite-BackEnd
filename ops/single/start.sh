#!/bin/sh
set -eu
here=$(CDPATH= cd -- "$(dirname "$0")" && pwd)
sh "$here/setup.sh"
sh "$here/compose.sh" config --quiet
exec sh "$here/compose.sh" up -d --wait --wait-timeout 240 --build
