#!/bin/zsh
# Builds Block Face (Watch Face Format, resources only): aapt2 -> zipalign -> apksigner
set -e
ROOT=$HOME/BlockHeightBuild
F=$ROOT/face
export JAVA_HOME=$(ls -d $ROOT/tools/jdk/*/ | head -1)
BT=$HOME/android-sdk/build-tools/34.0.0
AJAR=$HOME/android-sdk/platforms/android-34/android.jar
VERSION_CODE=2
VERSION_NAME=1.1
OUT=$F/build; rm -rf $OUT; mkdir -p $OUT
$JAVA_HOME/bin/java -Djava.awt.headless=true $F/tools/Preview.java $F/res/drawable-nodpi/preview.png
$BT/aapt2 compile --dir $F/res -o $OUT/res.zip
$BT/aapt2 link -o $OUT/unaligned.apk -I $AJAR --manifest $F/AndroidManifest.xml \
  --min-sdk-version 33 --target-sdk-version 34 \
  --version-code $VERSION_CODE --version-name $VERSION_NAME $OUT/res.zip
$BT/zipalign -f 4 $OUT/unaligned.apk $OUT/aligned.apk
$BT/apksigner sign --ks $ROOT/release-key.jks --ks-pass file:$ROOT/release-key.password \
  --ks-key-alias blockheight --out $ROOT/BlockFace-$VERSION_NAME.apk $OUT/aligned.apk
ls -la $ROOT/BlockFace-$VERSION_NAME.apk
echo BUILD_OK
