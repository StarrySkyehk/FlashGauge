# FlashGauge — iOS 专业存储测速与介质深度诊断工具

FlashGauge 是一款基于原生 **Swift / SwiftUI / Darwin POSIX I/O** 构建的 iOS 存储基准测试与闪存介质洞察应用（最低支持 **iOS 16.0**，零第三方依赖），可通过 **GitHub Actions macOS Runner** 自动测试、编译并打包生成可侧载安装的 `FlashGauge.ipa`。

---

## 核心功能矩阵

### 1. 基础专业测速（抗波动、绕过系统缓存）
- **底层直通 I/O 引擎 (`POSIXFileIO`)**：默认启用 `F_NOCACHE` 与 `F_RDAHEAD=0` 绕过 iOS 页面缓存，配合 4096 字节对齐的高熵伪随机数据与页级唯一盐值（防止 APFS / SSD 压缩或去重作弊），支持 `fsync` 与 `F_FULLFSYNC` 强落盘屏障。
- **顺序读写测试**：支持自定义测试文件大小（16 MB – 16 GB）和块大小（4 KB – 16 MB），支持大文件自动分片以兼容 FAT32。
- **随机 4K 读写测试**：同时输出 **IOPS 与 MB/s 双单位**，并统计平均/P50/P95/P99 延迟（µs/ms），支持单队列 Q1 与高并发队列深度（Q4 / Q8 / Q16 / Q32）对比。
- **多次重复测试与稳定性统计**：默认 3 次或 6 次（支持 1–12 次及预热轮次、轮间冷却），输出 **中位数、最小值、最大值、均值、四分位距 IQR、变异系数 CV% 与稳定性评级**，结合系统热状态诊断波动原因。
- **外接存储支持**：通过 `UIDocumentPickerViewController` + iOS 安全作用域书签，直接测试通过 **USB-C / Lightning** 连接的 U 盘、SD 卡及外置固态硬盘（自动识别 APFS / exFAT / FAT32 / 只读 NTFS）。
- **测试参数完全可配置**：工作负载（综合 / 仅顺序 / 仅 4K / 混合读写 70/30）、读写方向（先写后读 / 仅写 / 仅读）、文件大小、块大小、队列深度、采样时长、重复次数、预热、冷却、缓存策略全可调。
- **结果导出与分享**：支持渲染高清 **PNG 仪表长图战报**，以及导出 **JSON**、**CSV** 和一键复制 **Markdown** 报告。

### 2. 差异化深度诊断能力
1. **SLC 缓存耗尽点精确标记 & 缓外真实速度报告**：支持 **2–100 GB** 持续写入（支持全分配模式与空间受限时的滚动窗口模式，含过热保护），基于滑动中位数滤波 + O(n) 分段阶跃变点检测精确定位缓存耗尽点（GB）、缓内峰值速度、缓外真实直写速度与跌落幅度，并检测二段折叠降速及热节流干扰。
2. **存储颗粒类型推断（TLC vs QLC）与“颗粒意识”报告**：结合缓外直写绝对速率、跌落比例、二次折叠与随机 4K 响应等多维指标给出颗粒分类、置信度、证据链拆解、TBW 寿命与空间预留建议，以及 **Apple ProRes 4K30 / 4K60 / 4K120** 外录可用性评估。
3. **存储占用比例对性能的影响（“满盘衰减”模拟）**：从当前实际占用率出发，以安全可控的方式写入高熵占位数据模拟高占满度（默认强制保留安全余量并支持退出/重开自动清理），绘制速度随空间占用率变化的衰减曲线与性能拐点。
4. **外接存储“连接质量诊断”**：结合宿主 iPhone / iPad 的实际 USB 口规格（如 Lightning USB 2.0、iPhone 非 Pro 版 USB-C 2.0、Pro 版 USB 3.2 Gen 2 10Gbps、iPad Thunderbolt），执行峰值带宽探测 + 80 次突发微卡顿（Jitter / P99）检测 + 文件系统审计，精准定位“劣质纯充电线降速”与“供电不足卡顿”。
5. **真实场景模拟测试集（一键运行 / 单项重测）**：
   - ProRes 4K60 视频连续码流与掉帧秒数监测
   - RAW 相机多帧连拍落盘效率（fps）
   - 大型游戏资产包 + 着色器冷加载耗时预估（换算 2 GB 关卡耗时）
   - 相册 / 微信多级目录 300 个小文件高频读写元数据吞吐
   - 同卷大文件复制速率及 10 GB / 50 GB 传输时间预估
6. **设备性能档案与历史追踪**：按内部存储 / 各外置盘自动建立独立档案，追踪随时间与空间占用率变化的性能趋势曲线，支持任意两条记录并排对比及常见存储梯队基准对照。

---

## 工程结构

```text
FlashGauge/
├── project.yml                         # XcodeGen 工程描述文件
├── .github/workflows/build-ipa.yml     # GitHub Actions macOS 测试与无签名 IPA 构建流水线
├── FlashGauge/
│   ├── App/                            # 应用入口、全局状态与 5-Tab 导航
│   ├── Models/                         # 测试配置、统计结果、SLC/颗粒/诊断/场景/档案模型
│   ├── Engine/                         # POSIXFileIO、统计计算、基准/压力/SLC/颗粒/满盘/诊断/场景引擎
│   ├── Services/                       # 设备信息、外接存储书签管理、历史持久化、报告导出
│   ├── Views/                          # 暗黑精密仪表盘 SwiftUI + Charts 界面
│   └── Resources/                      # Info.plist、PrivacyInfo.xcprivacy、AppIcon
└── FlashGaugeTests/                    # XCTest 单元测试与真实沙盒 I/O 集成测试
```

---

## GitHub Actions 编译与侧载安装指南

1. **自动编译 IPA**：每次推送或发起 PR 时，GitHub Actions 的 `macos-15` Runner 会自动运行 `xcodegen generate`、在 iOS Simulator 上执行全部 `FlashGaugeTests`，随后构建 Release `iphoneos` 产物并打包为 `FlashGauge.ipa`。
2. **下载 IPA**：打开仓库的 **Actions** 页面 → 选择最新的成功运行记录 → 在 **Artifacts** 区域下载 `FlashGauge-iOS-IPA`（内含 `FlashGauge.ipa`）；或推送 `v*` 标签自动发布 GitHub Release。
3. **安装到 iPhone / iPad**：
   - **AltStore / SideStore / Sideloadly**（免越狱，使用个人免费 Apple ID 签名后安装）。
   - **TrollStore**（支持永久免签直接安装未签名 IPA）。
   - **自建企业/个人开发者证书重签**。