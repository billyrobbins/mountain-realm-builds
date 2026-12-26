#!/bin/sh
# builds RealmCheck-1.0.3.jar (needs /tmp/ecj.jar: https://repo1.maven.org/maven2/org/eclipse/jdt/ecj/3.40.0/ecj-3.40.0.jar)
# local dry run of the story only: /tmp/jdk25/bin/java -cp out:/tmp/snakeyaml.jar:$CP realmcheck.StoryWalk <RealmStory config.yml>
L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf out; mkdir out
java -jar /tmp/ecj.jar -21 -nowarn -proceedOnError:Fatal -cp "$CP" -d out src/realmcheck/*.java 2>&1 | grep -v "Picked up"
[ -f out/realmcheck/RealmCheck.class ] && [ -f out/realmcheck/StoryWalk.class ] || exit 1
cp res/* out/ && (cd out && jar cf ../RealmCheck-1.0.3.jar .)
