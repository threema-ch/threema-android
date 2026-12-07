package ch.threema.app.di

import android.content.Context
import ch.threema.app.GlobalAppState
import ch.threema.app.GlobalListeners
import ch.threema.app.activities.CloseAppActivity
import ch.threema.app.androidcontactsync.AndroidContactChangeMonitor
import ch.threema.app.multidevice.MultiDeviceManagerImpl
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.push.PushService
import ch.threema.app.services.UserService
import ch.threema.app.startup.AppStartupMonitorImpl
import ch.threema.app.systemupdates.SystemUpdateState
import ch.threema.app.utils.PushUtil
import ch.threema.app.utils.ShortcutUtil
import ch.threema.app.voip.groupcall.GroupCallManager
import ch.threema.app.voip.services.VoipStateService
import ch.threema.app.voip.util.VoipUtil
import ch.threema.app.webclient.manager.WebClientServiceManager
import ch.threema.app.webclient.services.instance.DisconnectContext
import ch.threema.app.workers.ShareTargetUpdateWorker
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.domain.protocol.connection.ConnectionState
import ch.threema.domain.protocol.connection.ConvertibleServerConnection
import ch.threema.domain.protocol.connection.ServerConnection
import ch.threema.domain.protocol.csp.fs.ForwardSecurityMessageProcessor
import ch.threema.storage.DHSessionStoreProviderImpl
import ch.threema.storage.DatabaseProviderImpl
import ch.threema.storage.DatabaseState
import java.time.Instant
import kotlin.system.exitProcess
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

private val logger = getThreemaLogger("MasterKeyLockStateChangeHandler")

// TODO(ANDR-4729): The logic in this class should be split up into monitors or similar constructs
class MasterKeyLockStateChangeHandler(
    private val appContext: Context,
    private val dispatcherProvider: DispatcherProvider,
    private val appStartupMonitorImpl: AppStartupMonitorImpl,
    private val serviceManagerProviderImpl: ServiceManagerProviderImpl,
    private val preferenceService: PreferenceService,
    private val databaseProviderImpl: DatabaseProviderImpl,
    private val dhSessionStoreProvider: DHSessionStoreProviderImpl,
    private val shareTargetUpdateWorkerScheduler: ShareTargetUpdateWorker.Scheduler,
    private val globalAppState: GlobalAppState,
    private val androidContactChangeMonitor: AndroidContactChangeMonitor,
    private val multiDeviceManagerImpl: MultiDeviceManagerImpl,
    private val userService: UserService,
    private val forwardSecurityMessageProcessor: ForwardSecurityMessageProcessor,
    private val groupCallManager: GroupCallManager,
    private val serverConnection: ServerConnection,
    private val voipStateService: VoipStateService,
    private val webClientServiceManager: WebClientServiceManager,
) : KoinComponent {

    private val coroutineScope = CoroutineScope(dispatcherProvider.worker)

    @Volatile
    private var globalListeners: GlobalListeners? = null

    @Volatile
    private var observeConnectionStateJob: Job? = null

    suspend fun onMasterKeyUnlocked(
        databaseState: StateFlow<DatabaseState>,
        systemUpdateState: StateFlow<SystemUpdateState>,
    ) {
        withContext(dispatcherProvider.worker) {
            SessionDependencyRegistry.onSessionStarted()
        }

        appStartupMonitorImpl.onMasterKeyUnlocked(databaseState, systemUpdateState)
        serviceManagerProviderImpl.onSessionStarted()

        multiDeviceManagerImpl.setReconnectHandle(get<ConvertibleServerConnection>())

        // TODO(ANDR-2519): Remove when md allows fs
        userService.setForwardSecurityEnabled(multiDeviceManagerImpl.isMdDisabledOrSupportsFs)

        dhSessionStoreProvider.dhSessionStore.setDHSessionStoreErrorHandler { peerIdentity, sessionId, handle ->
            forwardSecurityMessageProcessor.onInvalidDHSessionState(peerIdentity, sessionId, handle)
        }
        // TODO(ANDR-2519): Remove when md allows fs
        forwardSecurityMessageProcessor.setForwardSecurityEnabled(multiDeviceManagerImpl.isMdDisabledOrSupportsFs)

        globalListeners = GlobalListeners(appContext, androidContactChangeMonitor).apply {
            setUp()
        }

        // TODO(ANDR-4683): This needs to be turned into a proper monitor
        observeConnectionStateJob = coroutineScope.launch {
            serverConnection.watchConnectionState().collect { connectionState ->
                logger.info("ServerConnection state changed: {}", connectionState)
                if (connectionState == ConnectionState.LOGGED_IN) {
                    globalAppState.lastLoggedIn = Instant.now()

                    if (PushService.servicesInstalled(appContext) && PushUtil.isPushEnabled(appContext)) {
                        if (PushUtil.pushTokenNeedsRefresh(appContext)) {
                            PushUtil.enqueuePushTokenUpdate(appContext, false, false)
                        } else {
                            logger.debug("Push token is still fresh. No update needed")
                        }
                    }
                }
            }
        }
    }

    suspend fun onMasterKeyLocked() = coroutineScope {
        logger.info("Master key locked")
        observeConnectionStateJob?.cancel()
        observeConnectionStateJob = null

        serviceManagerProviderImpl.onSessionEnded()
        appStartupMonitorImpl.onMasterKeyLocked()

        cleanUp()

        globalListeners?.tearDown()
        globalListeners = null

        CloseAppActivity.closeApp(appContext)
    }

    private suspend fun cleanUp() {
        try {
            withTimeout(SESSION_CLEANUP_TIME_LIMIT) {
                stopOngoingCalls()
                stopConnection()
                deleteShareTargetShortcuts()
                stopWebClientSession()
                closeDatabases()

                withContext(dispatcherProvider.worker) {
                    SessionDependencyRegistry.onSessionEnded()
                }
            }
        } catch (e: TimeoutCancellationException) {
            logger.error("Failed to clean up the session within {}", SESSION_CLEANUP_TIME_LIMIT, e)
            exitProcess(1)
        }

        delay(SESSION_CLEANUP_GRACE_PERIOD)
    }

    private fun stopOngoingCalls() {
        if (!voipStateService.callState.isIdle) {
            VoipUtil.sendOneToOneCallHangupCommand(appContext)
        }
        groupCallManager.abortCurrentCall()
    }

    private suspend fun stopConnection() = withContext(dispatcherProvider.io) {
        serverConnection.takeIf { it.isRunning }?.let { connection ->
            try {
                connection.stop()
            } catch (e: InterruptedException) {
                logger.error("Interrupted while stopping connection", e)
            }
        }
    }

    private fun deleteShareTargetShortcuts() {
        if (preferenceService.isDirectShare()) {
            shareTargetUpdateWorkerScheduler.cancelPeriodicUpdate()
            ShortcutUtil.deleteAllShareTargetShortcuts(preferenceService)
        }
    }

    private fun stopWebClientSession() {
        webClientServiceManager.webClientSessionService.stopAll(
            DisconnectContext.byUs(DisconnectContext.REASON_SESSION_STOPPED),
        )
    }

    private fun closeDatabases() {
        databaseProviderImpl.close()
        dhSessionStoreProvider.close()
    }

    companion object {
        /**
         * When the master key is locked, we need to clean up various services, caches, etc. This must complete quickly. If it doesn't,
         * we'd rather stop the app entirely than to linger here and wait for the full cleanup, to ensure that potentially sensitive user data
         * is cleared from memory.
         */
        private val SESSION_CLEANUP_TIME_LIMIT = 10.seconds

        /**
         * We grant a short grace period for services to shut down properly before the session is ended,
         * to reduce the risk of crashes.
         */
        private val SESSION_CLEANUP_GRACE_PERIOD = 400.milliseconds
    }
}
