#!/bin/bash
# 题库助手 —— 悬浮窗自动框选识别出答案
# 复用 wordsprout 工作区的工具链，纯英文路径构建
set -e
VER=59
VER_NAME="1.${VER}"
APK_NAME="题库助手-${VER_NAME}-停摆修复+打分统一.apk"
ROOT="$(cd "$(dirname "$0")" && pwd)"
WS="C:/Users/Administrator/WorkBuddy/2026-12-14-15-55-35/wordsprout"
APP="$ROOT/app/src/main"
B="$ROOT/_build"
BT="$WS/android-sdk/build-tools/34.0.0"
JH=$(ls -d "$WS/_toolchain/jdk17"/*/ | head -1)
PJ="$WS/android-sdk/platforms/android-34/android.jar"
export JAVA_HOME="$(cygpath -w "$JH")"
export PATH="$JH/bin:$PATH"

echo "[0/7] 准备构建目录（清空旧 class，防止删类后残留进 dex）"
rm -rf "$B/classes" "$B/dex" "$B/gen"
mkdir -p "$B/classes" "$B/dex" "$B/gen"

echo "[1/7] aapt2 compile"
"$BT/aapt2.exe" compile --dir "$APP/res" -o "$B/res.zip"

echo "[2/7] aapt2 link"
"$BT/aapt2.exe" link -o "$B/base.apk" -I "$PJ" \
  --manifest "$APP/AndroidManifest.xml" --java "$B/gen" \
  --min-sdk-version 26 --target-sdk-version 33 \
  --version-code "$VER" --version-name "$VER_NAME" "$B/res.zip"

echo "[3/7] javac"
find "$APP/java" "$B/gen" -name "*.java" | while read -r f; do cygpath -w "$f"; done > "$B/sources.txt"
"${JH}bin/javac.exe" -encoding UTF-8 -source 8 -target 8 \
  -classpath "$(cygpath -w "$PJ")" -d "$(cygpath -w "$B/classes")" \
  @"$(cygpath -w "$B/sources.txt")" 2>"$B/javac.err" \
  || { cat "$B/javac.err"; echo "Java 编译失败"; exit 1; }
echo "      $(find "$B/classes" -name '*.class' | wc -l) 个 class"

echo "[3.5/7] 运行单元测试（失败即中止构建）"
mkdir -p "$B/test-classes"
find "$ROOT/_test" -name "*.java" | while read -r f; do cygpath -w "$f"; done > "$B/test-sources.txt"
"${JH}bin/javac.exe" -encoding UTF-8 -source 8 -target 8 \
  -classpath "$(cygpath -w "$B/classes")" -d "$(cygpath -w "$B/test-classes")" \
  @"$(cygpath -w "$B/test-sources.txt")" 2>"$B/javac-test.err" \
  || { cat "$B/javac-test.err"; echo "测试编译失败"; exit 1; }
echo "      测试类编译完成"
"${JH}bin/java.exe" -cp "$(cygpath -w "$B/test-classes");$(cygpath -w "$B/classes")" TestMatcher 2>"$B/test-run.err" \
  || { cat "$B/test-run.err"; echo "TestMatcher 测试失败"; exit 1; }
"${JH}bin/java.exe" -cp "$(cygpath -w "$B/test-classes");$(cygpath -w "$B/classes")" com.study.quizhelper.QnoTest 2>"$B/test-qno.err" \
  || { cat "$B/test-qno.err"; echo "QnoTest 测试失败"; exit 1; }
"${JH}bin/java.exe" -cp "$(cygpath -w "$B/test-classes");$(cygpath -w "$B/classes")" DecisionTest 2>"$B/test-decision.err" \
  || { cat "$B/test-decision.err"; echo "DecisionTest 测试失败"; exit 1; }
echo "      单元测试全部通过"

echo "[4/7] jar + d8"
"${JH}bin/jar.exe" cf "$B/classes.jar" -C "$B/classes" .
"$BT/d8.bat" --lib "$PJ" --min-api 26 --output "$B/dex" "$B/classes.jar"

echo "[5/7] 合并 dex 到 APK"
"${JH}bin/jar.exe" uf "$B/base.apk" -C "$B/dex" classes.dex

echo "[6/7] zipalign"
"$BT/zipalign.exe" -f -p 4 "$B/base.apk" "$B/aligned.apk"

echo "[7/7] 签名"
# 首次构建自动生成调试签名（不把 keystore 进仓库）
if [ ! -f "$ROOT/debug.keystore" ]; then
  echo "      生成调试签名 debug.keystore"
  "${JH}bin/keytool.exe" -genkeypair -keystore "$ROOT/debug.keystore" \
    -storepass android -keypass android -alias androiddebugkey \
    -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000
fi
"$BT/apksigner.bat" sign --ks "$ROOT/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$ROOT/$APK_NAME" "$B/aligned.apk"

echo ""
echo "=== 构建完成 ==="
ls -lh "$ROOT/$APK_NAME"
"$BT/apksigner.bat" verify "$ROOT/$APK_NAME" && echo "签名校验通过"
