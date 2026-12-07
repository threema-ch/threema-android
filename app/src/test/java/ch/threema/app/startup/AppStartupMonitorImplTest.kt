package ch.threema.app.startup

import app.cash.turbine.test
import ch.threema.app.startup.models.AppSystem
import ch.threema.app.startup.models.SystemStatus
import ch.threema.app.systemupdates.SystemUpdateState
import ch.threema.common.stateFlowOf
import ch.threema.storage.DatabaseState
import ch.threema.testhelpers.expectItem
import ch.threema.testhelpers.testDispatcherProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class AppStartupMonitorImplTest {
    @Test
    fun `not ready before onMasterKeyUnlocked is called`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())

        assertEquals(
            mapOf(
                AppSystem.REMOTE_SECRET to SystemStatus.UNKNOWN,
                AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.PENDING,
                AppSystem.SYSTEM_UPDATES to SystemStatus.UNKNOWN,
                AppSystem.DATABASE_UPDATES to SystemStatus.UNKNOWN,
            ),
            appStartupMonitor.watchSystems().first(),
        )
        assertEquals(
            setOf(
                AppSystem.UNLOCKED_MASTER_KEY,
            ),
            appStartupMonitor.watchPendingSystems().first(),
        )
        assertFalse(appStartupMonitor.isReady())
        assertFalse(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertFalse(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertFalse(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertFalse(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))
    }

    @Test
    fun `master key ready after onMasterKeyUnlocked is called, database and system updates not ready`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.INIT),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.INIT),
        )
        advanceUntilIdle()

        assertEquals(
            mapOf(
                AppSystem.REMOTE_SECRET to SystemStatus.READY,
                AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                AppSystem.SYSTEM_UPDATES to SystemStatus.PENDING,
                AppSystem.DATABASE_UPDATES to SystemStatus.PENDING,
            ),
            appStartupMonitor.watchSystems().first(),
        )
        assertEquals(
            setOf(
                AppSystem.SYSTEM_UPDATES,
                AppSystem.DATABASE_UPDATES,
            ),
            appStartupMonitor.watchPendingSystems().first(),
        )
        assertFalse(appStartupMonitor.isReady())
        assertTrue(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertTrue(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertFalse(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertFalse(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))
    }

    @Test
    fun `database and master key ready but system updates not done`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.READY),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.INIT),
        )
        advanceUntilIdle()

        assertEquals(
            mapOf(
                AppSystem.REMOTE_SECRET to SystemStatus.READY,
                AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                AppSystem.SYSTEM_UPDATES to SystemStatus.PENDING,
                AppSystem.DATABASE_UPDATES to SystemStatus.READY,
            ),
            appStartupMonitor.watchSystems().first(),
        )
        assertEquals(
            setOf(
                AppSystem.SYSTEM_UPDATES,
            ),
            appStartupMonitor.watchPendingSystems().first(),
        )
        assertFalse(appStartupMonitor.isReady())
        assertTrue(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertTrue(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertFalse(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertTrue(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))
    }

    @Test
    fun `database not ready but system updates done`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.PREPARING),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.READY),
        )
        advanceUntilIdle()

        assertEquals(
            mapOf(
                AppSystem.REMOTE_SECRET to SystemStatus.READY,
                AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                AppSystem.SYSTEM_UPDATES to SystemStatus.READY,
                AppSystem.DATABASE_UPDATES to SystemStatus.PENDING,
            ),
            appStartupMonitor.watchSystems().first(),
        )
        assertEquals(
            setOf(
                AppSystem.DATABASE_UPDATES,
            ),
            appStartupMonitor.watchPendingSystems().first(),
        )
        assertFalse(appStartupMonitor.isReady())
        assertTrue(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertTrue(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertTrue(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertFalse(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))
    }

    @Test
    fun `everything is ready`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.READY),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.READY),
        )
        advanceUntilIdle()

        assertEquals(
            mapOf(
                AppSystem.REMOTE_SECRET to SystemStatus.READY,
                AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                AppSystem.SYSTEM_UPDATES to SystemStatus.READY,
                AppSystem.DATABASE_UPDATES to SystemStatus.READY,
            ),
            appStartupMonitor.watchSystems().first(),
        )
        assertEquals(
            emptySet(),
            appStartupMonitor.watchPendingSystems().first(),
        )
        assertTrue(appStartupMonitor.isReady())
        assertTrue(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertTrue(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertTrue(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertTrue(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))
    }

    @Test
    fun `not ready after onMasterKeyLocked is called`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.READY),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.READY),
        )
        appStartupMonitor.onMasterKeyLocked()

        assertEquals(
            mapOf(
                AppSystem.REMOTE_SECRET to SystemStatus.UNKNOWN,
                AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.PENDING,
                AppSystem.SYSTEM_UPDATES to SystemStatus.UNKNOWN,
                AppSystem.DATABASE_UPDATES to SystemStatus.UNKNOWN,
            ),
            appStartupMonitor.watchSystems().first(),
        )
        assertEquals(
            setOf(
                AppSystem.UNLOCKED_MASTER_KEY,
            ),
            appStartupMonitor.watchPendingSystems().first(),
        )
        assertFalse(appStartupMonitor.isReady())
        assertFalse(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertFalse(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertFalse(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertFalse(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))
    }

    @Test
    fun `observing systems`() = runTest {
        val databaseStateFlow = MutableStateFlow(DatabaseState.INIT)
        val systemUpdateState = MutableStateFlow(SystemUpdateState.INIT)
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())

        appStartupMonitor.watchSystems().test {
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.UNKNOWN,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.PENDING,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.UNKNOWN,
                    AppSystem.DATABASE_UPDATES to SystemStatus.UNKNOWN,
                ),
            )

            launch {
                appStartupMonitor.whileFetchingRemoteSecret {
                    delay(1.seconds)
                }
            }
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.PENDING,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.PENDING,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.UNKNOWN,
                    AppSystem.DATABASE_UPDATES to SystemStatus.UNKNOWN,
                ),
            )
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.READY,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.PENDING,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.UNKNOWN,
                    AppSystem.DATABASE_UPDATES to SystemStatus.UNKNOWN,
                ),
            )

            appStartupMonitor.onMasterKeyUnlocked(
                databaseStateFlow = databaseStateFlow,
                systemUpdateStateFlow = systemUpdateState,
            )
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.READY,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.PENDING,
                    AppSystem.DATABASE_UPDATES to SystemStatus.PENDING,
                ),
            )

            databaseStateFlow.value = DatabaseState.READY
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.READY,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.PENDING,
                    AppSystem.DATABASE_UPDATES to SystemStatus.READY,
                ),
            )

            systemUpdateState.value = SystemUpdateState.READY
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.READY,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.READY,
                    AppSystem.DATABASE_UPDATES to SystemStatus.READY,
                ),
            )

            appStartupMonitor.onMasterKeyLocked()
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.UNKNOWN,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.PENDING,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.UNKNOWN,
                    AppSystem.DATABASE_UPDATES to SystemStatus.UNKNOWN,
                ),
            )

            val databaseStateFlow2 = MutableStateFlow(DatabaseState.PREPARING)
            val systemUpdateState2 = MutableStateFlow(SystemUpdateState.READY)
            appStartupMonitor.onMasterKeyUnlocked(
                databaseStateFlow = databaseStateFlow2,
                systemUpdateStateFlow = systemUpdateState2,
            )
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.READY,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.READY,
                    AppSystem.DATABASE_UPDATES to SystemStatus.PENDING,
                ),
            )

            databaseStateFlow2.value = DatabaseState.READY
            expectItem(
                mapOf(
                    AppSystem.REMOTE_SECRET to SystemStatus.READY,
                    AppSystem.UNLOCKED_MASTER_KEY to SystemStatus.READY,
                    AppSystem.SYSTEM_UPDATES to SystemStatus.READY,
                    AppSystem.DATABASE_UPDATES to SystemStatus.READY,
                ),
            )
        }
    }

    @Test
    fun `repeat when ready`() = runTest {
        val databaseStateFlow = MutableStateFlow(DatabaseState.INIT)
        val systemUpdateState = MutableStateFlow(SystemUpdateState.INIT)
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        var startCounter = 0
        var cancelCounter = 0
        val backgroundJob = launch {
            appStartupMonitor.repeatWhenReady {
                startCounter++
                try {
                    awaitCancellation()
                } finally {
                    cancelCounter++
                }
            }
        }

        // Initially the app is not ready, so nothing runs
        assertEquals(0, startCounter)
        assertEquals(0, cancelCounter)

        // The master key is unlocked but the database and system updates are not ready, so nothing runs
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = databaseStateFlow,
            systemUpdateStateFlow = systemUpdateState,
        )
        advanceUntilIdle()
        assertEquals(0, startCounter)
        assertEquals(0, cancelCounter)

        // The database is ready, but the system updates are not, so nothing runs
        databaseStateFlow.value = DatabaseState.READY
        advanceUntilIdle()
        assertEquals(0, startCounter)
        assertEquals(0, cancelCounter)

        // Everything is ready now, so the block runs
        systemUpdateState.value = SystemUpdateState.READY
        advanceUntilIdle()
        assertEquals(1, startCounter)
        assertEquals(0, cancelCounter)

        // The master key is locked again, the app is no longer ready, so the block is canceled
        appStartupMonitor.onMasterKeyLocked()
        advanceUntilIdle()
        assertEquals(1, startCounter)
        assertEquals(1, cancelCounter)

        // Some of the systems' state changes, but the app is not ready yet, so nothing runs
        val databaseStateFlow2 = MutableStateFlow(DatabaseState.PREPARING)
        val systemUpdateState2 = MutableStateFlow(SystemUpdateState.READY)
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = databaseStateFlow2,
            systemUpdateStateFlow = systemUpdateState2,
        )
        advanceUntilIdle()
        assertEquals(1, startCounter)
        assertEquals(1, cancelCounter)

        // The app is ready again, so the block runs
        databaseStateFlow2.value = DatabaseState.READY
        advanceUntilIdle()
        assertEquals(2, startCounter)
        assertEquals(1, cancelCounter)

        // The master key is locked again, the app is no longer ready, so the block is canceled
        appStartupMonitor.onMasterKeyLocked()
        advanceUntilIdle()
        assertEquals(2, startCounter)
        assertEquals(2, cancelCounter)

        // An error occurs, so even though all systems are ready, nothing runs
        appStartupMonitor.reportAppStartupError(AppStartupError.Unexpected("test"))
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.READY),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.READY),
        )
        advanceUntilIdle()
        assertEquals(2, startCounter)
        assertEquals(2, cancelCounter)

        backgroundJob.cancel()
    }

    @Test
    fun `observing pending systems`() = runTest {
        val databaseStateFlow = MutableStateFlow(DatabaseState.INIT)
        val systemUpdateState = MutableStateFlow(SystemUpdateState.INIT)
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())

        appStartupMonitor.watchPendingSystems().test {
            expectItem(
                setOf(
                    AppSystem.UNLOCKED_MASTER_KEY,
                ),
            )

            launch {
                appStartupMonitor.whileFetchingRemoteSecret {
                    delay(1.seconds)
                }
            }
            expectItem(
                setOf(
                    AppSystem.REMOTE_SECRET,
                    AppSystem.UNLOCKED_MASTER_KEY,
                ),
            )
            expectItem(
                setOf(
                    AppSystem.UNLOCKED_MASTER_KEY,
                ),
            )

            appStartupMonitor.onMasterKeyUnlocked(
                databaseStateFlow = databaseStateFlow,
                systemUpdateStateFlow = systemUpdateState,
            )
            expectItem(
                setOf(
                    AppSystem.SYSTEM_UPDATES,
                    AppSystem.DATABASE_UPDATES,
                ),
            )

            databaseStateFlow.value = DatabaseState.READY
            expectItem(
                setOf(
                    AppSystem.SYSTEM_UPDATES,
                ),
            )

            systemUpdateState.value = SystemUpdateState.READY
            expectItem(
                emptySet(),
            )

            appStartupMonitor.onMasterKeyLocked()
            expectItem(
                setOf(
                    AppSystem.UNLOCKED_MASTER_KEY,
                ),
            )

            val databaseStateFlow2 = MutableStateFlow(DatabaseState.PREPARING)
            val systemUpdateState2 = MutableStateFlow(SystemUpdateState.READY)
            appStartupMonitor.onMasterKeyUnlocked(
                databaseStateFlow = databaseStateFlow2,
                systemUpdateStateFlow = systemUpdateState2,
            )
            expectItem(
                setOf(
                    AppSystem.DATABASE_UPDATES,
                ),
            )

            databaseStateFlow2.value = DatabaseState.READY
            expectItem(
                emptySet(),
            )
        }
    }

    @Test
    fun `error reporting`() = runTest {
        val appStartupMonitor = AppStartupMonitorImpl(testDispatcherProvider())
        appStartupMonitor.onMasterKeyUnlocked(
            databaseStateFlow = stateFlowOf(DatabaseState.READY),
            systemUpdateStateFlow = stateFlowOf(SystemUpdateState.READY),
        )
        assertFalse(appStartupMonitor.hasErrors())

        appStartupMonitor.reportUnexpectedAppStartupError("TEST1")
        appStartupMonitor.reportAppStartupError(AppStartupError.FailedToFetchRemoteSecret)
        appStartupMonitor.reportUnexpectedAppStartupError("TEST2")

        assertTrue(appStartupMonitor.hasErrors())
        assertEquals(
            setOf(
                AppStartupError.Unexpected("TEST1"),
                AppStartupError.FailedToFetchRemoteSecret,
                AppStartupError.Unexpected("TEST2"),
            ),
            appStartupMonitor.watchErrors().first(),
        )
        assertFalse(appStartupMonitor.isReady())
        assertFalse(appStartupMonitor.isReady(AppSystem.REMOTE_SECRET))
        assertFalse(appStartupMonitor.isReady(AppSystem.UNLOCKED_MASTER_KEY))
        assertFalse(appStartupMonitor.isReady(AppSystem.SYSTEM_UPDATES))
        assertFalse(appStartupMonitor.isReady(AppSystem.DATABASE_UPDATES))

        appStartupMonitor.clearTemporaryStartupErrors()
        assertEquals(
            setOf(
                AppStartupError.Unexpected("TEST1"),
                AppStartupError.Unexpected("TEST2"),
            ),
            appStartupMonitor.watchErrors().first(),
        )
    }
}
