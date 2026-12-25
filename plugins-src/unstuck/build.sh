#!/bin/sh
# builds Unstuck-1.0.0.jar (needs /tmp/ecj.jar: https://repo1.maven.org/maven2/org/eclipse/jdt/ecj/3.40.0/ecj-3.40.0.jar)
L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf out; mkdir out
java -jar /tmp/ecj.jar -21 -nowarn -cp "$CP" -d out src/unstuck/*.java 2>&1 | grep -v "Picked up"
[ -f out/unstuck/Unstuck.class ] || exit 1
cp res/* out/ && (cd out && jar cf ../Unstuck-1.0.0.jar .)
