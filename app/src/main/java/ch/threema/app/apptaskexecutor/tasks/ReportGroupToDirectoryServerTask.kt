package ch.threema.app.apptaskexecutor.tasks

import ch.threema.app.spamreporting.SpamReportingApiClient
import ch.threema.app.startup.awaitAppReady
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.exponentialBackOff
import ch.threema.common.runWithRetry
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.domain.models.GroupId
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ReportGroupToDirectoryServerTask")

/**
 * Report the given group to the directory server.
 *
 * Pass all used group- and creator-values directly into this task, as the group might have already been deleted when this task runs.
 */
class ReportGroupToDirectoryServerTask(
    private val groupIdentity: GroupIdentity,
    private val groupId: GroupId,
    private val groupCreatorNickname: String?,
    private val groupMemberCount: Int,
) : PersistableAppTask, KoinComponent {

    private val identityProvider: IdentityProvider by inject()
    private val spamReportingApiClient: SpamReportingApiClient by inject()

    override suspend fun run() {
        awaitAppReady()
        val userIdentity = identityProvider.requireIdentityString()
        if (userIdentity == groupIdentity.creatorIdentity) {
            logger.error("Cannot report a group created by the user")
            return
        }

        try {
            runWithRetry(
                action = {
                    when (reportToDirectory()) {
                        SpamReportingApiClient.Result.SUCCESS -> {
                            logger.info("Reported group {} to directory server", groupIdentity)
                        }
                        SpamReportingApiClient.Result.PERMANENT_FAILURE -> throw PermanentException()
                        SpamReportingApiClient.Result.TEMPORARY_FAILURE -> throw TemporaryException()
                    }
                },
                maxAttempts = MAX_ATTEMPTS,
                onException = { e, _ ->
                    if (e !is TemporaryException) {
                        throw e
                    }
                },
                getRetryDelay = { attempt ->
                    exponentialBackOff(
                        base = 30.seconds,
                        factor = 2.0,
                        exponent = attempt - 1,
                    )
                },
            )
        } catch (_: PermanentException) {
            logger.error("Reporting group {} failed with a permanent failure", groupIdentity)
        } catch (_: TemporaryException) {
            logger.error("Giving up on reporting group {} to directory after {} tries.", groupIdentity, MAX_ATTEMPTS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error("Reporting group {} failed unexpectedly", groupIdentity, e)
        }
    }

    private class PermanentException : RuntimeException()

    private class TemporaryException : RuntimeException()

    private suspend fun reportToDirectory(): SpamReportingApiClient.Result =
        spamReportingApiClient.reportSpamGroup(
            groupId = groupId,
            groupCreatorIdentity = groupIdentity.creatorIdentity,
            groupCreatorNickname = groupCreatorNickname,
            groupMemberCount = groupMemberCount,
        )

    override fun serialize(): AppTaskData =
        ReportGroupToDirectoryServerTaskData(
            groupIdentity = groupIdentity,
            groupIdHexString = groupId.toString(),
            groupCreatorNickname = groupCreatorNickname,
            groupMemberCount = groupMemberCount,
        )

    @Serializable
    private data class ReportGroupToDirectoryServerTaskData(
        private val groupIdentity: GroupIdentity,
        private val groupIdHexString: String,
        private val groupCreatorNickname: String?,
        private val groupMemberCount: Int,
    ) : AppTaskData {

        override fun createTask() =
            ReportGroupToDirectoryServerTask(
                groupIdentity = groupIdentity,
                groupId = GroupId(groupIdHexString),
                groupCreatorNickname = groupCreatorNickname,
                groupMemberCount = groupMemberCount,
            )
    }

    companion object {
        private const val MAX_ATTEMPTS = 6
    }
}
