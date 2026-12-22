set -e
J=/usr/lib/jvm/java-25-openjdk-amd64/bin
CP=$(ls /mnt/project-files/deepwall/addon/lib/*.jar | grep -v Duels | tr '\n' ':')
rm -rf out; mkdir out
$J/javac --release 25 -nowarn -Xlint:deprecation -d out -cp "$CP" src/rangertrail/*.java
cp res/* out/
$J/jar --create --file RangerTrail-1.0.1.jar -C out .
