package ch.threema.app.spamreporting

import androidx.annotation.WorkerThread
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.buildNew
import ch.threema.common.buildRequest
import ch.threema.common.decodeJson
import ch.threema.common.executeAsync
import ch.threema.common.postJson
import ch.threema.common.takeUnlessBlank
import ch.threema.data.IdentityProvider
import ch.threema.domain.models.GroupId
import ch.threema.domain.protocol.ChallengeResponseApiInterceptor
import ch.threema.domain.protocol.ServerAddressProvider
import ch.threema.domain.types.IdentityString
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Response

private val logger = getThreemaLogger("SpamReportingApiClient")

class SpamReportingApiClient(
    private val okHttpClient: OkHttpClient,
    private val identityProvider: IdentityProvider,
    private val serverAddressProvider: ServerAddressProvider,
    private val challengeResponseApiInterceptor: ChallengeResponseApiInterceptor,
) {
    private val client by lazy {
        okHttpClient
            .buildNew {
                addInterceptor(challengeResponseApiInterceptor)
            }
    }

    suspend fun reportSpamIdentity(
        peerIdentity: IdentityString,
        peerNickname: String?,
    ): Result {
        val url = serverAddressProvider.getDirectoryServerUrl("identity/report_identity")
        val requestData = ReportIdentityRequest(
            peerIdentity = peerIdentity,
            peerNickname = peerNickname?.takeUnlessBlank(),
            reporterIdentity = identityProvider.requireIdentityString(),
        )
        val request = buildRequest {
            url(url)
            postJson(Json, requestData)
        }

        val response = try {
            client.executeAsync(request)
        } catch (e: ChallengeResponseApiInterceptor.ChallengeResponseException) {
            logger.error("Failed to run challenge-response for identity spam reporting", e)
            // We don't know whether this is a temporary or a permanent failure, so we give it
            // the benefit of the doubt and treat it as a temporary one.
            return Result.TEMPORARY_FAILURE
        } catch (e: IOException) {
            logger.warn("Identity spam reporting failed with IOException", e)
            return Result.TEMPORARY_FAILURE
        }
        return processResponse(response)
    }

    @WorkerThread
    @Deprecated("Use reportSpamIdentity instead")
    fun blockingReportSpamIdentity(
        peerIdentity: IdentityString,
        peerNickname: String?,
    ): Result = runBlocking {
        reportSpamIdentity(peerIdentity, peerNickname)
    }

    suspend fun reportSpamGroup(
        groupId: GroupId,
        groupCreatorIdentity: IdentityString,
        groupCreatorNickname: String?,
        groupMemberCount: Int,
    ): Result {
        val url = serverAddressProvider.getDirectoryServerUrl("identity/report_group")
        val requestData = ReportGroupRequest(
            groupCreatorIdentity = groupCreatorIdentity,
            groupCreatorNickname = groupCreatorNickname?.takeUnlessBlank(),
            groupId = groupId.toUnsignedNumberString(),
            groupMemberCount = groupMemberCount,
            groupName = null,
            reporterIdentity = identityProvider.requireIdentityString(),
        )
        val request = buildRequest {
            url(url)
            postJson(Json, requestData)
        }

        val response = try {
            client.executeAsync(request)
        } catch (e: ChallengeResponseApiInterceptor.ChallengeResponseException) {
            logger.error("Failed to run challenge-response for group spam reporting", e)
            // We don't know whether this is a temporary or a permanent failure, so we give it
            // the benefit of the doubt and treat it as a temporary one.
            return Result.TEMPORARY_FAILURE
        } catch (e: IOException) {
            logger.warn("Group spam reporting failed with IOException", e)
            return Result.TEMPORARY_FAILURE
        }

        return processResponse(response)
    }

    private fun processResponse(response: Response): Result {
        response.use {
            if (response.isSuccessful) {
                return Result.SUCCESS
            }
            val errorResponse = try {
                response.body.decodeJson<ServerResponse>(
                    Json { ignoreUnknownKeys = true },
                )
            } catch (e: IllegalArgumentException) {
                logger.error("Unexpected response", e)
                return Result.PERMANENT_FAILURE
            } catch (e: SerializationException) {
                logger.error("Unexpected response", e)
                return Result.PERMANENT_FAILURE
            }
            if (errorResponse.code == ServerResponse.CODE_DUPLICATE_VALUE) {
                // If the server indicates that this identity/group was already reported, then we can consider the request
                // successful and don't need to do anything.
                return Result.SUCCESS
            }
            logger.error("Failed to report spam, code={}, message={}", errorResponse.code, errorResponse.message)
            return when (errorResponse.code) {
                ServerResponse.CODE_INTERNAL_ERROR -> Result.TEMPORARY_FAILURE
                else -> Result.PERMANENT_FAILURE
            }
        }
    }

    enum class Result {
        SUCCESS,
        TEMPORARY_FAILURE,
        PERMANENT_FAILURE,
    }

    @Serializable
    private data class ReportIdentityRequest(
        @SerialName("peer_identity")
        val peerIdentity: IdentityString,
        @SerialName("peer_nickname")
        val peerNickname: String?,
        @SerialName("reporter_identity")
        val reporterIdentity: IdentityString,
    )

    @Serializable
    private data class ReportGroupRequest(
        @SerialName("group_creator_identity")
        val groupCreatorIdentity: IdentityString,
        @SerialName("group_creator_nickname")
        val groupCreatorNickname: String?,
        @SerialName("group_id")
        val groupId: String,
        @SerialName("group_member_count")
        val groupMemberCount: Int,
        @SerialName("group_name")
        val groupName: String?,
        @SerialName("reporter_identity")
        val reporterIdentity: IdentityString,
    )

    @Serializable
    private data class ServerResponse(
        @SerialName("code")
        val code: String,
        @SerialName("message")
        val message: String,
    ) {
        companion object {
            const val CODE_INTERNAL_ERROR = "INTERNAL_ERROR"
            const val CODE_DUPLICATE_VALUE = "DUPLICATE_VALUE"
        }
    }
}
