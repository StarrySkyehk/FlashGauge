import Foundation

enum NANDTypeInferencer {
    static let standardDisclaimer =
        "声明：由于 iOS 沙盒权限限制，应用无法直接读取存储芯片底层 Flash ID 或 SMART 原始寄存器。本报告基于缓外直写绝对速率、SLC 跌落幅度、随机 4K 响应与曲线形态进行工程统计学推断，仅供参考。"

    static func infer(
        slcAnalysis: SLCCacheAnalysis,
        totalWrittenGB: Double,
        seqReadMBps: Double?,
        random4KWriteIOPS: Double?,
        random4KReadIOPS: Double?,
        freeCapacityGB: Double,
        isExternal: Bool,
        fileSystemType: String
    ) -> NANDInferenceReport {
        var evidence: [EvidenceFactor] = []

        let peakWrite = slcAnalysis.slcSpeedMBps
        let postWrite = slcAnalysis.exhaustionDetected ? slcAnalysis.postCacheSpeedMBps : slcAnalysis.slcSpeedMBps
        let effectivePeak = max(peakWrite, seqReadMBps ?? 0)

        let proRes = evaluateProResReadiness(
            sustainedWriteMBps: postWrite,
            peakWriteMBps: peakWrite,
            isExternal: isExternal,
            fileSystemType: fileSystemType
        )

        // Factor 1: Post-cache direct write
        let postInterpretation: String
        if postWrite >= 600 {
            postInterpretation = "极高的缓外直写能力，常见于高并发多通道 TLC + 独立 DRAM/强主控方案"
        } else if postWrite >= 220 {
            postInterpretation = "稳健的 TLC 级缓外平台，能稳定维持主流高速顺序直写"
        } else if postWrite >= 95 {
            postInterpretation = "中低速缓外平台（常见于经济型 TLC、早期 UFS/SSD 或高速 UHS-II/SSD 轻度降速）"
        } else {
            postInterpretation = "极低缓外直写速率，符合典型 QLC 折叠写入（4-bit/cell）或入门闪存特征"
        }
        evidence.append(EvidenceFactor(
            title: slcAnalysis.exhaustionDetected ? "缓外真实直写速率" : "持续稳态写入速率",
            measuredValue: String(format: "%.0f MB/s", postWrite),
            interpretation: postInterpretation,
            weightLabel: "核心权重"
        ))

        // Factor 2: Cache drop behavior
        if slcAnalysis.exhaustionDetected {
            let dropInterp: String
            if slcAnalysis.dropPercent >= 65 {
                dropInterp = "超过 65% 的断崖式跌落是 QLC 或激进伪 SLC 策略的典型表现"
            } else if slcAnalysis.dropPercent >= 35 {
                dropInterp = "中度缓存回落，常见于动态 SLC 缓存机制的 TLC 颗粒"
            } else {
                dropInterp = "轻微缓存回落，主控直写与缓存衔接平滑"
            }
            evidence.append(EvidenceFactor(
                title: "SLC 缓存耗尽与跌落幅度",
                measuredValue: String(
                    format: "%.2f GB 处跌落 %.1f%% (%.0f → %.0f MB/s)",
                    slcAnalysis.exhaustionPointGB ?? 0,
                    slcAnalysis.dropPercent,
                    slcAnalysis.slcSpeedMBps,
                    slcAnalysis.postCacheSpeedMBps
                ),
                interpretation: dropInterp,
                weightLabel: "高权重"
            ))
        } else {
            evidence.append(EvidenceFactor(
                title: "SLC 缓存曲线形态",
                measuredValue: String(format: "写入 %.1f GB 无明显断崖", totalWrittenGB),
                interpretation: totalWrittenGB >= 10
                    ? "大流量下仍保持平稳，可能具备大容量稳态直写或静态大缓存"
                    : "写入量尚未触发明显跌落（或受限于接口速率）",
                weightLabel: "中权重"
            ))
        }

        // Factor 3: Random 4K if available
        if let r4kRead = random4KReadIOPS, let r4kWrite = random4KWriteIOPS {
            let iopsInterp: String
            if r4kRead >= 15000 && r4kWrite >= 10000 {
                iopsInterp = "随机 4K 响应极佳，多通道并发与映射表缓存表现优秀"
            } else if r4kRead >= 5000 && r4kWrite >= 3000 {
                iopsInterp = "具备正常 SSD 级别的随机小文件调度能力"
            } else {
                iopsInterp = "随机 4K 偏弱，可能受 USB 桥接协议、无 DRAM 或入门闪存限制"
            }
            evidence.append(EvidenceFactor(
                title: "随机 4K IOPS 特征",
                measuredValue: String(format: "读 %.0f / 写 %.0f IOPS", r4kRead, r4kWrite),
                interpretation: iopsInterp,
                weightLabel: "辅助权重"
            ))
        }

        // Factor 4: Secondary GC/folding cliff
        if let secGB = slcAnalysis.secondaryCliffGB, let secSpeed = slcAnalysis.secondaryPostSpeedMBps {
            evidence.append(EvidenceFactor(
                title: "二段折叠 / 垃圾回收跌落",
                measuredValue: String(format: "%.2f GB 后进一步降至 %.0f MB/s", secGB, secSpeed),
                interpretation: "出现二次降速台阶，说明一边写一边搬移折叠块的压力剧增，多见于 QLC 或高填充状态",
                weightLabel: "强特征"
            ))
        }

        // Guard 1: External USB 2.0 / bus bottleneck check
        if isExternal && effectivePeak <= 48.0 && slcAnalysis.dropPercent < 20.0 {
            evidence.append(EvidenceFactor(
                title: "接口带宽封顶检查",
                measuredValue: String(format: "峰值 %.0f MB/s（近 USB 2.0 上限）", effectivePeak),
                interpretation: "被 480 Mbps 总线封顶，闪存本身真实颗粒特性已被接口掩盖",
                weightLabel: "一票否决"
            ))
            return NANDInferenceReport(
                inferredType: .interfaceLimited,
                confidencePercent: 90,
                evidence: evidence,
                lifespanAdvice: "当前瓶颈位于 USB 2.0 线缆、扩展坞或主机接口（~40 MB/s 封顶），颗粒性能尚未发挥，建议更换 USB 3.2 Gen 2 (10Gbps) 线缆或使用支持 USB 3 的 Pro 机型后复测。",
                recommendedFreeSpacePercent: 15,
                proResReadiness: proRes,
                disclaimer: standardDisclaimer
            )
        }

        // Guard 2: Too short stress test with no cliff observed and modest speed
        if !slcAnalysis.exhaustionDetected && totalWrittenGB < 4.0 && postWrite < 700 {
            return NANDInferenceReport(
                inferredType: .inconclusive,
                confidencePercent: 45,
                evidence: evidence,
                lifespanAdvice: "本次连续写入量不足 4 GB 且未触及缓存边界，建议运行 10–30 GB 持续压力测试以准确探测真实颗粒子系统。",
                recommendedFreeSpacePercent: 20,
                proResReadiness: proRes,
                disclaimer: standardDisclaimer
            )
        }

        // Classification scoring
        var inferred: InferredNANDType
        var confidence: Int

        if slcAnalysis.exhaustionDetected {
            if postWrite < 110 && (slcAnalysis.dropPercent >= 55 || slcAnalysis.secondaryCliffGB != nil) {
                // Distinguish QLC SSD vs low-tier flash drive/SD card
                if peakWrite >= 250 || (random4KReadIOPS ?? 0) >= 3500 {
                    inferred = .qlc
                    confidence = slcAnalysis.dropPercent >= 65 ? 88 : 78
                } else {
                    inferred = .entryFlash
                    confidence = 80
                }
            } else if postWrite >= 600 && slcAnalysis.dropPercent < 40 {
                inferred = .highEndTLC
                confidence = 86
            } else if postWrite >= 160 {
                inferred = .mainstreamTLC
                confidence = 80
            } else if peakWrite < 140 && (random4KWriteIOPS ?? 2000) < 1500 {
                inferred = .entryFlash
                confidence = 82
            } else {
                inferred = .qlc
                confidence = 68
            }
        } else {
            // No exhaustion cliff detected
            if postWrite >= 750 {
                inferred = .highEndTLC
                confidence = totalWrittenGB >= 10 ? 85 : 74
            } else if postWrite >= 250 {
                inferred = .mainstreamTLC
                confidence = totalWrittenGB >= 10 ? 78 : 66
            } else if postWrite >= 120 {
                inferred = .mainstreamTLC
                confidence = 60
            } else {
                inferred = .entryFlash
                confidence = 75
            }
        }

        if slcAnalysis.thermalConfounderDetected {
            confidence = max(45, confidence - 12)
        }

        let lifespanAdvice: String
        let freeSpaceTarget: Int
        switch inferred {
        case .highEndTLC:
            freeSpaceTarget = 15
            lifespanAdvice = "高规格 TLC 颗粒与大带宽架构耐久度优秀（通常 ≥ 600 TBW/TB），建议日常保留至少 15% 可用空间以维持最优垃圾回收效率。"
        case .mainstreamTLC:
            freeSpaceTarget = 20
            lifespanAdvice = "主流 TLC 颗粒寿命可靠，但随着剩余空间减少动态 SLC 缓存会成比例缩水；建议长期保持至少 20% 剩余空间，避免满盘高频重载写入。"
        case .qlc:
            freeSpaceTarget = 25
            lifespanAdvice = "疑似 QLC 颗粒 P/E 擦写寿命显著低于 TLC（约 1/3），且高占用时折叠写入放大明显。强烈建议预留 ≥ 25% 剩余空间，避免用于高频剪辑缓存盘或满盘长期录制。"
        case .entryFlash:
            freeSpaceTarget = 25
            lifespanAdvice = "入门级闪存/低阶主控对连续随机写入与热负载较敏感，建议重要数据多备份，避免长时间高负载写入。"
        case .interfaceLimited:
            freeSpaceTarget = 15
            lifespanAdvice = "接口总线受限。"
        case .inconclusive:
            freeSpaceTarget = 20
            lifespanAdvice = "请进行 ≥ 10 GB 持续压力测试以获得完整颗粒评估。"
        }

        if freeCapacityGB > 0 && freeCapacityGB < 8 {
            confidence = max(40, confidence - 5)
        }

        return NANDInferenceReport(
            inferredType: inferred,
            confidencePercent: min(max(confidence, 35), 95),
            evidence: evidence,
            lifespanAdvice: lifespanAdvice,
            recommendedFreeSpacePercent: freeSpaceTarget,
            proResReadiness: proRes,
            disclaimer: standardDisclaimer
        )
    }

    static func evaluateProResReadiness(
        sustainedWriteMBps: Double,
        peakWriteMBps: Double,
        isExternal: Bool,
        fileSystemType: String
    ) -> ProResReadiness {
        let lowerFS = fileSystemType.lowercased()
        let fat32Warning = lowerFS.contains("fat32") || lowerFS.contains("msdos")
        let s4k30 = sustainedWriteMBps >= 110 && !fat32Warning
        let s4k60 = sustainedWriteMBps >= 220 && !fat32Warning
        let s4k120 = sustainedWriteMBps >= 440 && !fat32Warning

        let note: String
        if fat32Warning {
            note = "文件系统为 FAT32（单文件上限 4 GB），无法满足长时 ProRes 外录要求，请格式化为 exFAT 或 APFS。"
        } else if s4k120 {
            note = String(format: "缓外直写 %.0f MB/s，可胜任 ProRes 4K120 / 4K60 长期稳态录制。", sustainedWriteMBps)
        } else if s4k60 {
            note = String(format: "缓外直写 %.0f MB/s，支持 ProRes 4K60 外录（4K120 需 ≥ 440 MB/s）。", sustainedWriteMBps)
        } else if s4k30 {
            note = String(format: "缓外直写 %.0f MB/s，仅推荐 ProRes 4K30；4K60 存在缓存耗尽后掉帧风险（峰值曾达 %.0f MB/s）。", sustainedWriteMBps, peakWriteMBps)
        } else {
            let prefix = isExternal ? "外接存储" : "当前存储"
            note = String(format: "%@缓外直写 %.0f MB/s，不建议用于 Apple ProRes 直接录制，存在极高断流/掉帧风险。", prefix, sustainedWriteMBps)
        }

        return ProResReadiness(
            supports4K30: s4k30,
            supports4K60: s4k60,
            supports4K120: s4k120,
            bottleneckNote: note
        )
    }
}
