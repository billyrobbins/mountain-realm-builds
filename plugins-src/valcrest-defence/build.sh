#!/bin/sh
# builds ValcrestDefence-1.0.0.jar with ECJ (the container's javac is too old for the server API)
D=$(cd "$(dirname "$0")" && pwd); L=/mnt/project-files/deepwall/addon/lib; CP=$(find $L/ -name '*.jar' | tr '\n' ':')
rm -rf /tmp/vdef-out; mkdir /tmp/vdef-out
java -jar $D/../tools/ecj-3.40.0.jar -21 -nowarn -cp "$CP" -d /tmp/vdef-out $D/src/defence/ValcrestDefence.java 2>&1 | grep -v "Picked up"
[ -f /tmp/vdef-out/defence/ValcrestDefence.class ] || exit 1
cp $D/res/* /tmp/vdef-out/ && (cd /tmp/vdef-out && jar cf $D/ValcrestDefence-1.0.0.jar . 2>&1 | grep -v "Picked up"); ls -la $D/*.jar
