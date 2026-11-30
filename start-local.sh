#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/local
find src/main/java/com/devpulse/domain src/main/java/com/devpulse/scoring src/main/java/com/devpulse/workspace src/main/java/com/devpulse/local -name '*.java' > build/local-sources.txt
javac -encoding UTF-8 -d build/local @build/local-sources.txt
exec java -Ddevpulse.root="$PWD" -cp 'build/local:lib/*' com.devpulse.local.LocalServer
