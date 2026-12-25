#!/bin/sh
# builds RealmStory-1.0.0.jar (needs /tmp/ecj.jar: repo1.maven.org .../org/eclipse/jdt/ecj/3.40.0/ecj-3.40.0.jar)
L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf out; mkdir out
java -jar /tmp/ecj.jar -21 -nowarn -cp "$CP" -d out src/story/RealmStory.java 2>&1 | grep -v "Picked up"
[ -f out/story/RealmStory.class ] || exit 1
cp res/* out/ && (cd out && jar cf ../RealmStory-1.0.0.jar .)
