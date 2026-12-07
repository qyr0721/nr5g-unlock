#!/system/bin/sh
# 为每张 SIM 卡把 NR 位补进 ALLOWED_NETWORK_TYPES_REASON_USER(0) 与 REASON_CARRIER(2)
# 原始值：USER=0xd387  CARRIER=0xc387（均不含 NR）
# 目标值：0x8d387（0xd387 | NR(1<<19)），同时给 CARRIER 补上 LTE 位，避免交集把 LTE 滤掉

MODDIR=${0%/*}
DEX="$MODDIR/nron.dex"
LOG=/data/local/tmp/nr5g.log
TARGET=578439          # 0x8d387 = NR | LTE | GSM | UMTS | LTE_CA 相关位
PKG=com.android.shell

[ -f "$DEX" ] || { echo "$(date) dex missing: $DEX" >> "$LOG"; exit 1; }

for SUB in 1 2; do
    CLASSPATH="$DEX" app_process /system/bin NrOn set "$SUB" 0 "$TARGET" "$PKG" >> "$LOG" 2>&1
    CLASSPATH="$DEX" app_process /system/bin NrOn set "$SUB" 1 "$TARGET" "$PKG" >> "$LOG" 2>&1
    CLASSPATH="$DEX" app_process /system/bin NrOn set "$SUB" 2 "$TARGET" "$PKG" >> "$LOG" 2>&1
done
echo "$(date) apply done (sub 1,2 -> 0x8d387)" >> "$LOG"
