#!/usr/bin/env bash
# 无 Gradle 的极简打包流程：aapt2 -> javac -> d8 -> 合并 dex -> zipalign -> apksigner
set -euo pipefail

SDK=/home/user/android-sdk
BT=$SDK/build-tools/34.0.0
PLATFORM=$SDK/platforms/android-34/android.jar
JDK=/home/user/tools/jdk
export JAVA_HOME=$JDK
export PATH=$JDK/bin:$PATH

cd "$(dirname "$0")"
OUT_APK="../双人对战棋局.apk"
rm -rf build && mkdir -p build/gen build/classes build/dex

echo "[1/6] aapt2 compile"
$BT/aapt2 compile --dir res -o build/res.zip

echo "[2/6] aapt2 link"
$BT/aapt2 link -o build/base.apk -I "$PLATFORM" \
  --manifest AndroidManifest.xml -A assets \
  --java build/gen --min-sdk-version 21 --target-sdk-version 34 \
  --version-code 1 --version-name "1.0" \
  build/res.zip

echo "[3/6] javac"
javac -source 8 -target 8 -nowarn -bootclasspath "$PLATFORM" -encoding UTF-8 \
  -d build/classes \
  $(find java -name '*.java') \
  $(find build/gen -name 'R.java')

echo "[4/6] d8"
$BT/d8 --lib "$PLATFORM" --min-api 21 --output build/dex $(find build/classes -name '*.class' | tr '\n' ' ')

echo "[5/6] 合并 dex 到 apk"
python3 - <<'PY'
import zipfile, shutil, os
src = 'build/base.apk'
dst = 'build/unsigned.apk'
shutil.copy(src, dst)
with zipfile.ZipFile(dst, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex', 'classes.dex')
print('  dex added, size =', os.path.getsize(dst))
PY

echo "[6/6] zipalign + 签名"
$BT/zipalign -f -p 4 build/unsigned.apk build/aligned.apk
if [ ! -f keystore.jks ]; then
  keytool -genkeypair -keystore keystore.jks -alias boardgames \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass boardgames -keypass boardgames \
    -dname "CN=Board Games, OU=Game, O=Doubao, L=Stockholm, C=SE" >/dev/null 2>&1
  echo "  已生成签名密钥 keystore.jks（口令 boardgames，长期有效）"
fi
$BT/apksigner sign --ks keystore.jks --ks-pass pass:boardgames --key-pass pass:boardgames \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$OUT_APK" build/aligned.apk
$BT/apksigner verify --print-certs "$OUT_APK" | head -3
echo "完成: $OUT_APK"
ls -lh "$OUT_APK"
