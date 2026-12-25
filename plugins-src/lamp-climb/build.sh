#!/bin/sh
# builds LampClimb-1.0.0.jar (ECJ: /mnt/project-files/valcrest-siege/tools/ecj-3.40.0.jar)
cd "$(dirname "$0")"; L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf out; mkdir out
java -jar /mnt/project-files/valcrest-siege/tools/ecj-3.40.0.jar -21 -nowarn -cp "$CP" -d out src/lampclimb/LampClimb.java 2>&1 | grep -v "Picked up"
[ -f out/lampclimb/LampClimb.class ] || exit 1
cp res/* out/ && (cd out && jar cf ../LampClimb-1.0.0.jar .) && ls -l LampClimb-1.0.0.jar
