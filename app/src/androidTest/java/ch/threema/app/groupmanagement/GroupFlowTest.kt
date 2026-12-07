package ch.threema.app.groupmanagement

import ch.threema.KoinTestRule
import ch.threema.app.TestMultiDeviceManager
import ch.threema.app.apptaskexecutor.AppTaskExecutor
import ch.threema.app.deviceTestModule
import ch.threema.app.di.injectNonBinding
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.app.managers.ServiceManager
import ch.threema.app.services.GroupFlowDispatcher
import ch.threema.common.stateFlowOf
import ch.threema.data.IdentityProvider
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.domain.protocol.connection.ConnectionState
import ch.threema.domain.protocol.connection.ServerConnection
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.storage.factories.IncomingGroupSyncRequestLogModelFactory
import io.mockk.mockk
import org.junit.Rule
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject
import org.koin.core.module.Module

enum class SetupConfig {
    MULTI_DEVICE_ENABLED,
    MULTI_DEVICE_DISABLED,
}

enum class ReflectionExpectation(val setupConfig: SetupConfig) {
    /**
     * In case multi device is enabled and the reflection is expected to succeed.
     */
    REFLECTION_SUCCESS(SetupConfig.MULTI_DEVICE_ENABLED),

    /**
     * In case multi device is enabled and the reflection is expected to fail due to an unfulfilled
     * precondition.
     */
    REFLECTION_FAIL(SetupConfig.MULTI_DEVICE_ENABLED),

    /**
     * In case multi device is disabled and the reflection is expected to be skipped.
     */
    REFLECTION_SKIPPED(SetupConfig.MULTI_DEVICE_DISABLED),
}

abstract class GroupFlowTest : KoinComponent {
    protected val serviceManager by lazy { ServiceManager.require() }

    protected val contactModelRepository: ContactModelRepository by injectNonBinding()
    protected val groupModelRepository: GroupModelRepository by injectNonBinding()
    private val incomingGroupSyncRequestLogModelFactory: IncomingGroupSyncRequestLogModelFactory by injectNonBinding()
    private val globalEventBuses: GlobalEventBuses by inject()

    protected fun getGroupFlowDispatcher(
        setupConfig: SetupConfig,
        taskManager: TaskManager,
        connection: ServerConnection = ConnectionLoggedIn,
    ) = GroupFlowDispatcher(
        appContext = mockk(),
        contactModelRepository = contactModelRepository,
        groupModelRepository = groupModelRepository,
        contactService = serviceManager.contactService,
        groupService = serviceManager.groupService,
        groupCallManager = serviceManager.groupCallManager,
        userService = serviceManager.userService,
        contactStore = serviceManager.contactStore,
        identityStore = serviceManager.identityStore,
        identityProvider = get<IdentityProvider>(),
        forwardSecurityMessageProcessor = serviceManager.forwardSecurityMessageProcessor,
        nonceFactory = serviceManager.nonceFactory,
        preferenceService = serviceManager.preferenceService,
        synchronizedSettingsService = serviceManager.synchronizedSettingsService,
        multiDeviceManager = when (setupConfig) {
            SetupConfig.MULTI_DEVICE_ENABLED -> TestMultiDeviceManager(
                isMdDisabledOrSupportsFs = false,
                isMultiDeviceActive = true,
            )
            SetupConfig.MULTI_DEVICE_DISABLED -> TestMultiDeviceManager(
                isMdDisabledOrSupportsFs = true,
                isMultiDeviceActive = false,
            )
        },
        groupProfilePictureUploader = serviceManager.groupProfilePictureUploader,
        apiConnector = serviceManager.apiConnector,
        fileService = serviceManager.fileService,
        incomingGroupSyncRequestLogModelFactory = incomingGroupSyncRequestLogModelFactory,
        taskManager = taskManager,
        appTaskExecutor = get<AppTaskExecutor>(),
        connection = connection,
        identityBlockedSteps = serviceManager.identityBlockedSteps,
        globalEventBuses = globalEventBuses,
        blockedIdentitiesService = serviceManager.blockedIdentitiesService,
    )

    /**
     * This module is added to the koin modules so that specific dependencies can be provided.
     */
    protected open fun getInstrumentationTestModule(): Module? = null

    @get:Rule
    val koinTestRule = KoinTestRule(
        modules = listOfNotNull(
            deviceTestModule,
            getInstrumentationTestModule(),
        ),
    )

    data object ConnectionDisconnected : ServerConnection {

        override val isRunning: Boolean = false

        override val connectionState: ConnectionState = ConnectionState.DISCONNECTED

        override fun watchConnectionState() = stateFlowOf(ConnectionState.DISCONNECTED)

        override val isNewConnectionSession: Boolean = false

        override fun disableReconnect() {}

        override fun start() {}

        override fun stop() {}
    }

    data object ConnectionLoggedIn : ServerConnection {

        override val isRunning: Boolean = true

        override val connectionState: ConnectionState = ConnectionState.LOGGED_IN

        override fun watchConnectionState() = stateFlowOf(ConnectionState.DISCONNECTED)

        override val isNewConnectionSession: Boolean = true

        override fun disableReconnect() {}

        override fun start() {}

        override fun stop() {}
    }
}
