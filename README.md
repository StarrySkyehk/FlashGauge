<div align="center">
  <img src="docs/assets/app-icon.png" alt="FlashGauge Logo" width="96" height="96" />
  <h1>FlashGauge</h1>
  <p><strong>iOS &amp; Android 专业硬盘测速与存储介质深度诊断工具 · Native Storage Benchmark &amp; NAND Diagnostics</strong></p>
  <p>
    <a href="https://github.com/StarrySkyehk/FlashGauge/releases/latest">
      <img src="https://img.shields.io/github/v/release/StarrySkyehk/FlashGauge?style=flat-square&color=00D4FF&label=Release" alt="Release" />
    </a>
    <a href="https://github.com/StarrySkyehk/FlashGauge/releases">
      <img src="https://img.shields.io/github/downloads/StarrySkyehk/FlashGauge/total?style=flat-square&color=00E5A0&label=Downloads" alt="Downloads" />
    </a>
    <a href="https://github.com/StarrySkyehk/FlashGauge/actions/workflows/build-ipa.yml">
      <img src="https://img.shields.io/github/actions/workflow/status/StarrySkyehk/FlashGauge/build-ipa.yml?branch=main&style=flat-square&label=iOS%20CI" alt="iOS CI Status" />
    </a>
    <a href="https://github.com/StarrySkyehk/FlashGauge/actions/workflows/build-apk.yml">
      <img src="https://img.shields.io/github/actions/workflow/status/StarrySkyehk/FlashGauge/build-apk.yml?branch=main&style=flat-square&label=Android%20CI" alt="Android CI Status" />
    </a>
    <img src="https://img.shields.io/badge/iOS-16.0%2B-blue?style=flat-square" alt="iOS 16.0+" />
    <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square" alt="Android 8.0+" />
    <a href="LICENSE">
      <img src="https://img.shields.io/github/license/StarrySkyehk/FlashGauge?style=flat-square&color=informational" alt="License" />
    </a>
  </p>
  <p>
    <a href="https://starryskyehk.github.io/FlashGauge/"><strong>🌐 访问官网 / Website</strong></a>
    &nbsp;·&nbsp;
    <a href="https://github.com/StarrySkyehk/FlashGauge/releases/download/v1.0.0/FlashGauge.ipa"><strong>📦 下载 FlashGauge.ipa</strong></a>
    &nbsp;·&nbsp;
    <a href="altstore://source?url=https://starryskyehk.github.io/FlashGauge/altstore-source.json"><strong>📲 一键添加到 AltStore</strong></a>
    &nbsp;·&nbsp;
    <a href="https://github.com/StarrySkyehk/FlashGauge/discussions"><strong>💬 社区讨论</strong></a>
  </p>
</div>

<p align="center">
  <img src="docs/assets/preview-showcase.png" alt="FlashGauge iOS 存储测速与 SLC/颗粒诊断界面预览" width="100%" />
</p>

> **FlashGauge** 是一款基于原生 **Swift / SwiftUI / Darwin POSIX I/O** 构建的开源 iOS 存储测速与闪存诊断应用（支持 iPhone & iPad，iOS 16.0+）。全链路启用 `F_NOCACHE` 与 `F_RDAHEAD=0` 绕过系统页缓存，配合高熵不可压缩页盐与 3/6+ 轮中位数统计，真实还原内置 NVMe 与外接 USB-C / Lightning 存储设备的读写性能、SLC 缓存耗尽拐点及 TLC/QLC 颗粒特征。

---

## 适用场景与检索痛点对照表

| 你的需求 / 常见问题 | FlashGauge 解决方案 | 关键技术与输出指标 |
| :--- | :--- | :--- |
| **iPhone / iPad 内置硬盘测速、对比 Diskio 波动大** | 多次重复测速 + 统计学汇总 | 默认 **3 / 6 轮**（可配 1–12 轮 + 预热 + 冷却），输出**中位数、Min/Max、IQR、CV% 稳定性评级** |
| **iPhone 15/16/17 Pro 外接 SSD 拍 ProRes 4K60 掉帧？** | 持续写入压力 + 颗粒意识 + ProRes 评估 | 2–100 GB 持续写入，精确标记 **SLC 缓存耗尽点**与**缓外真实直写速度**，直判 4K30/4K60/4K120 |
| **想知道手机或移动固态硬盘是 TLC 还是 QLC？** | 颗粒意识推断引擎 (`NANDTypeInferencer`) | 结合缓外直写速率、跌落比例、二段折叠与 4K 响应输出 **TLC/QLC 推断、置信度与证据链** |
| **10Gbps 移动硬盘插 iPhone 只有 ~38 MB/s？** | 外接存储连接质量诊断 | 结合宿主 USB 口规格与 80×1MB 突发微卡顿（P99），揪出**纯充电线降速到 USB 2.0** 与供电抖动 |
| **手机空间快满了，想知道满盘会不会变卡？** | 满盘衰减阶梯模拟 | 写入安全可控高熵占位数据至 70%–93%，绘制**速度 vs 占用率衰减曲线与拐点**，结束自动清理 |
| **相册、RAW 连拍、大型游戏加载、大文件拷贝体验** | 真实场景模拟测试集 | 一键测试 5 大真实场景（2GB 关卡加载耗时、300 小文件元数据、10GB/50GB 拷贝时间预估） |

---

## 快速安装 IPA 到 iOS 设备

1. **AltStore / SideStore（推荐，支持软件源自动更新）**
   - 点击上方 **[一键添加到 AltStore](altstore://source?url=https://starryskyehk.github.io/FlashGauge/altstore-source.json)**，或在 AltStore / SideStore 中手动添加源地址：
     ```text
     https://starryskyehk.github.io/FlashGauge/altstore-source.json
     ```
2. **Sideloadly（Windows / macOS 免越狱签名安装）**
   - 前往 [Releases](https://github.com/StarrySkyehk/FlashGauge/releases/latest) 下载 `FlashGauge.ipa`，拖入 Sideloadly 并使用免费个人 Apple ID 签名安装。
3. **TrollStore（永久免签直装）**
   - 在支持 TrollStore 的 iOS 设备上直接导入无签名 `FlashGauge.ipa` 即可永久使用。
4. **本地源码构建（macOS + XcodeGen）**
   ```bash
   brew install xcodegen
   xcodegen generate
   open FlashGauge.xcodeproj
   ```

---

## 快速安装 APK 到 Android 设备（Android 8.0+）

1. **直接下载安装 APK**
   - 前往 [Android CI Workflow](https://github.com/StarrySkyehk/FlashGauge/actions/workflows/build-apk.yml) 下载最新 `FlashGauge-Android-APK`（内含已签名的 `FlashGauge.apk`），或前往 [Releases](https://github.com/StarrySkyehk/FlashGauge/releases/latest) 下载。
   - 传至 Android 手机点击安装（允许“安装未知应用”即可），支持通过系统 SAF（存储访问框架）直接测试 **USB-C OTG U 盘、SD 卡与外置 SSD**，并通过 `android.system.Os` (`pread`/`pwrite`/`fdatasync`/`fsync`) 与 `DirectByteBuffer` 测量 UFS / eMMC / 外接盘真实性能。
2. **本地源码编译 APK（JDK 17+ & Android SDK）**
   ```bash
   cd android
   ./gradlew testDebugUnitTest assembleRelease
   # 输出位于 android/app/build/outputs/apk/release/app-release.apk
   ```

---

## 核心功能一览

- **底层直通 I/O 引擎 (`POSIXFileIO`)**：`F_NOCACHE` + `F_RDAHEAD=0` 绕过页缓存；4096 字节对齐高熵随机数据与页级盐值防压缩/防去重；支持 `fsync` 与 `F_FULLFSYNC` 强落盘。
- **全参数可配置基准测速**：顺序读写（16 MB–16 GB 文件、4 KB–16 MB 块大小）、随机 4K（IOPS + MB/s + P50/P95/P99 延迟、Q1 vs Q4/Q8/Q16/Q32）、混合读写 70/30。
- **外接存储支持**：通过系统文件选择器挂载 USB-C / Lightning 的 U 盘、SD 卡与外置 SSD（支持 APFS / exFAT / FAT32 自动分片 / 只读 NTFS 保护）。
- **深度介质与场景洞察**：2–100 GB SLC 缓存拐点标记、TLC/QLC 颗粒意识报告、满盘衰减模拟、外设连接质量诊断、5 大真实场景测试集。
- **设备性能档案与战报分享**：按内部存储/外置盘自动建立长期档案与趋势曲线，支持并排对比及导出 **PNG 长图 / JSON / CSV / Markdown**。

---

## 常见问题 FAQ

<details>
<summary>1. 为什么测试结果有时比其他简单测速软件更低？</summary>

普通测速工具往往未启用 `F_NOCACHE` 或写入全零数据，测出的是系统内存缓存或控制器压缩后的虚高数值。FlashGauge 强制绕过内存缓存并使用高熵不可压缩数据，测出的是闪存与接口的真实物理速度。
</details>

<details>
<summary>2. 测试过程写入大量数据安全吗？会残留垃圾文件吗？</summary>

所有测试均在隔离的 `.FlashGaugeTemp` 目录（已标记不备份至 iCloud）中进行，并严格保留安全可用空间余量。无论测试正常完成、手动取消还是意外强退，应用都会在结束及下次启动时自动清理全部临时文件。
</details>

<details>
<summary>3. 欢迎提交真机实测数据！</summary>

欢迎在 [Issues — 真机实测档案](https://github.com/StarrySkyehk/FlashGauge/issues/new?template=benchmark_case_share.yml) 或 [Discussions](https://github.com/StarrySkyehk/FlashGauge/discussions) 分享你的 iPhone/iPad + 外置 SSD 实测成绩。
</details>

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。