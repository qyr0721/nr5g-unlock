#!/system/bin/sh
# KernelSU late_start service：开机后等待电话服务就绪，然后补 NR 位，并低频守护
MODDIR=${0%/*}
LOG=/data/local/tmp/nr5g.log

# 等系统启动完成
i=0
while [ $i -lt 180 ]; do
    [ "$(getprop sys.boot_completed)" = "1" ] && break
    sleep 2
    i=$((i + 1))
done
echo "$(date) boot_completed after ${i} ticks" >> "$LOG"

sleep 10
sh "$MODDIR/apply.sh"
sleep 20
sh "$MODDIR/apply.sh"
sleep 60
sh "$MODDIR/apply.sh"

# 守护：低频复查，若被 carrier config 覆盖回默认值就补回来
while true; do
    sleep 600
    sh "$MODDIR/apply.sh"
done
