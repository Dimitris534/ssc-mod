#!/usr/bin/env bash
# Checks a Chromium archive without Minecraft (smoke/gg/ssc/mcef/Smoke.java).
# Usage: smoke/run.sh <platform>.tar.gz, from the java-cef folder, with JDK 25 as JAVA_HOME.
set -euo pipefail
archive="$1"
java_home="$JAVA_HOME"
sep=:
mac=()
case "$(uname -s)" in
	MINGW* | MSYS*) sep=';'; java_home="$(cygpath -m "$JAVA_HOME")" ;;
	Darwin) mac=(-XstartOnFirstThread) ;;
esac

rm -rf smoke/build
mkdir -p smoke/build/lib smoke/build/classes
# What the mod's downloader unpacks with. Minecraft ships these.
central=https://repo1.maven.org/maven2
for jar in org/apache/commons/commons-compress/1.28.0/commons-compress-1.28.0.jar \
	commons-io/commons-io/2.20.0/commons-io-2.20.0.jar \
	org/apache/commons/commons-lang3/3.20.0/commons-lang3-3.20.0.jar; do
	curl -sSfL --retry 3 -o "smoke/build/lib/${jar##*/}" "$central/$jar"
done

# All of java-cef: the natives look up classes that no Java code names.
"$java_home/bin/javac" -nowarn -Xlint:none -d smoke/build/classes -cp "smoke/build/lib/*" \
	-sourcepath "smoke${sep}java${sep}../src/main/java" \
	smoke/gg/ssc/mcef/Smoke.java ../src/main/java/org/lwjgl/glfw/GLFW.java $(find java -name '*.java')

# Headless as Minecraft sets it, and on a Mac on the first thread, as its launcher does.
# The arguments after the work folder are Minecraft's: Chromium on Windows reads them too.
"$java_home/bin/java" ${mac[@]+"${mac[@]}"} -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED \
	-cp "smoke/build/classes${sep}smoke/build/lib/*" gg.ssc.mcef.Smoke "$archive" smoke/build/run \
	--username Smoke --version 26.3 --gameDir smoke/build/run --assetsDir smoke/build/run --assetIndex 1 \
	--uuid 0 --accessToken 0 --clientId 0 --xuid 0 --versionType release --width 854 --height 480

# Nothing of Chromium may outlive the game. (Windows: Smoke checks it itself.)
if command -v pgrep >/dev/null; then
	for _ in $(seq 50); do
		pgrep -f 'smoke/build/run/.*jcef' >/dev/null || break
		sleep 0.1
	done
	if pgrep -fl 'smoke/build/run/.*jcef'; then
		echo "FAIL  Chromium processes left after the program ended"
		exit 1
	fi
	echo "ok    no Chromium process left"
fi
