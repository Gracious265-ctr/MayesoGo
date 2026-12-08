package com.mayesogo.app.data.exams

import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.entity.ExamEntity
import javax.inject.Inject

/** The small part of Room that the downloader needs, kept easy to fake in tests. */
interface PackageMetadataStore {
    suspend fun get(examId: Long): ExamEntity?

    suspend fun markDownloaded(
        examId: Long,
        path: String,
        sha256: String,
        version: Int,
        downloadedAt: Long,
    )
}

class RoomPackageMetadataStore @Inject constructor(
    private val examDao: ExamDao,
) : PackageMetadataStore {
    override suspend fun get(examId: Long): ExamEntity? = examDao.getById(examId)

    override suspend fun markDownloaded(
        examId: Long,
        path: String,
        sha256: String,
        version: Int,
        downloadedAt: Long,
    ) {
        examDao.updatePackage(
            examId = examId,
            path = path,
            sha256 = sha256,
            version = version,
            downloadedAt = downloadedAt,
        )
    }
}
