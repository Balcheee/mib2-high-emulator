#!/bin/bash
# test.sh [group...]   builds and runs the checks; groups run at the same time
cd "$(dirname "$0")"; X="--add-exports java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED --add-exports java.base/jdk.internal.org.objectweb.asm.commons=ALL-UNNAMED"; mkdir -p bin .work
javac $X -nowarn -d bin src/hgpc/*.java src/emu/*.java src/emu/arm/*.java src/emu/gles/*.java tests/*.java > .work/build.log 2>&1 || { grep -A3 'error' .work/build.log | head -20; echo "BUILD FAILED"; exit 1; }
[ -f addon/guard.sh ] && SHELL_TEST=shell || SHELL_TEST=
[ $# = 0 ] && set -- unpack arm drawing firmware library pictures unit script $SHELL_TEST loader fence engine sim boot stuck half keys sound sound2 console window page walker walkfaults walksticky walk walk2 walk3 apps
for g in "$@"; do (timeout 110 java @emu.args -Djava.awt.headless=true emu.EmuTests $g > .work/test-$g.log 2>&1; echo $? > .work/test-$g.code) & done; wait
r=0; for g in "$@"; do grep -a -E "^$g (OK|FAILED)|^    emu\." .work/test-$g.log || { echo "$g DID NOT FINISH"; tail -5 .work/test-$g.log; }; [ "$(cat .work/test-$g.code)" = 0 ] || r=1; done; rm -rf units/test-*; exit $r
