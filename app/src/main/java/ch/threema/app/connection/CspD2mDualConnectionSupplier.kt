package ch.threema.app.connection

import android.os.PowerManager
import ch.threema.android.acquire
import ch.threema.app.BuildConfig
import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.ServerAddressProvider
import ch.threema.domain.protocol.Version
import ch.threema.domain.protocol.connection.BaseServerConnectionConfiguration
import ch.threema.domain.protocol.connection.BaseServerConnectionProvider
import ch.threema.domain.protocol.connection.ConnectionLock
import ch.threema.domain.protocol.connection.ConnectionLockProvider
import ch.threema.domain.protocol.connection.ServerConnection
import ch.threema.domain.protocol.connection.ServerConnectionException
import ch.threema.domain.protocol.connection.csp.CspConnectionConfiguration
import ch.threema.domain.protocol.connection.csp.DeviceCookieManager
import ch.threema.domain.protocol.connection.csp.socket.HostResolver
import ch.threema.domain.protocol.connection.csp.socket.ProxyAwareSocketFactory
import ch.threema.domain.protocol.connection.d2m.D2mConnectionConfiguration
import ch.threema.domain.protocol.connection.util.ConnectionLoggingUtil
import ch.threema.domain.stores.IdentityStore
import ch.threema.domain.taskmanager.IncomingMessageProcessor
import ch.threema.domain.taskmanager.TaskManager
import java.util.function.Supplier
import kotlin.time.Duration
import okhttp3.OkHttpClient

class WakeLockConnectionLockProvider(private val powerManager: PowerManager) : ConnectionLockProvider {
    private var nextLockNumber = 1

    override fun acquire(timeout: Duration, tag: ConnectionLockProvider.ConnectionLogTag): ConnectionLock {
        val lockNumber = nextLockNumber++
        val logger = getThreemaLogger("ConnectionLock.$tag")
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "${BuildConfig.APPLICATION_ID}:ConnectionLock.$tag",
        )

        logger.info("Acquiring lock #{} with {} timeout", lockNumber, timeout)
        wakeLock.acquire(timeout)

        return object : ConnectionLock {
            override fun release() {
                if (!wakeLock.isHeld) {
                    return
                }
                logger.info("Releasing lock #{}", lockNumber)
                try {
                    wakeLock.release()
                } catch (e: RuntimeException) {
                    logger.error("Failed to release wake lock #{}", lockNumber, e)
                }
            }

            override fun isHeld() = wakeLock.isHeld
        }
    }
}

private val logger = ConnectionLoggingUtil.getConnectionLogger("CspD2mDualConnectionSupplier")

/**
 * A connection [Supplier] that creates a new connection if the multi device activation state has
 * changed (CspConnection vs. D2mConnection). If the activation state has not changed since the last
 * call to [get], the same connection instance as in the previous call is returned.
 *
 * @param isDevBuild Set to `true` in dev builds to run validations and checks during use to help find
 *                    problems. Failed checks will throw runtime exceptions.
 */
class CspD2mDualConnectionSupplier(
    private val powerManager: PowerManager,
    private val multiDeviceManager: MultiDeviceManager,
    private val incomingMessageProcessor: IncomingMessageProcessor,
    private val taskManager: TaskManager,
    private val deviceCookieManager: DeviceCookieManager,
    private val serverAddressProvider: ServerAddressProvider,
    private val identityStore: IdentityStore,
    private val version: Version,
    private val okHttpClient: OkHttpClient,
    private val appStartupMonitor: AppStartupMonitor,
    private val isDevBuild: Boolean,
) : Supplier<ServerConnection> {
    private val cspConnectionConfiguration by lazy { createCspConnectionConfiguration() }
    private val d2mConnectionConfiguration by lazy { createD2mConnectionConfiguration() }

    private lateinit var latestConfiguration: BaseServerConnectionConfiguration
    private lateinit var latestConnection: ServerConnection

    override fun get(): ServerConnection =
        synchronized(this) {
            val configuration = if (multiDeviceManager.isMultiDeviceActive) {
                d2mConnectionConfiguration
            } else {
                cspConnectionConfiguration
            }
            if (!this::latestConfiguration.isInitialized || configuration != latestConfiguration) {
                logger.info("Create new connection")
                val connection = BaseServerConnectionProvider.createConnection(
                    configuration = configuration,
                    connectionLockProvider = WakeLockConnectionLockProvider(powerManager),
                    awaitAppReady = {
                        appStartupMonitor.awaitAll()
                    },
                )
                if (isDevBuild &&
                    this::latestConnection.isInitialized &&
                    connection::class == latestConnection::class
                ) {
                    throw ServerConnectionException("Unexpected new connection of same type")
                }
                connection.also {
                    latestConnection = it
                    latestConfiguration = configuration
                }
            } else {
                latestConnection
            }
        }

    private fun createCspConnectionConfiguration(): CspConnectionConfiguration {
        logger.info("Create csp connection configuration")
        return CspConnectionConfiguration(
            identityStore = identityStore,
            serverAddressProvider = serverAddressProvider,
            version = version,
            assertDispatcherContext = isDevBuild,
            deviceCookieManager = deviceCookieManager,
            incomingMessageProcessor = incomingMessageProcessor,
            taskManager = taskManager,
            hostResolver = HostResolver(),
            socketFactory = ProxyAwareSocketFactory::makeSocket,
        )
    }

    private fun createD2mConnectionConfiguration(): D2mConnectionConfiguration {
        logger.info("Create d2m connection configuration")
        return D2mConnectionConfiguration(
            identityStore,
            serverAddressProvider,
            version,
            isDevBuild,
            deviceCookieManager,
            incomingMessageProcessor,
            taskManager,
            multiDeviceManager.propertiesProvider,
            multiDeviceManager.socketCloseListener,
            okHttpClient,
        )
    }
}
