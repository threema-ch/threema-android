package ch.threema.app.tasks

import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.connection.data.DeviceId
import ch.threema.domain.protocol.connection.data.InboundD2mMessage.DevicesInfo
import ch.threema.domain.protocol.connection.data.OutboundD2mMessage
import ch.threema.domain.protocol.multidevice.MultiDeviceProperties
import ch.threema.domain.taskmanager.ActiveTask
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.taskmanager.MessageFilterInstruction
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("GetLinkedDevicesTask")

/**
 *  Sends `GetDevicesInfo` to mediator and waits **indefinitely** for a response message of type `DevicesInfo`.
 *
 *  Filters out the own device from results.
 */
class GetLinkedDevicesTask : ActiveTask<GetLinkedDevicesTask.LinkedDevicesResult>, KoinComponent {
    private val multiDeviceManager: MultiDeviceManager by inject()

    override val type: String = "GetLinkedDevicesTask"

    override suspend fun invoke(handle: ActiveTaskCodec): LinkedDevicesResult {
        if (!multiDeviceManager.isMultiDeviceActive) {
            logger.warn("Aborting task because MD is not active anymore")
            return LinkedDevicesResult.Failure(IllegalStateException("MD is not active anymore"))
        }

        handle.write(OutboundD2mMessage.GetDevicesInfo())

        val devicesInfo: DevicesInfo = handle.read { inboundMessage ->
            when (inboundMessage) {
                is DevicesInfo -> MessageFilterInstruction.ACCEPT
                else -> MessageFilterInstruction.BYPASS_OR_BACKLOG
            }
        } as DevicesInfo

        val mdProperties: MultiDeviceProperties = try {
            multiDeviceManager.propertiesProvider.get()
        } catch (npe: NullPointerException) {
            return LinkedDevicesResult.Failure(npe)
        }

        return LinkedDevicesResult.Success(
            devicesInfo.augmentedDeviceInfo.filterKeys { deviceId -> deviceId != mdProperties.mediatorDeviceId },
        )
    }

    /**
     * The result of getting the linked devices. Note that we primarily use this custom result due to a bug in mockk that can't properly handle
     * [kotlin.Result] types in coroutine verifications.
     */
    sealed interface LinkedDevicesResult {
        /**
         * Get the result in case it is successful, otherwise throws the failure.
         */
        fun getOrThrow(): Map<DeviceId, DevicesInfo.AugmentedDeviceInfo>

        /**
         * Get as a kotlin result.
         */
        fun toResult(): Result<Map<DeviceId, DevicesInfo.AugmentedDeviceInfo>>

        class Success(val linkedDevices: Map<DeviceId, DevicesInfo.AugmentedDeviceInfo>) : LinkedDevicesResult {
            override fun getOrThrow(): Map<DeviceId, DevicesInfo.AugmentedDeviceInfo> = linkedDevices
            override fun toResult() = Result.success(linkedDevices)
        }
        class Failure(val throwable: Throwable) : LinkedDevicesResult {
            override fun getOrThrow() = throw throwable
            override fun toResult() = Result.failure<Map<DeviceId, DevicesInfo.AugmentedDeviceInfo>>(throwable)
        }
    }
}
