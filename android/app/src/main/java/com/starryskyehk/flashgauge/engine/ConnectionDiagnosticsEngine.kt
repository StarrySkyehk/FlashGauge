package com.starryskyehk.flashgauge.engine

import com.starryskyehk.flashgauge.model.ConnectionDiagnosisResult
import com.starryskyehk.flashgauge.model.HostUSBPortSpec
import com.starryskyehk.flashgauge.model.LinkSpeedTier
import com.starryskyehk.flashgauge.model.SpeedSample
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

data class DiagnosticsProgress(
    val stepName: String,
    val fractionCompleted: Double,
    val liveMBps: Double
)

object ConnectionDiagnosticsEngine {
    suspend fun run(
        backend: StorageBackend,
        metadata: VolumeMetadata,
        hostPortSpec: HostUSBPortSpec,
        thermalProvider: () -> Int,
        token: CancellationToken,
        onProgress: (DiagnosticsProgress) -> Unit
    ): ConnectionDiagnosisResult = withContext(Dispatchers.IO) {
        val startNs = StorageIOUtil.monotonicNanos()
        var seqWriteMBps = 0.0
        var seqReadMBps = 0.0
        val burstSamples = mutableListOf<SpeedSample>()
        val burstLatenciesMs = mutableListOf<Double>()

        if (!metadata.isReadOnly) {
            backend.prepareTempDir()
            try {
                val (_, avail) = backend.capacityInfo()
                val testBytes = if (avail > 0) {
                    min(256L * 1_048_576L, max(32L * 1_048_576L, avail / 4L))
                } else {
                    128L * 1_048_576L
                }
                if (avail in 1 until (testBytes + 32L * 1_048_576L)) {
                    throw StorageIOException.InsufficientSpace(testBytes + 32L * 1_048_576L, avail)
                }

                onProgress(DiagnosticsProgress("1/3 测量链路峰值写入带宽...", 0.15, 0.0))
                val wOut = BenchmarkEngine.runSequentialWrite(
                    backend = backend,
                    namePrefix = "fg_diag_seq",
                    totalBytes = testBytes,
                    blockSizeBytes = 4 * 1_048_576,
                    syncPolicy = SyncPolicy.FDATASYNC_END,
                    isFAT32 = metadata.isFAT32Limited,
                    thermalProvider = thermalProvider,
                    token = token,
                    startNs = startNs
                ) { sample ->
                    onProgress(DiagnosticsProgress("1/3 测量链路峰值写入带宽...", 0.25, sample.instantMBps))
                }
                seqWriteMBps = wOut.mbps

                onProgress(DiagnosticsProgress("2/3 测量链路峰值读取带宽...", 0.45, 0.0))
                seqReadMBps = BenchmarkEngine.runSequentialRead(
                    backend = backend,
                    segmentNames = wOut.segmentNames,
                    blockSizeBytes = 4 * 1_048_576,
                    thermalProvider = thermalProvider,
                    token = token,
                    startNs = startNs
                ) { sample ->
                    onProgress(DiagnosticsProgress("2/3 测量链路峰值读取带宽...", 0.60, sample.instantMBps))
                }
                wOut.segmentNames.forEach { backend.deleteFile(it) }

                onProgress(DiagnosticsProgress("3/3 检测总线抖动与供电掉速卡顿...", 0.72, 0.0))
                val burstName = "fg_diag_burst.tmp"
                val burstCount = 80
                val burstChunk = 1_048_576
                val buf = AlignedDirectBuffer(burstChunk)
                buf.fillHighEntropy(0x334455667788L)

                try {
                    backend.openFile(burstName, FileOpenMode.WRITE_CREATE_TRUNCATE, SyncPolicy.FDATASYNC_END).use { handle ->
                        for (idx in 0 until burstCount) {
                            StorageIOUtil.checkCancel(token)
                            buf.stampPageSalts((idx + 1).toLong())
                            val tA = StorageIOUtil.monotonicNanos()
                            handle.writeChunk(buf, burstChunk)
                            val tB = StorageIOUtil.monotonicNanos()

                            val dtSec = max(0.00001, (tB - tA) / 1e9)
                            val latMs = dtSec * 1000.0
                            val instMBps = 1.0 / dtSec
                            burstLatenciesMs += latMs
                            burstSamples += SpeedSample(
                                elapsedSeconds = (tB - startNs) / 1e9,
                                writtenGB = (idx + 1) / 1000.0,
                                instantMBps = instMBps,
                                rollingAvgMBps = instMBps,
                                thermalLevel = thermalProvider(),
                                latencyMs = latMs
                            )

                            if (idx % 8 == 0) {
                                onProgress(
                                    DiagnosticsProgress(
                                        "3/3 检测总线抖动与供电掉速卡顿 (${idx + 1}/$burstCount)...",
                                        0.72 + 0.25 * (idx.toDouble() / burstCount),
                                        instMBps
                                    )
                                )
                            }
                        }
                        handle.sync(SyncPolicy.FDATASYNC_END)
                    }
                } finally {
                    backend.deleteFile(burstName)
                }
            } finally {
                backend.cleanupTempDir()
            }
        } else {
            onProgress(DiagnosticsProgress("检测到只读卷，执行只读链路评估...", 0.4, 0.0))
            val roHandle = backend.findLargestReadableFile(1_048_576L)
            if (roHandle != null) {
                roHandle.use { handle ->
                    val buf = AlignedDirectBuffer(4 * 1_048_576)
                    val t0 = StorageIOUtil.monotonicNanos()
                    var totalRead = 0L
                    while (totalRead < 128L * 1_048_576L) {
                        StorageIOUtil.checkCancel(token)
                        val n = handle.readChunk(buf, 4 * 1_048_576)
                        if (n <= 0) break
                        totalRead += n
                    }
                    val dt = max(0.001, (StorageIOUtil.monotonicNanos() - t0) / 1e9)
                    seqReadMBps = (totalRead / 1_048_576.0) / dt
                }
            }
        }

        val peakThroughput = max(seqReadMBps, seqWriteMBps)
        val estimatedTier = when {
            peakThroughput < 55.0 -> LinkSpeedTier.USB2
            peakThroughput < 180.0 -> LinkSpeedTier.UHS1_OR_LIMITED
            peakThroughput < 580.0 -> LinkSpeedTier.USB3_GEN1
            peakThroughput < 1250.0 -> LinkSpeedTier.USB3_GEN2
            else -> LinkSpeedTier.USB4_OR_GEN2X2
        }

        val latSorted = burstLatenciesMs.sorted()
        val latMedian = StatisticsCalculator.percentile(latSorted, 0.5)
        val latAvg = if (burstLatenciesMs.isEmpty()) 0.0 else burstLatenciesMs.average()
        val latP99 = StatisticsCalculator.percentile(latSorted, 0.99)
        val speedSummary = StatisticsCalculator.summarize(burstSamples.map { it.instantMBps })
        val stutterThreshold = max(15.0, latMedian * 4.5)
        val stutterCount = burstLatenciesMs.count { it > stutterThreshold }

        val hostPortBottleneck = !metadata.isInternal && hostPortSpec.isUSB2Limited && estimatedTier == LinkSpeedTier.USB2
        val cableSuspected = when {
            metadata.isInternal -> false
            !hostPortSpec.isUSB2Limited && (estimatedTier == LinkSpeedTier.USB2 || estimatedTier == LinkSpeedTier.UHS1_OR_LIMITED) -> true
            hostPortSpec == HostUSBPortSpec.USB3_GEN2 && estimatedTier == LinkSpeedTier.USB3_GEN1 && seqReadMBps < 500.0 -> true
            else -> false
        }

        val fsAudit = mutableListOf<String>()
        val fs = metadata.fileSystemType
        fsAudit += "文件系统：$fs"
        if (metadata.isReadOnly) {
            fsAudit += "只读状态：检测到仅可读权限（常见于原生 NTFS 驱动或写保护 SD 卡），Android 无法直接写入。"
        } else {
            fsAudit += "读写权限：正常可读写"
        }
        if (metadata.isFAT32Limited) {
            fsAudit += "警告：FAT32 存在单文件 4 GB 上限，4K 长视频录制或系统镜像拷贝将被强制截断。"
        } else if (fs.contains("exFAT", ignoreCase = true)) {
            fsAudit += "exFAT 跨平台兼容性极佳（Android / Windows / macOS 通用），无 4 GB 单文件限制；拔出前请安全卸载。"
        } else if (fs.contains("F2FS", ignoreCase = true) || fs.contains("EXT4", ignoreCase = true)) {
            fsAudit += "$fs 为 Linux/Android 原生高性能日志/闪存文件系统，并发低延迟表现优秀。"
        }

        val safNote = if (metadata.isInternal) {
            "内置存储采用 POSIX 原生文件描述符直接访问，无 SAF 代理层开销。"
        } else {
            "外接存储通过 Android SAF ParcelFileDescriptor 底层文件描述符直连读写；部分机型 FUSE 桥接会带来约 5%–15% 极限带宽损耗。"
        }

        val videoReadiness = NandTypeInferencer.evaluateVideoReadiness(
            sustainedWriteMBps = seqWriteMBps,
            peakWriteMBps = seqWriteMBps,
            isExternal = !metadata.isInternal,
            fileSystemType = fs
        )

        var score = 100
        when (estimatedTier) {
            LinkSpeedTier.USB2 -> score -= 45
            LinkSpeedTier.UHS1_OR_LIMITED -> score -= 25
            LinkSpeedTier.USB3_GEN1 -> if (hostPortSpec == HostUSBPortSpec.USB3_GEN2) score -= 12
            else -> Unit
        }
        if (metadata.isReadOnly) score -= 25
        if (metadata.isFAT32Limited) score -= 18
        if (stutterCount >= 5) score -= 18 else if (stutterCount >= 2) score -= 8
        if (speedSummary.cvPercent >= 25.0) score -= 15 else if (speedSummary.cvPercent >= 12.0) score -= 7
        score = score.coerceIn(10, 100)

        val recommendations = mutableListOf<String>()
        if (hostPortBottleneck) {
            recommendations += "手机端接口识别为 ${hostPortSpec.displayName}，硬件总线上限约 35–45 MB/s，非线材或固态硬盘故障。"
        } else if (cableSuspected) {
            if (estimatedTier == LinkSpeedTier.USB2) {
                recommendations += "检测到高速手机接口仅跑出 USB 2.0 速率（~${peakThroughput.toInt()} MB/s）！极可能使用了纯充电线（仅含 USB 2.0 芯线）或老旧 OTG 转接头，请更换标注 10Gbps 的全功能 C-to-C 数据线。"
            } else {
                recommendations += "当前协商速率约 ${estimatedTier.shortName}，若确认使用的是 10Gbps 外置 SSD，请排查 5Gbps 线缆、扩展坞降速或硬盘盒桥接芯片限制。"
            }
        }
        if (stutterCount >= 2) {
            recommendations += "检测到 $stutterCount 次突发微卡顿（P99 延迟达 ${String.format("%.1f", latP99)} ms），可能存在 OTG 供电不足或接口松动；大功率硬盘建议接入带 PD 供电的拓展坞。"
        }
        if (metadata.isFAT32Limited) {
            recommendations += "建议在电脑或手机格式化中将外置盘格式化为 exFAT 以解除 4 GB 单文件限制。"
        }
        if (metadata.isReadOnly) {
            recommendations += "NTFS 在多数未 Root 的 Android 手机上仅支持只读，若需双向读写请备份后改为 exFAT。"
        }
        if (recommendations.isEmpty()) {
            recommendations += "连接链路、总线协商带宽与供电稳定性均处于优秀状态，可直接用于高速传输与外录作业。"
        }

        val verdict = when {
            metadata.isInternal ->
                String.format("内置卷快速探测：读 %.0f MB/s / 写 %.0f MB/s（此诊断模块主要针对外接 USB-C / OTG 存储）。", seqReadMBps, seqWriteMBps)
            hostPortBottleneck ->
                "手机接口受限于 USB 2.0 (480 Mbps)，外设链路已达主机上限。"
            cableSuspected ->
                String.format("疑似线缆/转接器降速瓶颈！主机支持 %s，实测仅协商在 %s。", hostPortSpec.displayName, estimatedTier.shortName)
            else ->
                String.format("外接链路状态良好（协商等级：%s），读 %.0f MB/s / 写 %.0f MB/s，微卡顿 %d 次。", estimatedTier.shortName, seqReadMBps, seqWriteMBps, stutterCount)
        }

        ConnectionDiagnosisResult(
            volumeMetadata = metadata,
            hostPortSpec = hostPortSpec,
            estimatedTier = estimatedTier,
            peakSeqReadMBps = seqReadMBps,
            peakSeqWriteMBps = seqWriteMBps,
            burstLatencyAvgMs = latAvg,
            burstLatencyP99Ms = latP99,
            stutterCount = stutterCount,
            jitterCVPercent = speedSummary.cvPercent,
            burstSamples = burstSamples,
            cableBottleneckSuspected = cableSuspected,
            hostPortBottleneck = hostPortBottleneck,
            safOverheadNote = safNote,
            fileSystemAudit = fsAudit,
            videoReadiness = videoReadiness,
            healthScore = score,
            verdict = verdict,
            recommendations = recommendations
        )
    }
}
