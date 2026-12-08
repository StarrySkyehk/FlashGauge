package com.starryskyehk.flashgauge

import com.starryskyehk.flashgauge.engine.AlignedDirectBuffer
import com.starryskyehk.flashgauge.engine.BenchmarkEngine
import com.starryskyehk.flashgauge.engine.CancellationToken
import com.starryskyehk.flashgauge.engine.LocalStorageBackend
import com.starryskyehk.flashgauge.engine.StorageIOUtil
import com.starryskyehk.flashgauge.model.BenchmarkConfig
import com.starryskyehk.flashgauge.model.BenchmarkWorkload
import com.starryskyehk.flashgauge.model.IODirection
import com.starryskyehk.flashgauge.model.SyncPolicy
import com.starryskyehk.flashgauge.model.VolumeMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageIOTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testAlignedDirectBufferProducesHighEntropyAndUniquePageSalts() {
        val buf = AlignedDirectBuffer(16384)
        buf.fillHighEntropy(0x123456789ABCDEF0L)
        buf.stampPageSalts(42L)

        var nonZero = 0
        for (i in 0 until 16384) {
            if (buf.buffer.get(i).toInt() != 0) nonZero++
        }
        assertTrue(nonZero > 15000)

        val salt0 = buf.buffer.getLong(0)
        val salt1 = buf.buffer.getLong(4096)
        assertNotEquals(salt0, salt1)
    }

    @Test
    fun testSequentialWriteReadAndRandom4KWithCleanup() = runBlocking {
        val root = tempFolder.newFolder("fg_bench_sandbox")
        val backend = LocalStorageBackend(root, isInternal = true, displayName = "TestSandbox")
        val cap = backend.capacityInfo()
        val meta = VolumeMetadata(
            name = "TestSandbox",
            fileSystemType = backend.fileSystemType(),
            totalBytes = cap.first,
            availableBytes = cap.second,
            usedBytes = (cap.first - cap.second).coerceAtLeast(0L),
            occupancyPercent = 25.0,
            isInternal = true,
            isRemovable = false,
            isReadOnly = false
        )

        val config = BenchmarkConfig(
            workload = BenchmarkWorkload.FULL_SUITE,
            direction = IODirection.WRITE_AND_READ,
            sequentialFileSizeMB = 16,
            sequentialBlockSizeKB = 1024,
            randomFileSizeMB = 32,
            randomBlockSizeBytes = 4096,
            randomQueueDepth = 2,
            runHighQDComparison = false,
            randomDurationSeconds = 2.0,
            repeatCount = 2,
            warmupPass = false,
            cooldownSeconds = 0.0,
            syncPolicy = SyncPolicy.FDATASYNC_END
        )

        val result = BenchmarkEngine.run(
            backend = backend,
            metadata = meta,
            rawConfig = config,
            thermalProvider = { 0 },
            token = CancellationToken(),
            onProgress = {}
        )

        assertNotNull(result.seqWrite)
        assertNotNull(result.seqRead)
        assertNotNull(result.random4KWriteQ1)
        assertNotNull(result.random4KReadQ1)
        assertTrue((result.seqWrite?.median ?: 0.0) > 0.0)
        assertTrue((result.random4KReadQ1?.iops?.median ?: 0.0) > 0.0)

        val leftOver = File(root, StorageIOUtil.TEMP_DIR_NAME)
        assertFalse(leftOver.exists())
    }
}
