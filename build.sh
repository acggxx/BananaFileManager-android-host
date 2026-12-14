#!/usr/bin/env bash
# 不用 Gradle：aapt 编资源 + javac 编代码 + d8 转 dex + apksigner 签名。
#   sh build.sh
# 需要 JDK 17 和 Android SDK（build-tools 34、platform android-34），
# 路径可以用 ANDROID_SDK / JAVA_HOME 覆盖。
set -e
cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-${ANDROID_HOME:-D:/WOKEBUDDY/tools/sdk}}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
JAVA="${JAVA_HOME:-D:/WOKEBUDDY/tools/jdk-17.0.2}"
export JAVA_HOME="$JAVA"
export PATH="$JAVA/bin:$PATH"

[ -f "$BT/aapt.exe" ] || { echo "找不到 $BT/aapt.exe（用 ANDROID_SDK 指定 SDK）" >&2; exit 1; }
[ -f "$AJ" ] || { echo "找不到 $AJ" >&2; exit 1; }

VERSION=$(grep -o 'versionName="[^"]*"' AndroidManifest.xml | head -1 | cut -d'"' -f2)
OUT="build/BananaFileManager-$VERSION-android-host.apk"
KS="${BFM_KS:-bfm-host.jks}"
KSPASS="${BFM_KS_PASS:-banana123456}"

rm -rf build
mkdir -p build/classes build/dex build/gen

echo "== 1/5 编译资源 =="
"$BT/aapt.exe" package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$AJ"

echo "== 2/5 javac =="
find src build/gen -name "*.java" > build/sources.txt
"$JAVA/bin/javac.exe" --release 8 -encoding UTF-8 -nowarn \
    -classpath "$AJ" -d build/classes @build/sources.txt

echo "== 3/5 d8 =="
"$JAVA/bin/java.exe" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
    --release --min-api 21 --lib "$AJ" --output build/dex \
    $(find build/classes -name "*.class")

echo "== 4/5 打包 + 对齐 =="
"$BT/aapt.exe" package -f -M AndroidManifest.xml -S res -A assets -I "$AJ" -F build/app.unsigned.apk
python - <<'PY'
import zipfile
z = zipfile.ZipFile('build/app.unsigned.apk', 'a', zipfile.ZIP_DEFLATED)
z.write('build/dex/classes.dex', 'classes.dex')
z.close()
print('  dex 已放入')
PY
"$BT/zipalign.exe" -f -p 4 build/app.unsigned.apk build/app.aligned.apk

echo "== 5/5 签名 =="
if [ ! -f "$KS" ]; then
    "$JAVA/bin/keytool.exe" -genkeypair -keystore "$KS" -alias bfm \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KSPASS" -keypass "$KSPASS" \
        -dname "CN=BananaFileManager Host, OU=BananaOS, O=Banana, L=CN, ST=CN, C=CN" >/dev/null
    echo "  新建了签名密钥 $KS（换手机重装时别丢这个文件）"
fi
"$BT/apksigner.bat" sign --ks "$KS" --ks-key-alias bfm \
    --ks-pass "pass:$KSPASS" --key-pass "pass:$KSPASS" \
    --v1-signing-enabled true --v2-signing-enabled true \
    --out "$OUT" build/app.aligned.apk
"$BT/apksigner.bat" verify --print-certs "$OUT" | head -4
ls -lh "$OUT"
