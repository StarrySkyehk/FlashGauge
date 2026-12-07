package com.starryskyehk.flashgauge.service

import com.starryskyehk.flashgauge.model.HistoryRecord
import com.starryskyehk.flashgauge.model.InferredNANDType
import com.starryskyehk.flashgauge.model.RecordPayload
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.abs
import kotlin.math.max

data class DriveProfile(
    val id: String,
    val displayName: String,
    val isExternal: Boolean,
    val fileSystemType: String,
    val runCount: Int,
    val latestTimestampMs: Long,
    val bestSeqReadMBps: Double?,
    val bestSeqWriteMBps: Double?,
    val best4KReadIOPS: Double?,
    val best4KWriteIOPS: Double?,
    val latestPostCacheMBps: Double?,
    val latestNANDType: InferredNANDType?,
    val records: List<HistoryRecord>
)

class HistoryStore(private val storeFile: File) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    var records: List<HistoryRecord> = emptyList()
        private set

    init {
        storeFile.parentFile?.mkdirs()
        load()
    }

    fun load() {
        if (!storeFile.exists()) {
            records = emptyList()
            return
        }
        records = try {
            json.decodeFromString<List<HistoryRecord>>(storeFile.readText())
                .sortedByDescending { it.timestampEpochMs }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveRecord(record: HistoryRecord) {
        records = listOf(record) + records
        persist()
    }

    fun deleteRecord(id: String) {
        records = records.filterNot { it.id == id }
        persist()
    }

    fun clearAll() {
        records = emptyList()
        persist()
    }

    private fun persist() {
        try {
            storeFile.parentFile?.mkdirs()
            storeFile.writeText(json.encodeToString(records))
        } catch (_: Throwable) {
        }
    }

    val driveProfiles: List<DriveProfile>
        get() = records.groupBy { it.targetId }.map { (targetId, group) ->
            val sorted = group.sortedByDescending { it.timestampEpochMs }
            val latest = sorted.first()
            var bestSeqR: Double? = null
            var bestSeqW: Double? = null
            var best4KR: Double? = null
            var best4KW: Double? = null
            var latestPostCache: Double? = null
            var latestNAND: InferredNANDType? = null

            for (rec in sorted) {
                when (val p = rec.payload) {
                    is RecordPayload.Benchmark -> {
                        p.result.seqRead?.median?.let { bestSeqR = max(bestSeqR ?: 0.0, it) }
                        p.result.seqWrite?.median?.let { bestSeqW = max(bestSeqW ?: 0.0, it) }
                        (p.result.random4KReadHighQD?.iops?.median ?: p.result.random4KReadQ1?.iops?.median)?.let {
                            best4KR = max(best4KR ?: 0.0, it)
                        }
                        (p.result.random4KWriteHighQD?.iops?.median ?: p.result.random4KWriteQ1?.iops?.median)?.let {
                            best4KW = max(best4KW ?: 0.0, it)
                        }
                    }
                    is RecordPayload.Stress -> {
                        if (latestPostCache == null) latestPostCache = p.result.slcAnalysis.postCacheSpeedMBps
                        if (latestNAND == null) latestNAND = p.result.nandReport.inferredType
                        bestSeqW = max(bestSeqW ?: 0.0, p.result.peakMBps)
                    }
                    is RecordPayload.Diagnostics -> {
                        bestSeqR = max(bestSeqR ?: 0.0, p.result.peakSeqReadMBps)
                        bestSeqW = max(bestSeqW ?: 0.0, p.result.peakSeqWriteMBps)
                    }
                    else -> Unit
                }
            }

            DriveProfile(
                id = targetId,
                displayName = latest.targetName,
                isExternal = latest.isExternal,
                fileSystemType = latest.fileSystemType,
                runCount = sorted.size,
                latestTimestampMs = latest.timestampEpochMs,
                bestSeqReadMBps = bestSeqR,
                bestSeqWriteMBps = bestSeqW,
                best4KReadIOPS = best4KR,
                best4KWriteIOPS = best4KW,
                latestPostCacheMBps = latestPostCache,
                latestNANDType = latestNAND,
                records = sorted
            )
        }.sortedByDescending { it.latestTimestampMs }

    fun latestBenchmark(targetId: String) = records
        .asSequence()
        .filter { it.targetId == targetId }
        .mapNotNull { (it.payload as? RecordPayload.Benchmark)?.result }
        .firstOrNull()

    fun latestStressRecord(targetId: String): HistoryRecord? = records
        .firstOrNull { it.targetId == targetId && it.payload is RecordPayload.Stress }

    fun degradationAlert(targetId: String): String? {
        val benchRecords = records
            .filter { it.targetId == targetId && it.payload is RecordPayload.Benchmark }
            .sortedBy { it.timestampEpochMs }
        if (benchRecords.size < 2) return null
        val earliest = benchRecords.first()
        val latest = benchRecords.last()
        val w0 = (earliest.payload as RecordPayload.Benchmark).result.seqWrite?.median ?: return null
        val w1 = (latest.payload as RecordPayload.Benchmark).result.seqWrite?.median ?: return null
        if (w0 <= 0.0) return null
        val deltaPct = (w1 - w0) / w0 * 100.0
        if (deltaPct <= -20.0) {
            return String.format(
                "历史对比提醒：当前顺序写入相比首次建档下降 %.1f%%（当时占用 %.0f%% → 当前 %.0f%%）。",
                abs(deltaPct),
                earliest.deviceSnapshot.occupancyPercent,
                latest.deviceSnapshot.occupancyPercent
            )
        }
        return null
    }
}
