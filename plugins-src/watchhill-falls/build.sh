#!/bin/sh
# builds WatchhillFalls-<v>.jar (needs /tmp/ecj.jar: repo1.maven.org .../org/eclipse/jdt/ecj/3.40.0/ecj-3.40.0.jar)
cd "$(dirname "$0")"; V=${1:-1.0.0}; L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf /tmp/whf-out; mkdir /tmp/whf-out
java -jar /tmp/ecj.jar -21 -nowarn -cp "$CP" -d /tmp/whf-out src/watchhillfalls/WatchhillFalls.java 2>&1 | grep -v "Picked up"
[ -f /tmp/whf-out/watchhillfalls/WatchhillFalls.class ] || exit 1
cp res/* /tmp/whf-out/ && (cd /tmp/whf-out && jar cf /tmp/WatchhillFalls-$V.jar .) && cp /tmp/WatchhillFalls-$V.jar . && ls -l WatchhillFalls-$V.jar
