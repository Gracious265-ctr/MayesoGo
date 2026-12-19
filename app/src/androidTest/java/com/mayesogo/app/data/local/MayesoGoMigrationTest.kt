package com.mayesogo.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MayesoGoMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MayesoGoDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migration1To2KeepsExistingRowsAndAddsExamScreenDefaults() {
        helper.createDatabase(DATABASE_NAME, 1).apply {
            execSQL(
                """
                INSERT INTO exams (
                    id, title, courseCode, courseTitle, startAt, endAt,
                    durationMinutes, graceMinutes, instructions, locationMode,
                    venueLat, venueLng, radiusM, wifiName, packagePath,
                    packageSha256, packageVersion, serverPackageVersion,
                    downloadedAt, lastFetchedAt
                ) VALUES (
                    1, 'Demo', 'BIO101', 'Biology', 1000, 2000,
                    60, 5, '', 'NONE',
                    NULL, NULL, NULL, '', NULL,
                    NULL, 1, 1,
                    NULL, 1000
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO sessions (
                    id, examId, deviceId, seed, appVersion, packageVersion,
                    startedAt, submittedAt, deadlineAt, elapsedRealtimeAnchor,
                    bootCount, extraMinutes, status, syncStatus, syncError,
                    startLat, startLng, startAccuracyM, startIsMock, late,
                    timeAnomaly, syncedAt
                ) VALUES (
                    'session-1', 1, 'device-1', 42, '1.0', 1,
                    1000, NULL, 4600, 500,
                    3, 0, 'IN_PROGRESS', 'PENDING', NULL,
                    NULL, NULL, NULL, 0, 0,
                    0, NULL
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO answers (
                    sessionId, questionId, selection, text, answeredAt, revision
                ) VALUES (
                    'session-1', 7, '[21]', '', 1100, 2
                )
                """.trimIndent()
            )
            close()
        }

        val database = helper.runMigrationsAndValidate(
            DATABASE_NAME,
            2,
            true,
            MayesoGoDatabase.MIGRATION_1_2,
        )

        database.query(
            "SELECT randomize, currentQuestionId FROM sessions WHERE id = 'session-1'"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
            assertTrue(cursor.isNull(1))
        }
        database.query(
            """
            SELECT selection, revision, flagged FROM answers
            WHERE sessionId = 'session-1' AND questionId = 7
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("[21]", cursor.getString(0))
            assertEquals(2, cursor.getInt(1))
            assertEquals(0, cursor.getInt(2))
        }
        database.close()
    }

    @Test
    fun migration2To3AddsTheResultsCacheAndKeepsSessions() {
        helper.createDatabase(DATABASE_NAME, 2).apply {
            execSQL(
                """
                INSERT INTO exams (
                    id, title, courseCode, courseTitle, startAt, endAt,
                    durationMinutes, graceMinutes, instructions, locationMode,
                    venueLat, venueLng, radiusM, wifiName, packagePath,
                    packageSha256, packageVersion, serverPackageVersion,
                    downloadedAt, lastFetchedAt
                ) VALUES (
                    1, 'Demo', 'BIO101', 'Biology', 1000, 2000,
                    60, 5, '', 'NONE',
                    NULL, NULL, NULL, '', NULL,
                    NULL, 1, 1,
                    NULL, 1000
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO sessions (
                    id, examId, deviceId, seed, randomize, appVersion,
                    packageVersion, startedAt, submittedAt, deadlineAt,
                    elapsedRealtimeAnchor, bootCount, extraMinutes, status,
                    syncStatus, syncError, currentQuestionId, startLat,
                    startLng, startAccuracyM, startIsMock, late, timeAnomaly,
                    syncedAt
                ) VALUES (
                    'session-2', 1, 'device-1', 42, 1, '1.0',
                    1, 1000, NULL, 4600,
                    500, 3, 0, 'IN_PROGRESS',
                    'PENDING', NULL, NULL, NULL,
                    NULL, NULL, 0, 0, 0,
                    NULL
                )
                """.trimIndent()
            )
            close()
        }

        val database = helper.runMigrationsAndValidate(
            DATABASE_NAME,
            3,
            true,
            MayesoGoDatabase.MIGRATION_2_3,
        )

        database.query("SELECT COUNT(*) FROM sessions WHERE id = 'session-2'")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
        database.execSQL(
            """
            INSERT INTO results (
                id, examId, examTitle, courseCode, courseTitle,
                score, total, releasedAt, fetchedAt
            ) VALUES (
                1, 1, 'Demo', 'BIO101', 'Biology',
                '18.00', '20.00', 5000, 6000
            )
            """.trimIndent()
        )
        database.query("SELECT score, total FROM results WHERE id = 1")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("18.00", cursor.getString(0))
                assertEquals("20.00", cursor.getString(1))
            }
        database.close()
    }

    private companion object {
        const val DATABASE_NAME = "migration-test"
    }
}
