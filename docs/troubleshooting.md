# 排查记录

结论在 README，这里只记「试过什么、为什么不行」，省得后来人重复踩。

## 环境

```
机型        OnePlus PKX110 (SM8750)
GSI         gsi_gms_arm64-user, SDK 37 / Android 17 DP, DP21.261120.006
底包 vendor SDK 35 / Android 15
活动槽      _a，双卡 dsds
root        KernelSU v3.3.1-70 (u:r:ksu:s0)，SELinux Enforcing
```

跨两代 GSI 跑在旧 vendor 上，`E RILJ: setUserDataEnabled not supported on service DATA < 2.4`
这类日志会一直刷 —— 它是能力降级，框架会自己兜底，**与能否驻网、能否开 5G 无关**，
不要拿它当根因（本项目的第一次误判就栽在这里）。

## 已试过、无效的通道

| 通道 | 结果 |
|---|---|
| `settings put global preferred_network_mode1 27` | 无效。写 `0`（必然有效的 WCDMA 优先）也不响应 → 该 legacy 键在这套 AIDL 路径上不参与计算 |
| `settings_global.xml` 里找 per-reason 键 | 不存在，允许集不落盘于此 |
| `cmd phone` | 只有 `ims / uce / data / cc / gba / src / restart-modem`，无设置网络类型的子命令 |
| `cmd phone cc`（root） | SELinux 拒绝：`u:r:ksu:s0` 没有该服务的 binder 权限，`setenforce 0` 也不行 |
| `com.android.settings/.RadioInfo` | 不存在（`Error type 3`），`*#*#4636#*#*` 隐藏菜单被移除 |
| `/system/bin/radiooptions` | 不存在 |
| `service call phone ...` | AIDL 接口需要接口令牌，shell 构造不出事务码 |
| `cmd phone restart-modem` | 只重新初始化 modem，**不会**把 NR 加进允许集 |

## 走过的弯路

**1. 把「缺 5G 出口」归因于 HAL 跨代不兼容。**
错的。modem 明确上报了 `mRadioAccessFamily = 561156`，日志原文里就是
`modemRaf = UMTS|LTE|GSM|LTE_CA|NR`，NR 位在。

**2. 只写 `USER` 那一档。**
写入成功、`probe` 里也确实有 NR 了，但界面不动。因为 Settings 的
`allowed5gNetworkType` 读的是 `CARRIER` 档，不是 `USER`。

**3. 只给 `CARRIER` 补 NR。**
界面 5G 条目出现了，但第二张卡当场掉网，`filteredRaf` 变成 `UMTS|GSM|NR` ——
`CARRIER` 原值 `0xc387` 本身不含 LTE 位，框架取交集后把 LTE 滤掉了。
必须三档统一写成 `0xd387 | NR`。

**4. 认为需要开机脚本持久化。**
不必要。手工创建的 `/data/adb/modules/xxx` 会被 KernelSU 在开机时清掉，
但 5G 依然在 —— 框架自己把 `setAllowedNetworkTypesForReason` 的结果持久化了。

## 真正定位问题的那条日志

```
D EnabledNetworkMode: mDisplay5gOptions: false, supported5g: true, allowed5gNetworkType: false
D EnabledNetworkMode: Hide 5G option.  mDisplay5gOptions: false isNRValue: true
```

抓法（先清日志，再重开设置页）：

```bash
adb shell 'logcat -c; am force-stop com.android.settings'
adb shell 'am start -W -n "com.android.settings/.Settings\$MobileNetworkActivity" \
           --ei android.provider.extra.SUB_ID 1'
adb shell 'logcat -d | grep -E "EnabledNetworkMode|NetworkMode"'
```

> 顺带一个坑：组件名是 `com.android.settings/.Settings$MobileNetworkActivity`，
> 不是 `com.android.settings.network.telephony.MobileNetworkActivity`。后者会报
> 「does not exist」，别据此以为设置应用被裁剪了。
