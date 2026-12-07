package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.EvidenceFactor
import com.starryskyehk.flashgauge.model.InferredNANDType
import com.starryskyehk.flashgauge.model.NANDInferenceReport
import com.starryskyehk.flashgauge.model.SLCCacheAnalysis
import com.starryskyehk.flashgauge.model.VideoReadiness
import kotlin.math.max
import kotlin.math.min

object NandTypeInferencer {
    const val STANDARD_DISCLAIMER =
        "声明：由于 Android 应用沙盒权限限制，非 Root 设备无法直接读取 UFS/eMMC/USB 闪存颗粒底层 Flash ID 或 SMART 原始寄存器。本报告基于缓外直写绝对速率、SLC 跌落幅度、随机 4K 响应与曲线形态进行工程统计学推断，仅供参考。"

    fun infer(
        slcAnalysis: SLCCacheAnalysis,
        totalWrittenGB: Double,
        seqReadMBps: Double?,
        random4KWriteIOPS: Double?,
        random4KReadIOPS: Double?,
        freeCapacityGB: Double,
        isExternal: Boolean,
        fileSystemType: String
    ): NANDInferenceReport {
        val evidence = mutableListOf<EvidenceFactor>()
        val peakWrite = slcAnalysis.slcSpeedMBps
        val postWrite = if (slcAnalysis.exhaustionDetected) slcAnalysis.postCacheSpeedMBps else slcAnalysis.slcSpeedMBps
        val effectivePeak = max(peakWrite, seqReadMBps ?: 0.0)

        val videoReadiness = evaluateVideoReadiness(
            sustainedWriteMBps = postWrite,
            peakWriteMBps = peakWrite,
            isExternal = isExternal,
            fileSystemType = fileSystemType
        )

        val postInterp = when {
            postWrite >= 600.0 -> "极高的缓外直写能力，常见于多通道 UFS 4.0 / 旗舰 TLC + 独立缓存方案"
            postWrite >= 220.0 -> "稳健的 TLC 级缓外平台，能稳定维持主流高速顺序直写"
            postWrite >= 95.0 -> "中低速缓外平台（常见于经济型 TLC、UFS 2.x/3.0 或高速存储卡轻度降速）"
            else -> "极低缓外直写速率，符合典型 QLC 折叠写入（4-bit/cell）、eMMC 或入门闪存特征"
        }
        evidence += EvidenceFactor(
            title = if (slcAnalysis.exhaustionDetected) "缓外真实直写速率" else "持续稳态写入速率",
            measuredValue = String.format("%.0f MB/s", postWrite),
            interpretation = postInterp,
            weightLabel = "核心权重"
        )

        if (slcAnalysis.exhaustionDetected) {
            val dropInterp = when {
                slcAnalysis.dropPercent >= 65.0 -> "超过 65% 的断崖式跌落是 QLC 或激进伪 SLC 策略的典型表现"
                slcAnalysis.dropPercent >= 35.0 -> "中度缓存回落，常见于动态 SLC 缓存机制的 TLC 颗粒"
                else -> "轻微缓存回落，主控直写与缓存衔接平滑"
            }
            evidence += EvidenceFactor(
                title = "SLC 缓存耗尽与跌落幅度",
                measuredValue = String.format(
                    "%.2f GB 处跌落 %.1f%% (%.0f → %.0f MB/s)",
                    slcAnalysis.exhaustionPointGB ?: 0.0,
                    slcAnalysis.dropPercent,
                    slcAnalysis.slcSpeedMBps,
                    slcAnalysis.postCacheSpeedMBps
                ),
                interpretation = dropInterp,
                weightLabel = "高权重"
            )
        } else {
            evidence += EvidenceFactor(
                title = "SLC 缓存曲线形态",
                measuredValue = String.format("写入 %.1f GB 无明显断崖", totalWrittenGB),
                interpretation = if (totalWrittenGB >= 10.0) {
                    "大流量下仍保持平稳，可能具备大容量稳态直写或静态大缓存"
                } else {
                    "写入量尚未触发明显跌落（或受限于 USB 接口速率）"
                },
                weightLabel = "中权重"
            )
        }

        if (random4KReadIOPS != null && random4KWriteIOPS != null) {
            val iopsInterp = when {
                random4KReadIOPS >= 15000 && random4KWriteIOPS >= 10000 -> "随机 4K 响应极佳，多通道并发与映射表缓存表现优秀"
                random4KReadIOPS >= 5000 && random4KWriteIOPS >= 3000 -> "具备正常 UFS / SSD 级别的随机小文件调度能力"
                else -> "随机 4K 偏弱，可能受 USB OTG 桥接协议、SAF 通道、eMMC 或入门闪存限制"
            }
            evidence += EvidenceFactor(
                title = "随机 4K IOPS 特征",
                measuredValue = String.format("读 %.0f / 写 %.0f IOPS", random4KReadIOPS, random4KWriteIOPS),
                interpretation = iopsInterp,
                weightLabel = "辅助权重"
            )
        }

        val secGB = slcAnalysis.secondaryCliffGB
        val secSpeed = slcAnalysis.secondaryPostSpeedMBps
        if (secGB != null && secSpeed != null) {
            evidence += EvidenceFactor(
                title = "二段折叠 / 垃圾回收跌落",
                measuredValue = String.format("%.2f GB 后进一步降至 %.0f MB/s", secGB, secSpeed),
                interpretation = "出现二次降速台阶，说明一边写一边搬移折叠块的压力剧增，多见于 QLC 或高填充状态",
                weightLabel = "强特征"
            )
        }

        if (isExternal && effectivePeak <= 48.0 && slcAnalysis.dropPercent < 20.0) {
            evidence += EvidenceFactor(
                title = "接口带宽封顶检查",
                measuredValue = String.format("峰值 %.0f MB/s（近 USB 2.0 上限）", effectivePeak),
                interpretation = "被 480 Mbps 总线封顶，闪存本身真实颗粒特性已被接口掩盖",
                weightLabel = "一票否决"
            )
            return NANDInferenceReport(
                inferredType = InferredNANDType.INTERFACE_LIMITED,
                confidencePercent = 90,
                evidence = evidence,
                lifespanAdvice = "当前瓶颈位于 USB 2.0 OTG 线缆、扩展坞或手机 USB 口（~40 MB/s 封顶），颗粒性能尚未发挥，建议更换 USB 3.2 Gen 2 (10Gbps) 数据线后复测。",
                recommendedFreeSpacePercent = 15,
                videoReadiness = videoReadiness,
                disclaimer = STANDARD_DISCLAIMER
            )
        }

        if (!slcAnalysis.exhaustionDetected && totalWrittenGB < 4.0 && postWrite < 700.0) {
            return NANDInferenceReport(
                inferredType = InferredNANDType.INCONCLUSIVE,
                confidencePercent = 45,
                evidence = evidence,
                lifespanAdvice = "本次连续写入量不足 4 GB 且未触及缓存边界，建议运行 10–30 GB 持续压力测试以准确探测真实颗粒子系统。",
                recommendedFreeSpacePercent = 20,
                videoReadiness = videoReadiness,
                disclaimer = STANDARD_DISCLAIMER
            )
        }

        var inferred: InferredNANDType
        var confidence: Int

        if (slcAnalysis.exhaustionDetected) {
            if (postWrite < 110.0 && (slcAnalysis.dropPercent >= 55.0 || slcAnalysis.secondaryCliffGB != null)) {
                if (peakWrite >= 250.0 || (random4KReadIOPS ?: 0.0) >= 3500.0) {
                    inferred = InferredNANDType.QLC
                    confidence = if (slcAnalysis.dropPercent >= 65.0) 88 else 78
                } else {
                    inferred = InferredNANDType.ENTRY_FLASH
                    confidence = 80
                }
            } else if (postWrite >= 600.0 && slcAnalysis.dropPercent < 40.0) {
                inferred = InferredNANDType.HIGH_END_TLC
                confidence = 86
            } else if (postWrite >= 160.0) {
                inferred = InferredNANDType.MAINSTREAM_TLC
                confidence = 80
            } else if (peakWrite < 140.0 && (random4KWriteIOPS ?: 2000.0) < 1500.0) {
                inferred = InferredNANDType.ENTRY_FLASH
                confidence = 82
            } else {
                inferred = InferredNANDType.QLC
                confidence = 68
            }
        } else {
            when {
                postWrite >= 750.0 -> {
                    inferred = InferredNANDType.HIGH_END_TLC
                    confidence = if (totalWrittenGB >= 10.0) 85 else 74
                }
                postWrite >= 250.0 -> {
                    inferred = InferredNANDType.MAINSTREAM_TLC
                    confidence = if (totalWrittenGB >= 10.0) 78 else 66
                }
                postWrite >= 120.0 -> {
                    inferred = InferredNANDType.MAINSTREAM_TLC
                    confidence = 60
                }
                else -> {
                    inferred = InferredNANDType.ENTRY_FLASH
                    confidence = 75
                }
            }
        }

        if (slcAnalysis.thermalConfounderDetected) {
            confidence = max(45, confidence - 12)
        }
        if (freeCapacityGB > 0 && freeCapacityGB < 8.0) {
            confidence = max(40, confidence - 5)
        }

        val (freeSpaceTarget, lifespanAdvice) = when (inferred) {
            InferredNANDType.HIGH_END_TLC -> 15 to
                "高规格 TLC 颗粒与大带宽架构耐久度优秀，建议日常保留至少 15% 可用空间以维持最优垃圾回收效率。"
            InferredNANDType.MAINSTREAM_TLC -> 20 to
                "主流 TLC 颗粒寿命可靠，但随着剩余空间减少动态 SLC 缓存会成比例缩水；建议长期保持至少 20% 剩余空间。"
            InferredNANDType.QLC -> 25 to
                "疑似 QLC 颗粒 P/E 擦写寿命显著低于 TLC（约 1/3），且高占用时折叠写入放大明显。强烈建议预留 ≥ 25% 剩余空间，避免满盘高频重载录制。"
            InferredNANDType.ENTRY_FLASH -> 25 to
                "入门级闪存 / eMMC / 低阶主控对连续随机写入与热负载较敏感，建议重要数据多备份，避免长时间高负载写入。"
            InferredNANDType.INTERFACE_LIMITED -> 15 to "接口总线受限。"
            InferredNANDType.INCONCLUSIVE -> 20 to "请进行 ≥ 10 GB 持续压力测试以获得完整颗粒评估。"
        }

        return NANDInferenceReport(
            inferredType = inferred,
            confidencePercent = min(max(confidence, 35), 95),
            evidence = evidence,
            lifespanAdvice = lifespanAdvice,
            recommendedFreeSpacePercent = freeSpaceTarget,
            videoReadiness = videoReadiness,
            disclaimer = STANDARD_DISCLAIMER
        )
    }

    fun evaluateVideoReadiness(
        sustainedWriteMBps: Double,
        peakWriteMBps: Double,
        isExternal: Boolean,
        fileSystemType: String
    ): VideoReadiness {
        val lowerFs = fileSystemType.lowercase()
        val fat32Warning = lowerFs.contains("fat32") || lowerFs.contains("msdos") || lowerFs.contains("vfat")
        val s4k30 = sustainedWriteMBps >= 110.0 && !fat32Warning
        val s4k60 = sustainedWriteMBps >= 220.0 && !fat32Warning
        val s4k120 = sustainedWriteMBps >= 440.0 && !fat32Warning

        val note = when {
            fat32Warning ->
                "文件系统为 FAT32（单文件上限 4 GB），无法满足长时高码率 4K 视频直录要求，请格式化为 exFAT。"
            s4k120 ->
                String.format("缓外直写 %.0f MB/s，可胜任 4K120 / ProRes / MotionCam RAW 长期稳态直录。", sustainedWriteMBps)
            s4k60 ->
                String.format("缓外直写 %.0f MB/s，支持高码率 4K60 外录（4K120/RAW 需 ≥ 440 MB/s）。", sustainedWriteMBps)
            s4k30 ->
                String.format("缓外直写 %.0f MB/s，仅推荐 4K30 高码率录制；4K60 存在缓存耗尽后掉帧风险（峰值 %.0f MB/s）。", sustainedWriteMBps, peakWriteMBps)
            else -> {
                val prefix = if (isExternal) "外接存储" else "当前存储"
                String.format("%s缓外直写 %.0f MB/s，不建议用于高码率 RAW/Log 连续直录，存在较高掉帧风险。", prefix, sustainedWriteMBps)
            }
        }

        return VideoReadiness(
            supports4K30 = s4k30,
            supports4K60 = s4k60,
            supports4K120OrRaw = s4k120,
            bottleneckNote = note
        )
    }
}
