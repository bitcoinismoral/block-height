#!/bin/zsh
# Downloads only what's needed for a Gradle-free build (~350 MB total)
B=$HOME/BlockHeightBuild/tools
mkdir -p $B/libs && cd $B
get() { curl -sSL --retry 5 -C - -o "$1" "$2" && echo "OK $1" || echo "FAIL $1"; }
M=https://repo1.maven.org/maven2
G=https://dl.google.com/android/maven2
(
get libs/tor-android.aar $M/info/guardianproject/tor-android/0.4.9.13/tor-android-0.4.9.13.aar
get libs/jtorctl.jar $M/info/guardianproject/jtorctl/0.4.5.7/jtorctl-0.4.5.7.jar
get libs/lbm.aar $G/androidx/localbroadcastmanager/localbroadcastmanager/1.1.0/localbroadcastmanager-1.1.0.aar
get libs/lbm.pom $G/androidx/localbroadcastmanager/localbroadcastmanager/1.1.0/localbroadcastmanager-1.1.0.pom
get libs/jtorctl.pom $M/info/guardianproject/jtorctl/0.4.5.7/jtorctl-0.4.5.7.pom
get libs/r8.jar $G/com/android/tools/r8/8.13.25/r8-8.13.25.jar
get libs/json.jar $M/org/json/json/20240303/json-20240303.jar
) &
get jdk.tgz https://cdn.azul.com/zulu/bin/zulu17.62.17-ca-jdk17.0.17-macosx_aarch64.tar.gz &
get bt.zip https://dl.google.com/android/repository/build-tools_r35.0.1_macosx.zip &
get platform.zip https://dl.google.com/android/repository/platform-35_r02.zip &
wait
mkdir -p jdk sdk/platforms sdk/build-tools
tar -xzf jdk.tgz -C jdk && rm jdk.tgz
unzip -q -o platform.zip -d sdk/platforms/ && rm platform.zip
unzip -q -o bt.zip -d sdk/build-tools/ && rm bt.zip
echo FETCH_DONE
