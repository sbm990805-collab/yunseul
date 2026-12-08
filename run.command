#!/bin/zsh
set -eu
cd "${0:A:h}"
mkdir -p out
javac --release 21 -encoding UTF-8 -d out src/*.java
exec java -cp out Main
