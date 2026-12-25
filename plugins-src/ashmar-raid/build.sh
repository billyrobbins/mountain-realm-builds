#!/bin/sh
# builds AshmarRaid-<version>.jar (needs /tmp/ecj.jar: repo1.maven.org .../org/eclipse/jdt/ecj/3.39.0/ecj-3.39.0.jar)
cd "$(dirname "$0")"; L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf out; mkdir out
java -jar /tmp/ecj.jar -21 -nowarn -cp "$CP" -d out src/ashmar/*.java 2>&1 | grep -v "Picked up"
[ -f out/ashmar/AshmarRaid.class ] || exit 1
cp res/* out/ && (cd out && jar cf ../AshmarRaid-1.0.0.jar .) && ls -la AshmarRaid-1.0.0.jar
