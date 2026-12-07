package ch.threema.app.voip.groupcall

import android.content.Context
import androidx.annotation.AnyThread
import androidx.annotation.WorkerThread
import androidx.core.content.ContextCompat
import ch.threema.app.di.AppNotReadyException
import ch.threema.app.di.EagerlyCreatedSessionAware
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.ContactService
import ch.threema.app.services.GroupService
import ch.threema.app.services.MessageService
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.tasks.OutgoingGroupCallStartTask
import ch.threema.app.utils.ConfigUtils
import ch.threema.app.voip.CallAudioManager
import ch.threema.app.voip.activities.GroupCallActivity
import ch.threema.app.voip.groupcall.service.GroupCallService
import ch.threema.app.voip.groupcall.service.GroupCallServiceConnection
import ch.threema.app.voip.groupcall.sfu.CallId
import ch.threema.app.voip.groupcall.sfu.GroupCallController
import ch.threema.app.voip.groupcall.sfu.HTTP_STATUS_TOKEN_INVALID
import ch.threema.app.voip.groupcall.sfu.PeekResponse
import ch.threema.app.voip.groupcall.sfu.PeekResponseBody
import ch.threema.app.voip.groupcall.sfu.SfuConnection
import ch.threema.app.voip.groupcall.sfu.SfuException
import ch.threema.base.HAS_DEV_FEATURES
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.Base64
import ch.threema.common.generateRandomBytes
import ch.threema.common.secureRandom
import ch.threema.common.toHexString
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.LocalGroupId
import ch.threema.data.datatypes.localGroupId
import ch.threema.data.models.ContactModelData
import ch.threema.data.models.GroupModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.protocol.ThreemaFeature
import ch.threema.domain.protocol.api.SfuToken
import ch.threema.domain.protocol.csp.ProtocolDefines
import ch.threema.domain.protocol.csp.messages.AbstractMessage
import ch.threema.domain.protocol.csp.messages.groupcall.GroupCallControlMessage
import ch.threema.domain.protocol.csp.messages.groupcall.GroupCallStartData
import ch.threema.domain.protocol.csp.messages.groupcall.GroupCallStartData.Companion.GCK_LENGTH
import ch.threema.domain.protocol.csp.messages.groupcall.GroupCallStartMessage
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.domain.types.IdentityString
import ch.threema.storage.factories.GroupCallModelFactory
import ch.threema.storage.models.data.status.GroupCallStatusDataModel
import ch.threema.storage.models.group.GroupModelOld
import java.lang.ref.WeakReference
import java.time.Instant
import java.util.Collections
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel.Factory.CONFLATED
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.onClosed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toSet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

private val logger = getThreemaLogger("GroupCallManagerImpl")

@WorkerThread
class GroupCallManagerImpl(
    private val appContext: Context,
    private val taskManager: TaskManager,
    private val groupCallModelFactory: GroupCallModelFactory,
    private val groupService: GroupService,
    private val contactService: ContactService,
    private val contactModelRepository: ContactModelRepository,
    private val identityProvider: IdentityProvider,
    private val preferenceService: PreferenceService,
    private val messageService: MessageService,
    private val notificationService: NotificationService,
    private val sfuConnection: SfuConnection,
) : GroupCallManager, EagerlyCreatedSessionAware {

    private var _coroutineScope: CoroutineScope? = null
    private val coroutineScope: CoroutineScope
        get() = _coroutineScope ?: throw AppNotReadyException()

    private val myIdentity by lazy { identityProvider.requireIdentityString() }

    private val groupCallStartQueue: MutableSharedFlow<GroupCallStartMessage> =
        MutableSharedFlow(
            // Reasonably high buffer capacity because messages might be dropped otherwise.
            // Normally this should only be relevant when someone was offline for some time
            // and lots of group calls have been carried out in the meantime.
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    private val generalCallObservers: MutableSet<GroupCallObserver> =
        Collections.synchronizedSet(mutableSetOf())
    private val callObservers: MutableMap<LocalGroupId, MutableSet<WeakReference<GroupCallObserver>>> =
        mutableMapOf()
    private val callRefreshTimers: MutableMap<LocalGroupId, Job> =
        Collections.synchronizedMap(mutableMapOf())

    // TODO(ANDR-1957): Unsure if this is guarded properly for use outside of the GC thread. There
    //  is synchronization but it's not used consistently.
    private val runningCalls: MutableMap<CallId, GroupCallDescription> = mutableMapOf()
    private val chosenCalls: MutableMap<LocalGroupId, GroupCallDescription> = mutableMapOf()

    private val peekFailedCounters: PeekFailedCounter = PeekFailedCounter()

    private lateinit var serviceConnection: GroupCallServiceConnection

    /*
    Since the GroupCallManager is a dependency of the MessageProcessor which will be started upon
    app start, this will trigger the group call refresh steps for all considered running calls on
    app start.
     */
    override suspend fun onSessionStarted() {
        _coroutineScope = CoroutineScope(GroupCallThreadUtil.dispatcher)
        coroutineScope.launch {
            groupCallStartQueue.collect {
                processGroupCallStart(it)
            }
        }

        serviceConnection = GroupCallServiceConnection()

        runningCalls.clear()
        runningCalls.putAll(
            groupCallModelFactory.all
                .map { it.toGroupCallDescription() }
                .associateBy { it.callId },
        )
        runningCalls.values
            .map { it.groupId }
            .forEach { triggerGroupCallRefreshSteps(it) }
    }

    override suspend fun onSessionEnded() {
        _coroutineScope?.cancel()
        _coroutineScope = null
        runningCalls.clear()
        chosenCalls.clear()
        peekFailedCounters.resetAll()
        generalCallObservers.clear()
        callObservers.clear()
        callRefreshTimers.clear()
    }

    // TODO(ANDR-1959): Test
    @WorkerThread
    override fun handleControlMessage(message: GroupCallControlMessage): Boolean {
        logger.debug("Handle control message")

        return when (message) {
            is GroupCallStartMessage -> handleGroupCallStart(message)
            else -> handleUnknownMessageType(message)
        }
    }

    @WorkerThread
    override suspend fun getAudioManager(): CallAudioManager {
        GroupCallThreadUtil.assertDispatcherThread()

        return serviceConnection.getCallAudioManager()
    }

    @AnyThread
    override fun addGroupCallObserver(group: GroupModelOld, observer: GroupCallObserver) {
        addGroupCallObserver(group.localGroupId, observer)
    }

    @AnyThread
    override fun addGroupCallObserver(group: GroupModel, observer: GroupCallObserver) {
        addGroupCallObserver(group.localGroupId, observer)
    }

    @AnyThread
    override fun addGroupCallObserver(groupId: LocalGroupId, observer: GroupCallObserver) {
        synchronized(callObservers) {
            if (groupId !in callObservers) {
                callObservers[groupId] = Collections.synchronizedSet(mutableSetOf())
            }
        }
        if (callObservers[groupId]?.add(WeakReference(observer)) == true) {
            observer.onGroupCallUpdate(chosenCalls[groupId])
        }
    }

    @AnyThread
    override fun removeGroupCallObserver(group: GroupModelOld, observer: GroupCallObserver) {
        removeGroupCallObserver(group.localGroupId, observer)
    }

    @AnyThread
    override fun removeGroupCallObserver(group: GroupModel, observer: GroupCallObserver) {
        removeGroupCallObserver(group.localGroupId, observer)
    }

    @AnyThread
    override fun removeGroupCallObserver(groupId: LocalGroupId, observer: GroupCallObserver) {
        synchronized(callObservers) {
            callObservers[groupId]?.removeIf {
                it.get()?.equals(observer) ?: false
            }
        }
    }

    override fun addGeneralGroupCallObserver(observer: GroupCallObserver) {
        generalCallObservers.add(observer)
        observer.onGroupCallUpdate(serviceConnection.getCurrentGroupCallController()?.description)
    }

    override fun removeGeneralGroupCallObserver(observer: GroupCallObserver) {
        generalCallObservers.remove(observer)
    }

    @WorkerThread
    override suspend fun joinCall(localGroupId: LocalGroupId): GroupCallController? {
        GroupCallThreadUtil.assertDispatcherThread()

        logger.debug("Try joining call for group {}", localGroupId)

        val controller = getGroupCallControllerForJoinedCall(localGroupId)
        return if (controller != null) {
            logger.info("Call already joined")
            controller
        } else {
            getChosenCall(localGroupId)?.let { groupCallDescription ->
                logger.info("Join existing call with id {}", groupCallDescription.callId)
                joinAndConfirmCall(
                    call = groupCallDescription,
                    groupId = localGroupId,
                )
            }
        }?.also { groupCallController ->
            notifyJoinedAndLeftCall(groupCallController)
        }
    }

    override suspend fun createCall(group: GroupModelOld): GroupCallController {
        GroupCallThreadUtil.assertDispatcherThread()

        return joinCall(
            localGroupId = group.localGroupId,
        ) ?: run {
            // there is no group call considered running for this group. Start it!
            createNewCall(group)
        }.also { groupController ->
            notifyJoinedAndLeftCall(groupController)
        }
    }

    private fun notifyJoinedAndLeftCall(groupCallController: GroupCallController) {
        notifyCallObservers(groupCallController.description.groupId, groupCallController.description)
        notifyGeneralCallObservers(groupCallController.description)
        coroutineScope.launch {
            try {
                groupCallController.callLeftSignal.await()
            } catch (_: Exception) {
                // noop
            }
            notifyGeneralCallObservers(null)
        }
    }

    @WorkerThread
    private suspend fun joinAndConfirmCall(
        call: GroupCallDescription,
        groupId: LocalGroupId,
    ): GroupCallController {
        logger.info("Join existing group call")
        GroupCallThreadUtil.assertDispatcherThread()

        return joinCall(call).also {
            // wait until the call is 'CONNECTED'
            it.connectedSignal.await()
            // always confirm the call when joining and not creating a call
            it.confirmCall()
            // If two participants almost simultaneously start a group call, only one group
            // call will be created. The other participant will join the chosen call while
            // aborting the creation of its own group call. This can lead to a race where
            // the group call start notification is shown even though the join process has
            // already started. For this case, we cancel the notification here.
            notificationService.cancelGroupCallNotification(groupId)
        }
    }

    @WorkerThread
    override fun abortCurrentCall() {
        logger.warn("Aborting current call")
        val controller = serviceConnection.getCurrentGroupCallController()
        if (controller != null) {
            controller.leave()
        } else {
            appContext.stopService(GroupCallService.getStopIntent(appContext))
        }
    }

    @WorkerThread
    override fun leaveCall(call: GroupCallDescription): Boolean {
        serviceConnection.getCurrentGroupCallController()?.let {
            if (it.callId == call.callId) {
                it.leave()
                return true
            }
        }
        return false
    }

    @AnyThread
    override fun isJoinedCall(call: GroupCallDescription): Boolean {
        return serviceConnection.getCurrentGroupCallController()?.callId == call.callId
    }

    @AnyThread
    override fun isJoinedCall(callId: CallId): Boolean {
        return serviceConnection.getCurrentGroupCallController()?.callId == callId
    }

    @AnyThread
    override fun hasJoinedCall(groupId: LocalGroupId): Boolean {
        return serviceConnection.getCurrentGroupCallController()?.description?.groupId == groupId
    }

    @AnyThread
    override fun hasJoinedCall(): Boolean {
        return serviceConnection.getCurrentGroupCallController()?.callId != null
    }

    @AnyThread
    override fun getCurrentChosenCall(groupModel: GroupModelOld): GroupCallDescription? {
        return getCurrentChosenCall(groupModel.localGroupId)
    }

    @AnyThread
    override fun getCurrentChosenCall(groupModel: GroupModel): GroupCallDescription? {
        return getCurrentChosenCall(groupModel.localGroupId)
    }

    @AnyThread
    override fun getCurrentChosenCall(localGroupId: LocalGroupId): GroupCallDescription? {
        return chosenCalls[localGroupId]
    }

    override fun getCurrentGroupCallController(): GroupCallController? {
        return serviceConnection.getCurrentGroupCallController()
    }

    override suspend fun getGroupCallStartData(groupModel: GroupModel): GroupCallStartData? {
        return withContext(GroupCallThreadUtil.dispatcher) {
            val groupCallDescription =
                getChosenCall(groupModel.localGroupId) ?: return@withContext null
            return@withContext try {
                GroupCallStartData(
                    ProtocolDefines.GC_PROTOCOL_VERSION.toUInt(),
                    groupCallDescription.gck,
                    groupCallDescription.sfuBaseUrl,
                )
            } catch (e: IllegalArgumentException) {
                logger.warn("Could not create call start data", e)
                null
            }
        }
    }

    override fun removeGroupCallParticipants(
        identities: Set<IdentityString>,
        groupModel: GroupModel,
    ) {
        logger.debug("Remove group call participants")

        coroutineScope.launch {
            getGroupCallControllerForJoinedCall(groupModel.localGroupId)?.let {
                // Get the current members or an empty set if no group call data is available
                // anymore.
                val members = groupModel.data?.getAllMembers(myIdentity = myIdentity) ?: emptySet()
                // Remove the given identities from the members so that those will get removed.
                it.purgeCallParticipants(members - identities)
            }
        }
    }

    override fun removeGroupCallParticipant(identity: IdentityString, groupModel: GroupModel) {
        removeGroupCallParticipants(
            identities = setOf(identity),
            groupModel = groupModel,
        )
    }

    override fun watchRunningCalls(): Flow<Map<CallId, GroupCallDescription>> = callbackFlow {
        /**
         * @return A read-only copy of the current local runningCalls map
         */
        fun getCurrentCallsOrFallback(): Map<CallId, GroupCallDescription> =
            runCatching {
                // According to the documentation of the local runningCalls map, it is not thread safe
                runningCalls.toMap()
            }.getOrElse { throwable ->
                logger.error("Failed to get current running group calls", throwable)
                emptyMap()
            }

        // Direct emit promise
        val currentCalls = getCurrentCallsOrFallback()
        trySend(currentCalls)
            .onClosed {
                // Collection already ended while determining the current group calls
                return@callbackFlow
            }

        val groupCallObserver = GroupCallObserver {
            val updatedCalls = getCurrentCallsOrFallback()
            trySend(updatedCalls)
                .onClosed { throwable ->
                    logger.error("Tried to send a new value after channel was closed", throwable)
                }
        }
        addGeneralGroupCallObserver(groupCallObserver)
        awaitClose {
            removeGeneralGroupCallObserver(groupCallObserver)
        }
    }
        .buffer(capacity = CONFLATED)

    @WorkerThread
    private suspend fun joinCall(callDescription: GroupCallDescription): GroupCallController {
        GroupCallThreadUtil.assertDispatcherThread()

        val intent = GroupCallService.getStartIntent(
            appContext,
            callDescription.sfuBaseUrl,
            callDescription.callId,
            callDescription.groupId,
        )
        logger.debug("Start Group Call Foreground Service")
        ContextCompat.startForegroundService(appContext, intent)
        appContext.bindService(intent, serviceConnection, 0)
        val controller = serviceConnection.getGroupCallController()
        logger.trace("Got controller")
        controller.description = callDescription
        attachCallDisposedHandler(controller)
        return controller
    }

    @WorkerThread
    private fun attachCallDisposedHandler(controller: GroupCallController) {
        GroupCallThreadUtil.assertDispatcherThread()

        val callId = controller.callId
        coroutineScope.launch {
            try {
                controller.callDisposedSignal.await()
                logger.info("Call has been disposed")
            } catch (e: Exception) {
                logger.error("Call ended exceptionally", e)
            }
            // Reset service connection
            serviceConnection = GroupCallServiceConnection()
            runningCalls[callId]?.let { triggerGroupCallRefreshSteps(it.groupId) }
        }
    }

    @WorkerThread
    private suspend fun leaveCall(callId: CallId) {
        GroupCallThreadUtil.assertDispatcherThread()

        serviceConnection.getCurrentGroupCallController()?.also {
            if (it.callId == callId) {
                logger.debug("Leaving call {}", callId)
                it.leave()
                it.callDisposedSignal.await()
            } else {
                logger.info("Attempt to leave call that is not joined")
            }
        } ?: run {
            logger.info("Trying to leave call, but no call is joined")
        }
    }

    @WorkerThread
    @Throws(GroupCallException::class)
    private suspend fun createNewCall(group: GroupModelOld): GroupCallController {
        GroupCallThreadUtil.assertDispatcherThread()

        val callStartData = createGroupCallStartData()
        val callId = CallId.create(group, callStartData)
        logger.info("Creating new group call with call id: {}", callId)

        val groupId = group.localGroupId
        val callDescription = GroupCallDescription(
            callStartData.protocolVersion,
            groupId,
            callStartData.sfuBaseUrl,
            callId,
            callStartData.gck,
            System.currentTimeMillis().toULong(),
        )
        val callController = joinCall(callDescription)

        logger.debug("Got controller")

        val (startedAt, participantIds) = callController.connectedSignal.await()
        callDescription.startedAt = startedAt

        // Wait some time for another chosen call.
        // This delay is actually meant to allow a butter fingered user to cancel a call again
        // if it has been started by mistake.
        // If a call in this group is started by another group member in the meantime, this call
        // will be joined immediately instead.
        @Suppress("SimplifyBooleanWithConstants")
        val waitPeriod = if (HAS_DEV_FEATURES && preferenceService.skipGroupCallCreateDelay()) {
            Duration.ZERO
        } else {
            ARTIFICIAL_GC_CREATE_WAIT_PERIOD
        }
        val chosenCall = waitForChosenCall(group, waitPeriod)

        if (chosenCall != null && chosenCall.callId != callId) {
            callController.leave()
            callController.callDisposedSignal.await()
            logger.warn("There is already another chosen call for group ${group.localGroupId}")
            return joinAndConfirmCall(chosenCall, groupId)
        }

        logger.debug("Got {} participants", participantIds.size)

        if (participantIds.isNotEmpty()) {
            logger.trace("Participants: {}", participantIds)
            callController.declineCall()
            throw GroupCallException("Invalid participants list for creation of group call (must be empty)")
        } else {
            callController.confirmCall()
        }

        scheduleGroupCallStartMessage(group, callStartData, callDescription.getStartedAtDate())
        sendCallInitAsText(callId, group, callStartData)

        addRunningCall(callDescription)
        triggerGroupCallRefreshSteps(callDescription.groupId)

        createStartedStatusMessage(
            callDescription,
            group,
            myIdentity,
            true,
            callDescription.getStartedAtDate(),
        )

        groupService.bumpLastUpdate(group)

        return callController
    }

    /**
     * Wait for at most [waitPeriod] for another chosen call in this [group].
     * If after this wait period no chosen call is available for this group, `null` will be returned.
     * If another chosen call is created for this group it is returned immediately upon creation,
     * even if the wait period has not yet expired.
     */
    private suspend fun waitForChosenCall(
        group: GroupModelOld,
        waitPeriod: Duration,
    ): GroupCallDescription? {
        val signal = CompletableDeferred<GroupCallDescription>()

        val groupCallObserver = GroupCallObserver { call ->
            if (call != null) {
                signal.complete(call)
            }
        }

        return try {
            logger.debug("Start artificial wait period before sending group call start message")
            addGroupCallObserver(group, groupCallObserver)
            withTimeout(waitPeriod) {
                signal.await().also {
                    logger.info("Another chosen call has been started for this group. Stop waiting for chosen call.")
                }
            }
        } catch (_: TimeoutCancellationException) {
            logger.debug("Artificial wait period has expired without another chosen call")
            null
        } finally {
            removeGroupCallObserver(group, groupCallObserver)
        }
    }

    /**
     * Get the {@link GroupCallController} for a joined call for a certain group.
     *
     * If there is no joined call, or the joined call does not match the given group, no controller
     * will be returned.
     *
     * @param groupId The {@link LocalGroupId} of the group of which the controller should be obtained.
     *
     * @return The {@link GroupCallController} if there is a joined call for this group, {@code null} otherwise
     */
    @WorkerThread
    private fun getGroupCallControllerForJoinedCall(groupId: LocalGroupId): GroupCallController? {
        GroupCallThreadUtil.assertDispatcherThread()

        return serviceConnection.getCurrentGroupCallController()?.let {
            if (chosenCalls[groupId]?.callId == it.callId) {
                it
            } else {
                null
            }
        }
    }

    @WorkerThread
    private fun handleGroupCallStart(message: GroupCallStartMessage): Boolean {
        val emitted = groupCallStartQueue.tryEmit(message)
        if (!emitted) {
            logger.warn(
                "Group call start message dropped (groupCreator = {}, apiGroupId = {})",
                message.groupCreator,
                message.apiGroupId,
            )
        }
        // Always mark messages as processed.
        // If there were loads of sent GroupCallStartMessages while the device was offline
        // this might lead to "dropped" messages and therefore missing group call states in the
        // chat. As this affects only older messages this should not be a problem.
        return true
    }

    @WorkerThread
    private suspend fun processGroupCallStart(message: GroupCallStartMessage) {
        GroupCallThreadUtil.assertDispatcherThread()

        val group = groupService.getByGroupMessage(message)
        if (group == null) {
            logger.warn("Could not find group for group call start message")
            return
        }
        val groupId = group.localGroupId
        logger.info("Process group call start for group {}: {}", groupId, message.data)

        if (ProtocolDefines.GC_PROTOCOL_VERSION != message.data.protocolVersion.toInt()) {
            logger.warn(
                "Invalid protocol version {} received. Abort handling of group call start",
                message.data.protocolVersion,
            )
            return
        }

        if (isInvalidSfuBaseUrl(message.data.sfuBaseUrl)) {
            logger.warn("Invalid sfu base url: {}", message.data.sfuBaseUrl)
            return
        }

        if (hasDuplicateGck(groupId, message.data.gck)) {
            logger.warn("Duplicate gck received. Abort handling of group call start")
            return
        }

        val callId = CallId.create(group, message.data)
        val call = GroupCallDescription(
            message.data.protocolVersion,
            groupId,
            message.data.sfuBaseUrl,
            callId,
            message.data.gck,
            System.currentTimeMillis().toULong(),
        )

        addRunningCall(call)

        val callerContactModelData = contactModelRepository.getByIdentity(message.fromIdentity)?.data
        if (callerContactModelData != null) {
            val isOutbox = message.fromIdentity == myIdentity
            createStartedStatusMessage(
                call,
                group,
                message.fromIdentity,
                isOutbox,
                message.timestamp,
            )
        }

        groupService.bumpLastUpdate(group)

        notifyGroupCallStart(group, callerContactModelData)
    }

    private suspend fun notifyGroupCallStart(group: GroupModelOld, callerContactModelData: ContactModelData?) {
        val groupId = group.localGroupId

        val chosenCall = runGroupCallRefreshSteps(groupId)

        if (chosenCall == null) {
            logger.info("Group call seems not to be running any more. Not showing notifications.")
            return
        }

        // Only check this _after_ running the group call refresh steps.
        // During the refresh steps the 'ended'-status will be created if the call has already been
        // ended
        if (!ConfigUtils.isGroupCallsEnabled()) {
            logger.info("Group call is running but disabled. Not showing notifications.")
            return
        }

        if (callerContactModelData == null) {
            logger.warn("Caller could not be determined. Not showing notifications.")
            return
        }

        if (isJoinedCall(chosenCall)) {
            logger.info("Call already joined. Not showing notifications.")
            return
        }

        if (callerContactModelData.identity != myIdentity) {
            logger.debug("Show group call notification")
            notificationService.showGroupCallNotification(group, callerContactModelData)
        }
    }

    /**
     * Creates a status message for a started call
     */
    private fun createStartedStatusMessage(
        callDescription: GroupCallDescription,
        group: GroupModelOld,
        callerIdentity: IdentityString,
        isOutbox: Boolean,
        startedAt: Instant,
    ) {
        messageService.createGroupCallStatus(
            GroupCallStatusDataModel.createStarted(
                callDescription.callId.toString(),
                callDescription.groupId.id,
                callerIdentity,
            ),
            groupService.createReceiver(group),
            callDescription,
            isOutbox,
            startedAt,
        )
    }

    /**
     * Makes sure that - if a call of this group is joined - the chosen call is joined.
     *
     * If the user is currently in a group call of this group which is not the chosen call the call is
     * exited and the chosen call is joined.
     *
     * @return true, if the call has been joined, false otherwise
     */
    @WorkerThread
    private suspend fun consolidateJoinedCall(
        chosenCall: GroupCallDescription,
        groupId: LocalGroupId,
    ): Boolean {
        GroupCallThreadUtil.assertDispatcherThread()

        val joinedCall = getJoinedCall()

        // TODO(ANDR-1959): This should be tested thoroughly. There could easily be timing problems
        //  because the call is left and immediately a new call is joined.
        //  There might be problems when the foreground service is already running / bound etc.
        return if (joinedCall != null &&
            isOfGroupButNotChosenCall(
                groupId,
                joinedCall,
                chosenCall.callId,
            )
        ) {
            logger.info(
                "Leave joined call because it is not the chosen call for group {}. Join the chosen call instead.",
                groupId,
            )

            val groupController = serviceConnection.getCurrentGroupCallController()

            val microphoneActive = groupController?.microphoneActive ?: true

            leaveCall(joinedCall)

            groupService.getById(groupId.id)?.let { groupModel ->
                joinCall(
                    localGroupId = groupModel.localGroupId,
                )?.let { groupCallController ->
                    groupCallController.microphoneActive = microphoneActive
                }
            }

            appContext.startActivity(
                GroupCallActivity.createJoinCallIntent(
                    appContext,
                    groupId.id,
                    microphoneActive,
                ),
            )
            true
        } else {
            false
        }
    }

    @WorkerThread
    private fun isOfGroupButNotChosenCall(
        groupId: LocalGroupId,
        callId: CallId,
        chosenCall: CallId,
    ): Boolean {
        GroupCallThreadUtil.assertDispatcherThread()

        val isOfGroup = callId in getRunningCalls(groupId).map { it.callId }
        return isOfGroup && callId != chosenCall
    }

    @WorkerThread
    private suspend fun isInvalidSfuBaseUrl(baseUrl: String): Boolean {
        GroupCallThreadUtil.assertDispatcherThread()

        return !(obtainToken()?.isAllowedBaseUrl(baseUrl) ?: false)
    }

    @WorkerThread
    private fun hasDuplicateGck(groupId: LocalGroupId, gck: ByteArray) = getRunningCalls(groupId)
        .any { it.gck.contentEquals(gck) }

    @WorkerThread
    private fun handleUnknownMessageType(message: GroupCallControlMessage): Boolean {
        val type = when (message) {
            is AbstractMessage -> "0x%x".format(message.type)
            else -> "???"
        }
        logger.info("Unknown group call control message type {}", type)
        return true
    }

    @WorkerThread
    private suspend fun createGroupCallStartData(): GroupCallStartData {
        GroupCallThreadUtil.assertDispatcherThread()

        val sfuToken = requireToken()
        return GroupCallStartData(
            ProtocolDefines.GC_PROTOCOL_VERSION.toUInt(),
            createGck(),
            sfuToken.sfuBaseUrl,
        )
    }

    @WorkerThread
    private fun createGck(): ByteArray =
        secureRandom().generateRandomBytes(GCK_LENGTH)

    /**
     * Schedule a task that creates a GroupCallStartMessage and sends it to the given group members.
     * Note that the GroupCallStartMessage is never sent to group members where the group call
     * feature mask is not set. This method assumes that the feature masks are updated and therefore
     * does not fetch the newest feature masks from the server.
     *
     * @param group     the group model where the group call message is sent to
     * @param data      the group call start data
     * @param startedAt the time when the group call has been started
     */
    @WorkerThread
    private fun scheduleGroupCallStartMessage(
        group: GroupModelOld,
        data: GroupCallStartData,
        startedAt: Instant,
    ) {
        GroupCallThreadUtil.assertDispatcherThread()

        logger.info("Schedule group call start message")
        val identities = groupService.getGroupMemberIdentities(group)
            .filter { identity ->
                contactService.getByIdentity(identity)
                    ?.let { ThreemaFeature.canGroupCalls(it.featureMask) } ?: false
            }
            .toTypedArray()
            .toSet()

        taskManager.schedule(
            OutgoingGroupCallStartTask(
                groupId = group.apiGroupId,
                creatorIdentity = group.creatorIdentity,
                recipientIdentities = identities,
                protocolVersion = data.protocolVersion,
                gck = data.gck,
                sfuBaseUrl = data.sfuBaseUrl,
                createdAt = startedAt,
            ),
        )
    }

    @WorkerThread
    private fun sendCallInitAsText(
        callId: CallId,
        group: GroupModelOld,
        callStartData: GroupCallStartData,
    ) {
        @Suppress("SimplifyBooleanWithConstants")
        if (HAS_DEV_FEATURES && preferenceService.isGroupCallSendInitEnabled()) {
            val groupJson = JSONObject()
            groupJson.put("creator", group.creatorIdentity)
            groupJson.put("id", Base64.encode(group.apiGroupId.groupId))

            val membersJson = JSONArray()
            groupService.getMembers(group)
                .forEach {
                    val member = JSONObject()
                    member.put("identity", it.identity)
                    member.put("publicKey", Base64.encode(it.publicKey))
                    membersJson.put(member)
                }

            val json = JSONObject()
            json.put("type", "group-call")
            json.put("protocolVersion", callStartData.protocolVersion.toInt())
            json.put("group", groupJson)
            json.put("members", membersJson)
            json.put("gck", Base64.encode(callStartData.gck))
            json.put("sfuBaseUrl", callStartData.sfuBaseUrl)
            val callIdText = callId.bytes.toHexString()
            val jsonText = json.toString(0)
            val callInit = Base64.encode(jsonText.encodeToByteArray())
            val message = "*CallId:*\n$callIdText\n\n*CallData:*\n$callInit"

            val receiver = groupService.createReceiver(group)
            messageService.sendText(message, receiver)
        }
    }

    private fun notifyCallObservers(groupId: LocalGroupId, call: GroupCallDescription?) {
        synchronized(callObservers) {
            callObservers[groupId]?.forEach { it.get()?.onGroupCallUpdate(call) }
        }
        notifyGeneralCallObservers(call)
    }

    private fun notifyGeneralCallObservers(call: GroupCallDescription?) {
        synchronized(generalCallObservers) {
            generalCallObservers.forEach { it.onGroupCallUpdate(call) }
        }
    }

    /**
     * Run the group call refresh steps and return the chosen call if present.
     */
    private suspend fun runGroupCallRefreshSteps(groupId: LocalGroupId): GroupCallDescription? {
        // Corresponds to the Group Call Refresh Steps 1-3 and 5
        val chosenCall = getChosenCall(groupId)

        // Step 4: reschedule group call refresh steps if there is a running call
        scheduleGroupCallRefreshSteps(groupId)

        // Step 6: abort the steps (update the UI)
        if (chosenCall == null) {
            chosenCalls.remove(groupId)
            notifyCallObservers(groupId, null)
            return null
        }

        // Step 7: display chosen-call as the currently running group call within the group
        updateChosenCallsAndNotifyCallObservers(groupId, chosenCall.callId)

        // Step 8 is handled by getting the chosen call before sending a GroupCallStart and therefore
        // this step is not part in the group call refresh steps implementation here

        // Step 9
        consolidateJoinedCall(chosenCall, groupId)

        // Step 10: return chosen-call
        return chosenCall
    }

    /**
     * Perform steps 1-3 and 5 of the group call refresh steps and return the chosen call if present.
     *
     * If no group call is considered running for this group, null is returned.
     *
     *  TODO(ANDR-1959): Tests for group call refresh steps
     */
    @WorkerThread
    private suspend fun getChosenCall(groupId: LocalGroupId): GroupCallDescription? {
        GroupCallThreadUtil.assertDispatcherThread()

        logger.debug("Get chosen call for group {}", groupId)
        logger.trace("runningCalls={}", runningCalls.values)
        return getConsideredRunningCalls(groupId)
            .toSet()
            .maxByOrNull { it.startedAt }
    }

    /**
     * Initially trigger the group call refresh steps for a group.
     *
     * The steps will be run as soon as the executor is ready.
     *
     * If needed the group call refresh steps will be re-scheduled after execution.
     */
    @WorkerThread
    private fun triggerGroupCallRefreshSteps(groupId: LocalGroupId) {
        logger.debug("Trigger group call refresh steps")
        coroutineScope.launch {
            runGroupCallRefreshSteps(groupId)?.let {
                logger.debug("Chosen call: {}", it)
                consolidateJoinedCall(it, groupId)
            }
        }
    }

    @WorkerThread
    private fun scheduleGroupCallRefreshSteps(groupId: LocalGroupId) {
        // This is executed asynchronously in order to let the previous
        // group call refresh finish before the next attempt to re-schedule is started.
        // When rescheduling, a refresh is only scheduled if the previous refresh has finished.
        coroutineScope.launch {
            val hasRunningCall = getRunningCalls(groupId).isNotEmpty()
            val hasScheduledRefresh = callRefreshTimers[groupId]?.isCompleted == false
            if (hasRunningCall && !hasScheduledRefresh) {
                logger.trace("Schedule group call refresh steps for group {}", groupId)
                synchronized(callRefreshTimers) {
                    callRefreshTimers[groupId] =
                        coroutineScope.launch {
                            delay(ProtocolDefines.GC_GROUP_CALL_REFRESH_STEPS_TIMEOUT)
                            runGroupCallRefreshSteps(groupId)
                        }
                }
            } else if (!hasRunningCall) {
                logger.trace(
                    "Group {} has no running call. Do not schedule group call refresh steps",
                    groupId,
                )
            } else {
                logger.trace("Group call refresh steps already scheduled for group {}", groupId)
            }
        }
    }

    @WorkerThread
    private fun getJoinedCall(): CallId? {
        return serviceConnection.getCurrentGroupCallController()?.callId
    }

    private fun updateChosenCallsAndNotifyCallObservers(groupId: LocalGroupId, callId: CallId) {
        val call = runningCalls[callId]
        if (call == null) {
            chosenCalls.remove(groupId)
        } else {
            chosenCalls[groupId] = call
        }
        notifyCallObservers(groupId, call)
        val groupModel = groupService.getById(groupId.id)
        if (call == null && groupModel != null) {
            messageService.createGroupCallStatus(
                GroupCallStatusDataModel.createEnded(callId.toString()),
                groupService.createReceiver(groupModel),
                call,
                false,
                Instant.now(),
            )
        }
    }

    /**
     * Get the calls that are considered running.
     *
     * For every call that is considered running the sfu is peeked, to update the current call state.
     *
     * If the call is not known to the sfu it is removed from the list of running calls for this group.
     *
     * If there are any pending refresh timers for a removed call, those are also removed.
     */
    @WorkerThread
    private fun getConsideredRunningCalls(groupId: LocalGroupId): Flow<GroupCallDescription> {
        GroupCallThreadUtil.assertDispatcherThread()

        val consideredRunningCalls = getRunningCalls(groupId)
        return peekCalls(consideredRunningCalls)
            .onEach { purgeRunningCalls(groupId, it) }
            .filter { isMatchingProtocolVersion(it.call) && (it.isJoined || it.isHttpOk) }
            .onEach { it.sfuResponse?.body?.let { r -> updateCallState(it.call.callId, r) } }
            .map { it.call }
            .also { purgeCallRefreshTimers(groupId) }
    }

    private fun isMatchingProtocolVersion(call: GroupCallDescription): Boolean {
        logger.debug(
            "Call protocol version: local={}, call={}",
            ProtocolDefines.GC_PROTOCOL_VERSION,
            call.protocolVersion,
        )
        return if (call.protocolVersion == ProtocolDefines.GC_PROTOCOL_VERSION.toUInt()) {
            true
        } else {
            logger.warn(
                "Local gc protocol version is {} but running call has version {}",
                ProtocolDefines.GC_PROTOCOL_VERSION,
                call.protocolVersion,
            )
            false
        }
    }

    @WorkerThread
    private fun purgeRunningCalls(groupId: LocalGroupId, peek: PeekResult) {
        GroupCallThreadUtil.assertDispatcherThread()

        if (!peek.isJoined && (peek.isHttpNotFound || isAbandonedCall(peek))) {
            val callId = peek.call.callId
            logger.debug("Remove call {}", callId)
            removeRunningCall(callId)
            notificationService.cancelGroupCallNotification(groupId)
            updateChosenCallsAndNotifyCallObservers(groupId, callId)
        }
    }

    @WorkerThread
    private fun isAbandonedCall(peek: PeekResult): Boolean {
        val failedCounter = if (!peek.isJoined && !peek.isHttpOk) {
            peekFailedCounters.getAndIncrementCounter(peek.call.callId)
        } else {
            peekFailedCounters.resetCounter(peek.call.callId)
        }
        return if (failedCounter >= ProtocolDefines.GC_PEEK_FAILED_ABANDON_MIN_TRIES) {
            // Note: we cannot use peek.call.getRunningSince() because we need an actual timestamp
            // not relative to the system uptime.
            val runningSince = max(System.currentTimeMillis() - peek.call.startedAt.toLong(), 0L)
            runningSince >= ProtocolDefines.GC_PEEK_FAILED_ABANDON_MIN_CALL_AGE.inWholeMilliseconds
        } else {
            false
        }
    }

    @WorkerThread
    private fun purgeCallRefreshTimers(groupId: LocalGroupId) {
        if (getRunningCalls(groupId).isEmpty()) {
            synchronized(callRefreshTimers) {
                callRefreshTimers.remove(groupId)?.cancel("purgeCallRefreshTimers")
            }
        }
    }

    @WorkerThread
    private fun peekCalls(calls: Collection<GroupCallDescription>): Flow<PeekResult> {
        GroupCallThreadUtil.assertDispatcherThread()

        logger.trace("Peek calls {}", calls.map { it.callId })
        return calls.asFlow()
            .map(this::peekCall)
            .flowOn(GroupCallThreadUtil.dispatcher)
    }

    @WorkerThread
    private suspend fun peekCall(call: GroupCallDescription): PeekResult {
        GroupCallThreadUtil.assertDispatcherThread()

        val isJoined = isJoinedCall(call)
        return try {
            PeekResult(
                call,
                peekCall(call, 1, false),
                isJoined = isJoined,
            ).also {
                logger.debug("Got peek result: {}", it.sfuResponse?.body)
            }
        } catch (e: SfuException) {
            logger.error("Could not peek call", e)
            PeekResult(
                call,
                sfuResponse = null,
                isPeekFailed = true,
                isJoined = isJoined,
            )
        }
    }

    @WorkerThread
    private suspend fun peekCall(
        call: GroupCallDescription,
        retriesOnInvalidToken: Int,
        forceTokenRefresh: Boolean,
    ): PeekResponse {
        GroupCallThreadUtil.assertDispatcherThread()

        val token = requireToken(forceTokenRefresh)
        val peekResponse = sfuConnection.peek(token, call.sfuBaseUrl, call.callId)
        return if (peekResponse.statusCode == HTTP_STATUS_TOKEN_INVALID && retriesOnInvalidToken > 0) {
            logger.info("Retry peeking with refreshed token")
            peekCall(call, retriesOnInvalidToken - 1, true)
        } else {
            peekResponse
        }
    }

    @WorkerThread
    private suspend fun obtainToken(forceTokenRefresh: Boolean = false): SfuToken? {
        return try {
            requireToken(forceTokenRefresh)
        } catch (e: SfuException) {
            logger.error("Could not obtain sfu token", e)
            null
        }
    }

    @WorkerThread
    private suspend fun requireToken(forceTokenRefresh: Boolean = false): SfuToken {
        // TODO(ANDR-2090): Use a timeout according to protocol
        return sfuConnection.obtainSfuToken(forceTokenRefresh)
    }

    /**
     * Get all calls for the specified group, that are currently considered running.
     *
     * If there are multiple calls considered running for this group only the call with the highest
     * create timestamp is included. Calls with lower timestamps are removed from known calls since those are no longer considered running.
     *
     * In principle there might be multiple calls that were created at exactly the same time. Therefore
     * a collection of calls is returned.
     */
    @WorkerThread
    private fun getRunningCalls(groupId: LocalGroupId): Set<GroupCallDescription> {
        return synchronized(runningCalls) {
            runningCalls.values
                .filter { it.groupId == groupId }
                .toSet()
        }
    }

    /**
     * Add the call to the list of considered running calls
     */
    @WorkerThread
    private fun addRunningCall(call: GroupCallDescription) {
        GroupCallThreadUtil.assertDispatcherThread()

        logger.debug("Add running call {}", call)
        synchronized(runningCalls) {
            runningCalls[call.callId] = call
            persistRunningCall(call)
        }
    }

    @WorkerThread
    private fun removeRunningCall(callId: CallId) {
        removeRunningCalls(setOf(callId))
    }

    @WorkerThread
    private fun removeRunningCalls(callIds: Set<CallId>) {
        GroupCallThreadUtil.assertDispatcherThread()

        return synchronized(runningCalls) {
            callIds.forEach { callId ->
                val removedCall = runningCalls.remove(callId).also {
                    logger.debug("call removed: {}, id={}", it != null, callId)
                }
                removedCall?.let { removePersistedRunningCall(it) }
            }
        }
    }

    @WorkerThread
    private fun persistRunningCall(call: GroupCallDescription) {
        groupCallModelFactory.createOrUpdate(call.toGroupCallModel())
    }

    @WorkerThread
    private fun removePersistedRunningCall(call: GroupCallDescription) {
        groupCallModelFactory.delete(call.toGroupCallModel())
    }

    @WorkerThread
    private fun updateCallState(callId: CallId, peekResponse: PeekResponseBody) {
        GroupCallThreadUtil.assertDispatcherThread()

        synchronized(runningCalls) {
            runningCalls[callId]?.let {
                it.maxParticipants = peekResponse.maxParticipants
                it.startedAt = peekResponse.startedAt
                it.setEncryptedCallState(peekResponse.encryptedCallState)
                logger.debug("Update call state {}", it)
            }
        }
    }

    companion object {
        private val ARTIFICIAL_GC_CREATE_WAIT_PERIOD = 2.seconds
    }
}

private data class PeekResult(
    val call: GroupCallDescription,
    val sfuResponse: PeekResponse?,
    val isJoined: Boolean = false,
    val isPeekFailed: Boolean = false,
) {
    val isHttpOk: Boolean
        get() = !isPeekFailed && sfuResponse?.isHttpOk == true

    val isHttpNotFound: Boolean
        get() = !isPeekFailed && sfuResponse?.isHttpNotFound == true
}
