#!/bin/zsh
# Gradle-free build: aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner
set -e
ROOT=$HOME/BlockHeightBuild
T=$ROOT/tools
P=$ROOT/project
export JAVA_HOME=$(ls -d $T/jdk/*/ | head -1)
BT=$(echo $T/sdk/build-tools/* | awk '{print $1}')
export PATH=$JAVA_HOME/bin:$PATH
AJAR=$T/sdk/platforms/android-35/android.jar
OUT=$P/build
VERSION_CODE=5
VERSION_NAME=1.4
rm -rf $OUT && mkdir -p $OUT/{res,gen,classes,dex,libs,apk/lib/arm64-v8a}

# --- libraries ---
cd $OUT/libs
unzip -q -o $T/libs/tor-android.aar classes.jar 'jni/arm64-v8a/*' && mv classes.jar tor-android.jar
unzip -q -o $T/libs/lbm.aar classes.jar && mv classes.jar lbm.jar
cp $T/libs/jtorctl.jar .
CP=$OUT/libs/tor-android.jar:$OUT/libs/lbm.jar:$OUT/libs/jtorctl.jar

# --- resources ---
sed "s|<manifest |<manifest package=\"app.blockheight\" |" $P/app/src/main/AndroidManifest.xml > $OUT/AndroidManifest.xml
$BT/aapt2 compile --dir $P/app/src/main/res -o $OUT/res/res.zip
$BT/aapt2 link -o $OUT/base.apk -I $AJAR \
  --manifest $OUT/AndroidManifest.xml \
  --min-sdk-version 29 --target-sdk-version 35 \
  --version-code $VERSION_CODE --version-name $VERSION_NAME \
  --java $OUT/gen $OUT/res/res.zip

# --- compile (against stub for TorService, see compile-stubs/) ---
mkdir -p $OUT/stubs
$JAVA_HOME/bin/javac -source 8 -target 8 -Xlint:-options -bootclasspath $AJAR -d $OUT/stubs $P/compile-stubs/org/torproject/jni/TorService.java
$JAVA_HOME/bin/javac -source 8 -target 8 -Xlint:-options -encoding UTF-8 \
  -bootclasspath $AJAR:$BT/core-lambda-stubs.jar -classpath $OUT/stubs:$OUT/libs/lbm.jar:$OUT/libs/jtorctl.jar -d $OUT/classes \
  $(find $P/app/src/main/java $OUT/gen -name '*.java')

# --- dex (app + libraries) ---
$JAVA_HOME/bin/java -cp $T/libs/r8.jar com.android.tools.r8.D8 --release --min-api 29 --lib $AJAR --output $OUT/dex \
  $(find $OUT/classes -name '*.class') $OUT/libs/tor-android.jar $OUT/libs/lbm.jar $OUT/libs/jtorctl.jar

# --- package ---
cp $OUT/base.apk $OUT/unaligned.apk
cp $OUT/dex/classes*.dex $OUT/apk/
cp $OUT/libs/jni/arm64-v8a/libtor.so $OUT/apk/lib/arm64-v8a/
cd $OUT/apk
zip -q $OUT/unaligned.apk classes*.dex
zip -q -0 $OUT/unaligned.apk lib/arm64-v8a/libtor.so   # stored, so it can be mmapped directly
$BT/zipalign -f -P 16 4 $OUT/unaligned.apk $OUT/aligned.apk

# --- sign ---
KS=$ROOT/release-key.jks
if [ ! -f $KS ]; then
  PASS=$(LC_ALL=C tr -dc 'A-Za-z0-9' < /dev/urandom | head -c 24)
  echo $PASS > $ROOT/release-key.password
  chmod 600 $ROOT/release-key.password
  $JAVA_HOME/bin/keytool -genkeypair -keystore $KS -storepass $PASS -keypass $PASS \
    -alias blockheight -keyalg EC -groupname secp256r1 -validity 36500 \
    -dname "CN=BlockHeight" >/dev/null 2>&1
fi
PASS=$(cat $ROOT/release-key.password)
$BT/apksigner sign --ks $KS --ks-pass pass:$PASS --ks-key-alias blockheight \
  --out $ROOT/BlockHeight-$VERSION_NAME.apk $OUT/aligned.apk
$BT/apksigner verify --print-certs $ROOT/BlockHeight-$VERSION_NAME.apk
ls -la $ROOT/BlockHeight-$VERSION_NAME.apk
echo BUILD_OK
