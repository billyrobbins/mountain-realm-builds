#!/bin/sh
# builds DuskspireDeep-<v>.jar (needs /tmp/ecj.jar: repo1.maven.org .../org/eclipse/jdt/ecj/3.40.0/ecj-3.40.0.jar)
V=${1:-1.0.0}; L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf out; mkdir out
java -jar /tmp/ecj.jar -21 -nowarn -cp "$CP" -d out src/deep/DuskspireDeep.java 2>&1 | grep -v "Picked up"
[ -f out/deep/DuskspireDeep.class ] || exit 1
cp res/* out/ && (cd out && jar cf ../DuskspireDeep-$V.jar .) && ls -la DuskspireDeep-$V.jar
