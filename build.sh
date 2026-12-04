#!/usr/bin/env bash
# 不依赖 Gradle / 不联网的构建脚本：aapt2 → javac → d8 → zipalign → apksigner
set -e
SDK="${ANDROID_SDK_ROOT:-/opt/android-sdk}"
BT="$SDK/build-tools/34.0.0"
PLAT="$SDK/platforms/android-34/android.jar"
KS="${KS:-/root/keys/mtdl.jks}"
KSPASS="${KSPASS:-mtdl123}"
ALIAS="${ALIAS:-mtdl}"
OUT="build/DLTerminator-$(date +%m%d-%H%M).apk"

VCODE="${VCODE:-30}"
VNAME="${VNAME:-2.0}"
BUILD_TIME="$(date '+%Y-%m-%d %H:%M')"
GITREV="$(git -C . rev-parse --short HEAD 2>/dev/null || echo none)"

rm -rf build && mkdir -p build/gen build/classes build/dex build/src
"$BT/aapt2" compile --dir app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLAT" \
  --manifest app/src/main/AndroidManifest.xml -R build/res.zip \
  --java build/gen --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VCODE" --version-name "$VNAME" --auto-add-overlay

# 把版本与构建时间固化成常量，重装后信息也不会变
cat > build/src/BuildInfo.java <<JAVA
package cn.paperfly.mtdl;

/** 由 build.sh 生成，勿手改。 */
public final class BuildInfo {
    public static final String VERSION_NAME = "$VNAME";
    public static final int VERSION_CODE = $VCODE;
    public static final String BUILD_TIME = "$BUILD_TIME";
    public static final String REVISION = "$GITREV";
}
JAVA

javac -source 17 -target 17 -encoding UTF-8 -nowarn -classpath "$PLAT" \
  -d build/classes $(find app/src/main/java build/gen build/src -name '*.java')

"$BT/d8" --lib "$PLAT" --min-api 26 --output build/dex $(find build/classes -name '*.class')

cd build/dex && zip -q ../base.apk classes.dex && cd ../..
cp build/base.apk build/unsigned.apk
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
  --ks-key-alias "$ALIAS" --out "/sdcard/Download/DSH-Go/mtdl/$OUT" build/aligned.apk
"$BT/apksigner" verify --print-certs "/sdcard/Download/DSH-Go/mtdl/$OUT" | head -4
echo "APK: $OUT"
