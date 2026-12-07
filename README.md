# nr5g-unlock

在 **GSI（跨代 AOSP 通用系统镜像）** 上把被隐藏的 5G 选项找回来，并修正 5G 信号格数。

不装 APK、不刷分区，只用 `app_process` 跑一段 dex，通过反射调用框架的 `ITelephony` /
`ICarrierConfigLoader`。适用于「厂商底包支持 5G，但刷了 GSI 后设置里只剩 LTE / 3G」的情况。

---

## 背景

测试机：OnePlus PKX110（SM8750），运行 Android 17 Developer Preview GSI（SDK 37），
底包 vendor 仍是 Android 15（SDK 35）。

现象与排查结论：

| 观察 | 结论 |
|---|---|
| 设置里「首选网络类型」只有 `LTE（推荐）` / `3G` | 无 5G 入口 |
| modem 上报 `mRadioAccessFamily = 561156`（含 NR 位 `1<<19`） | 硬件与固件**支持** 5G |
| `carrier_nr_availabilities_int_array = [1, 2]` | 运营商配置**放行** NSA/SA |
| Settings 日志 `supported5g: true, allowed5gNetworkType: false` → `Hide 5G option` | 卡在「允许制式位图」这一层 |
| 每张卡每档位允许集均不含 NR | 真正的根因 |

Settings 把判定过程自己打印出来了：

```
D EnabledNetworkMode: mDisplay5gOptions: false, supported5g: true, allowed5gNetworkType: false
D EnabledNetworkMode: Hide 5G option.
D EnabledNetworkMode: Network mode :9 reduce NR
```

即「支持 5G 但当前不被允许」，于是整个条目被隐藏。

---

## 根因

`TelephonyManager` 的允许制式位图按 reason 分档，实测原始值（subId=1）：

| reason | 常量 | 原始值 | 含义 |
|---|---|---|---|
| 0 | `USER` | `0xd387` (54151) | 有 LTE，无 NR |
| 1 | `POWER` | `0xc387` (50055) | 连 LTE 位都没有 |
| 2 | `CARRIER` | `0xc387` (50055) | 连 LTE 位都没有 |
| 3 | `ENABLE_2G` | `0xc387` (50055) | 同上 |

框架最终下发的是 `USER ∩ CARRIER`。所以：

- 只写 `USER` → Settings 读的是 `CARRIER`，界面照旧不显示 5G
- 只给 `CARRIER` 补 NR 而不补 LTE → 交集只剩 `UMTS|GSM|NR`，**LTE 被滤掉，卡直接掉网**（实测踩过）

正确做法是三档统一写成 `0x8d387`（= `0xd387 | NR`，即 `578439`）：

```
Phone-0: setAllowedNetworkTypes: modemRaf    = UMTS|LTE|GSM|LTE_CA|NR
                                 filteredRaf = UMTS|LTE|GSM|LTE_CA|NR
PhoneFactory: calculatePreferredNetworkType: networkType = 578439
getprop gsm.network.type → NR_SA,LTE
```

界面同步长出 `5G（推荐）` 条目并自动选中。

---

## 用法

设备需已 root（KernelSU / Magisk 均可），且 `/system/bin/app_process` 存在。

### 1. 构建 dex

```bash
# 需要 JDK 11+ 与 d8（r8.jar 或 Android SDK build-tools 里的 d8）
JAVA_HOME=/path/to/jdk ./build.sh
```

产物在 `out/nron.dex`、`out/ccfix.dex`。仓库不提交二进制，因为同一份 dex 换个
Android 版本就该重编。

也可以直接用已编好的（v1.0，min-api 31，测试于 SDK 37）：

```bash
adb push out/nron.dex /data/local/tmp/nron.dex
```

### 2. 探测当前允许集（只读，先看清再动手）

```bash
adb shell "su -c 'CLASSPATH=/data/local/tmp/nron.dex app_process /system/bin NrOn probe 1'"
```

输出示例：

```
  reason 0 USER = 0xd387 raf=LTE|GSM|UMTS
  reason 1 POWER = 0xc387 raf=LTE|GSM|UMTS
  ...
```

### 3. 写入 NR 位

`set <subId> <reason> <mask> [callerPkg]`：

```bash
for SUB in 1 2; do
  for R in 0 1 2; do
    adb shell "su -c 'CLASSPATH=/data/local/tmp/nron.dex app_process /system/bin NrOn set $SUB $R 578439 com.android.shell'"
  done
done
```

> `578439` 是本次测试机算出的值（原值 `0xd387` + NR）。**换成你自己的机器时，务必先用
> `probe` 读出原值，再 `原值 | (1<<19)` 得到目标值**，不要照抄。位定义见下文。

### 4. 验证

```bash
adb shell getprop gsm.network.type        # 期望出现 NR_SA 或 LTE,NR
adb shell 'logcat -b radio -d | grep setAllowedNetworkTypes | tail -3'
```

---

## 制式位图（`TelephonyManager.NETWORK_TYPE_BITMASK_*`）

```
1<<0  GPRS      1<<3  UMTS      1<<4  CDMA      1<<5  EVDO_0
1<<9  LTE       1<<13 LTE_CA    1<<14 GSM       1<<15 CDMA1X
1<<18 NR?      1<<19 NR
```

本机 `0xd387` 分解：`32768(GSM) + 4096(LTE) + 4(UMTS) + 16384(LTE_CA) + 11`，
加上 `1<<19`（`524288`）即得 `0x8d387`。

---

## 持久化

`setAllowedNetworkTypesForReason` 的效果会被框架自己持久化，**不需要开机脚本**。

实测连续三次重启（含一次由用户手动重启），未部署任何模块或脚本：

```
gsm.network.type = NR_SA,LTE
开机首次 filteredRaf  = UMTS|LTE|GSM|LTE_CA|NR
```

注意一个坑：老键 `preferred_network_mode` **不能作为判断依据**。它第一次重启后读到
`26,26`、第三次重启后又回到 `0,0`，而 NR 始终保留、`calculatePreferredNetworkType`
恒为 `578439`。真正的存储位置未定位（疑似 telephony provider），但跨三次重启行为稳定。

`module/` 下的 KernelSU 模块是排查阶段做的，**结论是不需要它**：手工创建的
`/data/adb/modules/xxx` 目录会被 KernelSU 在开机时清掉（它只认自己注册过的模块）。
保留在这里仅作参考与「不依赖框架持久化」的备选方案。

### 回退

```bash
# 方法一：设置里把首选网络类型改回 LTE（同样会被持久化）
# 方法二：写回原始值
for SUB in 1 2; do
  NrOn set $SUB 0 54151   com.android.shell   # USER  -> 0xd387
  NrOn set $SUB 2 50055   com.android.shell   # CARRIER -> 0xc387
  NrOn set $SUB 1 50055   com.android.shell   # POWER  -> 0xc387
done
```

---

## 附带：修正 5G 信号格数

同一个 GSI 上还有个现象：驻 5G 时信号只有 1 格，切 LTE 就正常。不是信号差，是门限被标歪了。

```
ssRsrp = -101 dBm     level = 1
5g_nr_ssrsrp_thresholds_int_array = [-110, -90, -80, -65]   ← 过于苛刻
lte_rsrp_thresholds_int_array     = [-128, -118, -108, -98] ← 正常
```

AOSP 算 level 的规则是「值 ≥ 第 i 个阈值，level 记 i+1」。`-101` 只过了 `-110` 所以是 1 格；
要 2 格得 `-90`，对 SS-RSRP 来说基本不可能。而同一信号用 AOSP 默认的 NR 阈值能算到 3 格。

用 `CcFix` 覆盖成默认值：

```bash
# persistent=true 只接受 system uid 调用，root 直接调会 SecurityException
# KernelSU 的 su 支持指定 uid：su 1000 -c ...
CMD="env CLASSPATH=/data/local/tmp/ccfix.dex app_process /system/bin CcFix set 1 5g_nr_ssrsrp_thresholds_int_array -128,-118,-108,-98 1"
adb shell "su -c 'su 1000 -c \"$CMD\"'"
```

落盘位置：

```
/data/user_de/0/com.android.phone/files/
  carrierconfig-<包名>-override-<subId>-<carrierId>.xml
```

覆盖只包含该 key，不影响运营商配置其他项。

---

## 说明与边界

- 全部操作都是运行时设置或 `/data` 下的文件，**不写任何分区**。`/system` 是 GSI，
  刷坏重刷即可；`vendor` / `boot` / `modem` / `persist` 一概不碰。
- 依赖隐藏 API，靠 `VMRuntime.setHiddenApiExemptions` 绕过限制，因此必须在
  `root`（或至少 `shell`）+ `app_process` 环境下跑，普通 App 无法调用。
- 仅在上述单一机型与 GSI 组合上验证。跨代 GSI 的 telephony 行为差异很大，
  在你的设备上请先 `probe` 再 `set`。
- 无 LICENSE 文件，默认保留所有权利；需要开源协议请自行添加。

## 文件

```
src/NrOn.java        允许制式位图的读写（ITelephony）
src/CcFix.java       运营商配置覆盖（ICarrierConfigLoader）
module/              KernelSU 模块（可选，实测非必需）
docs/                排查记录
build.sh             编译为 dex
```
