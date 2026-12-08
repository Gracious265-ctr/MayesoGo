package com.mayesogo.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mayesogo.app.data.local.dao.ExamDao
import com.mayesogo.app.data.local.dao.SessionDao
import com.mayesogo.app.data.local.entity.ExamEntity
import com.mayesogo.app.data.local.entity.SessionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExamDaoTest {
    private lateinit var database: MayesoGoDatabase
    private lateinit var examDao: ExamDao
    private lateinit var sessionDao: SessionDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context,
            MayesoGoDatabase::class.java,
        ).allowMainThreadQueries().build()
        examDao = database.examDao()
        sessionDao = database.sessionDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun refreshKeepsTheDownloadedPackage() = runBlocking {
        examDao.upsert(
            exam(
                id = 1,
                title = "Old title",
                startAt = 1_000,
                packagePath = "/files/exams/1.mgp",
                packageSha256 = "sha-1",
                packageVersion = 3,
                downloadedAt = 2_000,
                serverPackageVersion = 3,
            )
        )

        examDao.upsertFetched(
            listOf(
                exam(
                    id = 1,
                    title = "New title",
                    startAt = 5_000,
                    serverPackageVersion = 4,
                )
            )
        )

        val stored = examDao.getById(1)
        assertNotNull(stored)
        assertEquals("New title", stored!!.title)
        assertEquals(5_000L, stored.startAt)
        assertEquals(4, stored.serverPackageVersion)
        // The package on disk is still the verified version 3.
        assertEquals(3, stored.packageVersion)
        assertEquals("/files/exams/1.mgp", stored.packagePath)
        assertEquals("sha-1", stored.packageSha256)
        assertEquals(2_000L, stored.downloadedAt)
    }

    @Test
    fun refreshInsertsNewExamsWithoutAPackage() = runBlocking {
        examDao.upsertFetched(listOf(exam(id = 7, startAt = 1_000)))

        val stored = examDao.getById(7)!!
        assertNull(stored.packagePath)
        assertEquals(0, stored.packageVersion)
        assertEquals(false, stored.isDownloaded)
    }

    @Test
    fun pruningDropsExamsTheServerNoLongerLists() = runBlocking {
        examDao.upsertAll(
            listOf(
                exam(id = 1, startAt = 1_000),
                exam(id = 2, startAt = 2_000),
            )
        )

        examDao.pruneMissing(keepIds = listOf(2))

        assertNull(examDao.getById(1))
        assertNotNull(examDao.getById(2))
    }

    @Test
    fun pruningKeepsExamsThatHaveALocalSession() = runBlocking {
        examDao.upsertAll(
            listOf(
                exam(id = 1, startAt = 1_000),
                exam(id = 2, startAt = 2_000),
            )
        )
        sessionDao.upsert(session(examId = 1))

        examDao.pruneMissing(keepIds = emptyList())

        assertNotNull(
            "An exam with a session must stay readable offline",
            examDao.getById(1),
        )
        assertNull(examDao.getById(2))
    }

    @Test
    fun updatePackageStoresTheVerifiedFileOnly() = runBlocking {
        examDao.upsert(exam(id = 1, startAt = 1_000, serverPackageVersion = 2))

        examDao.updatePackage(
            examId = 1,
            path = "/files/exams/1-v2.mgp",
            sha256 = "abc123",
            version = 2,
            downloadedAt = 9_000,
        )

        val stored = examDao.getById(1)!!
        assertEquals("/files/exams/1-v2.mgp", stored.packagePath)
        assertEquals("abc123", stored.packageSha256)
        assertEquals(2, stored.packageVersion)
        assertEquals(9_000L, stored.downloadedAt)
        assertTrue(stored.isDownloaded)
        assertEquals("Exam 1", stored.title)
        assertEquals(1_000L, stored.startAt)
    }

    @Test
    fun observeAllReturnsExamsInStartOrder() = runBlocking {
        examDao.upsertAll(
            listOf(
                exam(id = 2, startAt = 2_000),
                exam(id = 1, startAt = 1_000),
                exam(id = 3, startAt = 3_000),
            )
        )

        val ordered = examDao.observeAll().first().map { it.id }

        assertEquals(listOf(1L, 2L, 3L), ordered)
    }

    private fun exam(
        id: Long,
        title: String = "Exam $id",
        startAt: Long,
        packagePath: String? = null,
        packageSha256: String? = null,
        packageVersion: Int = 0,
        downloadedAt: Long? = null,
        serverPackageVersion: Int = 0,
    ) = ExamEntity(
        id = id,
        title = title,
        courseCode = "CS$id",
        courseTitle = "Course $id",
        startAt = startAt,
        endAt = startAt + 3_600_000,
        durationMinutes = 60,
        graceMinutes = 10,
        packagePath = packagePath,
        packageSha256 = packageSha256,
        packageVersion = packageVersion,
        serverPackageVersion = serverPackageVersion,
        downloadedAt = downloadedAt,
    )

    private fun session(examId: Long) = SessionEntity(
        id = "session-$examId",
        examId = examId,
        deviceId = "device-1",
        seed = 42,
        packageVersion = 1,
        startedAt = 1_000,
        deadlineAt = 4_600,
        elapsedRealtimeAnchor = 500,
        bootCount = 3,
    )
}
