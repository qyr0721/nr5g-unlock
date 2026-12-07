#!/usr/bin/env bash
# 把 src/*.java 编译成设备可用的 dex。
#
# 依赖：
#   - JDK 11 或更高（javac）
#   - d8：优先用 $R8_JAR，其次用 $ANDROID_SDK/build-tools/*/d8(.bat)
#
# 用法：
#   JAVA_HOME=/path/to/jdk R8_JAR=/path/to/r8.jar ./build.sh
set -euo pipefail

cd "$(dirname "$0")"

JAVAC=${JAVAC:-javac}
if [ -n "${JAVA_HOME:-}" ]; then
  JAVAC="$JAVA_HOME/bin/javac"
fi
if ! command -v "$JAVAC" >/dev/null 2>&1 && [ ! -x "$JAVAC" ]; then
  echo "[!] 找不到 javac，请设置 JAVA_HOME" >&2
  exit 1
fi

MIN_API=${MIN_API:-31}
OUT=out
rm -rf "$OUT"
mkdir -p "$OUT"

run_d8() {  # $1=classes 目录  $2=输出 dex 路径
  local src="$1" dst="$2"
  if [ -n "${R8_JAR:-}" ] && [ -f "$R8_JAR" ]; then
    java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api "$MIN_API" --output "$dst" "$src"/*.class
    return
  fi
  local d8
  d8=$(ls "${ANDROID_SDK:-$HOME/Android/Sdk}"/build-tools/*/d8 2>/dev/null | tail -1 || true)
  if [ -z "$d8" ]; then
    echo "[!] 找不到 d8，请设置 R8_JAR 或 ANDROID_SDK" >&2
    exit 1
  fi
  "$d8" --min-api "$MIN_API" --output "$dst" "$src"/*.class
}

for f in src/*.java; do
  name=$(basename "$f" .java)
  echo "==> $name"
  "$JAVAC" -encoding UTF-8 --release 11 -d "$OUT/$name" "$f"
  run_d8 "$OUT/$name" "$OUT/$name"
  mv "$OUT/$name/classes.dex" "$OUT/${name,,}.dex"
  rm -rf "$OUT/$name"
done

echo
ls -l "$OUT"/*.dex
echo
echo "推送：adb push out/nron.dex /data/local/tmp/nron.dex"
