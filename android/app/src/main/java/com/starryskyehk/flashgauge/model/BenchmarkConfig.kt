package com.starryskyehk.flashgauge.model

import kotlinx.serialization.Serializable

@Serializable
enum class BenchmarkWorkload(val displayName: String, val shortName: String) {
    FULL_SUITE("标准综合", "综合"),
    SEQUENTIAL_ONLY("仅顺序读写", "顺序"),
    RANDOM_4K_ONLY("仅随机 4K", "4K"),
    MIXED_IO("混合读写 70/30", "混合")
}

@Serializable
enum class IODirection(val displayName: String) {
    WRITE_AND_READ("先写后读"),
    WRITE_ONLY("仅写入"),
    READ_ONLY("仅读取")
}

@Serializable
enum class SyncPolicy(val displayName: String, val shortDescription: String) {
    NONE("仅页缓存 / 常规关闭", "写入后不强制刷盘，反映系统默认缓存表现"),
    FDATASYNC_END("结束 fdatasync", "绕过缓冲合并延迟，结束时强制数据落盘"),
    FSYNC_END("结束 fsync 强落盘", "同时刷新数据与元数据到物理存储介质"),
    ODSYNC_PER_CHUNK("O_DSYNC 同步直写", "每次写入直通介质落盘（极严格、低缓冲干扰）")
}

@Serializable
data class BenchmarkConfig(
    val workload: BenchmarkWorkload = BenchmarkWorkload.FULL_SUITE,
    val direction: IODirection = IODirection.WRITE_AND_READ,
    val sequentialFileSizeMB: Int = 512,
    val sequentialBlockSizeKB: Int = 1024,
    val randomFileSizeMB: Int = 256,
    val randomBlockSizeBytes: Int = 4096,
    val randomQueueDepth: Int = 8,
    val runHighQDComparison: Boolean = true,
    val randomDurationSeconds: Double = 5.0,
    val repeatCount: Int = 3,
    val warmupPass: Boolean = false,
    val cooldownSeconds: Double = 0.5,
    val bypassCacheHint: Boolean = true,
    val syncPolicy: SyncPolicy = SyncPolicy.FDATASYNC_END,
    val mixedReadRatio: Double = 0.7
) {
    fun clamped(): BenchmarkConfig = copy(
        sequentialFileSizeMB = sequentialFileSizeMB.coerceIn(16, 16384),
        sequentialBlockSizeKB = sequentialBlockSizeKB.coerceAtLeast(4),
        randomFileSizeMB = randomFileSizeMB.coerceIn(32, 4096),
        randomBlockSizeBytes = randomBlockSizeBytes.coerceAtLeast(4096),
        randomQueueDepth = randomQueueDepth.coerceIn(1, 32),
        randomDurationSeconds = randomDurationSeconds.coerceIn(2.0, 30.0),
        repeatCount = repeatCount.coerceIn(1, 12),
        cooldownSeconds = cooldownSeconds.coerceIn(0.0, 10.0),
        mixedReadRatio = mixedReadRatio.coerceIn(0.1, 0.9)
    )

    companion object {
        val sequentialFileSizePresetsMB = listOf(64, 128, 256, 512, 1024, 2048, 4096)
        val sequentialBlockSizeOptionsKB = listOf(4, 16, 64, 128, 256, 512, 1024, 4096, 8192, 16384)
        val randomFileSizePresetsMB = listOf(64, 128, 256, 512, 1024)
        val randomQueueDepthOptions = listOf(1, 4, 8, 16, 32)
        val repeatPresets = listOf(1, 3, 5, 6, 9, 10)
        val cooldownOptions = listOf(0.0, 0.5, 2.0, 5.0)
    }
}

@Serializable
data class StressConfig(
    val targetSizeGB: Double = 10.0,
    val blockSizeMB: Int = 4,
    val segmentSizeMB: Int = 2048,
    val rollingWindowMode: Boolean = false,
    val rollingWindowGB: Double = 4.0,
    val pauseOnCriticalThermal: Boolean = true,
    val syncPolicy: SyncPolicy = SyncPolicy.FDATASYNC_END
) {
    fun clamped(): StressConfig = copy(
        targetSizeGB = targetSizeGB.coerceIn(2.0, 100.0),
        blockSizeMB = blockSizeMB.coerceIn(1, 16),
        segmentSizeMB = segmentSizeMB.coerceIn(256, 2048),
        rollingWindowGB = rollingWindowGB.coerceIn(1.0, 32.0)
    )

    companion object {
        val targetPresetsGB = listOf(2.0, 5.0, 10.0, 20.0, 50.0, 100.0)
        val blockSizeOptionsMB = listOf(1, 2, 4, 8, 16)
    }
}
