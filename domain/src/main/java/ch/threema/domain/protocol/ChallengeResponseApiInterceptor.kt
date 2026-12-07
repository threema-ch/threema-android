package ch.threema.domain.protocol

import ch.threema.common.Http
import ch.threema.common.buildNew
import ch.threema.common.decodeJson
import ch.threema.common.getBodyAsStream
import ch.threema.common.jsonObjectOrNull
import ch.threema.common.models.CryptographicByteArray
import ch.threema.common.postJson
import ch.threema.common.serializers.CryptographicBase64Serializer
import ch.threema.common.toCryptographicByteArray
import ch.threema.domain.stores.IdentityStore
import java.io.IOException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * This interceptor can be used for calling API endpoints which send a challenge and require a response
 * back to authenticate the client based on their private key.
 */
@OptIn(ExperimentalSerializationApi::class)
class ChallengeResponseApiInterceptor(
    private val challengeResponseHelper: ChallengeResponseHelper,
    private val identityStore: IdentityStore,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        require(originalRequest.method == Http.Method.POST)

        val response = chain.proceed(originalRequest)
        if (response.code != Http.StatusCode.OK) {
            return response
        }

        val challengeRequest = response.extractChallenge()

        val sharedSecret = identityStore.calcSharedSecret(challengeRequest.publicKey.value)
            ?: run {
                throw ChallengeResponseException("Failed to compute shared secret")
            }

        val challengeResponse = try {
            challengeResponseHelper.calculateResponse(sharedSecret, challengeRequest.token.value)
        } catch (e: IllegalArgumentException) {
            throw ChallengeResponseException("Failed to compute challenge response", e)
        }

        val authenticatedRequest = originalRequest.buildNew {
            val requestBody = originalRequest.getBodyAsJsonObject()
                .mergeWith(
                    ChallengeResponse(
                        token = challengeRequest.token,
                        response = challengeResponse.toCryptographicByteArray(),
                    ),
                )

            postJson(json, requestBody)
        }
        return chain.proceed(authenticatedRequest)
    }

    private fun Response.extractChallenge() =
        try {
            body.use { responseBody ->
                responseBody.decodeJson<ChallengeRequest>(json)
            }
        } catch (e: IllegalArgumentException) {
            throw ChallengeResponseException("Failed to decode challenge", e)
        } catch (e: SerializationException) {
            throw ChallengeResponseException("Failed to decode challenge", e)
        }

    private fun Request.getBodyAsJsonObject(): JsonObject =
        try {
            getBodyAsStream()?.use { inputStream ->
                json.decodeFromStream<JsonElement>(inputStream)
            }
        } catch (e: SerializationException) {
            throw ChallengeResponseException("Failed to parse request body", e)
        } catch (e: IllegalArgumentException) {
            throw ChallengeResponseException("Failed to parse request body", e)
        }
            ?.jsonObjectOrNull
            ?: throw ChallengeResponseException("Missing request body")

    private inline fun <reified T : Any> JsonObject.mergeWith(other: T): Map<String, JsonElement> =
        plus(json.encodeToJsonElement(other).jsonObject)

    @Serializable
    private data class ChallengeRequest(
        @SerialName("token")
        @Serializable(with = CryptographicBase64Serializer::class)
        val token: CryptographicByteArray,
        @SerialName("tokenRespKeyPub")
        @Serializable(with = CryptographicBase64Serializer::class)
        val publicKey: CryptographicByteArray,
    )

    @Serializable
    private data class ChallengeResponse(
        @SerialName("token")
        @Serializable(with = CryptographicBase64Serializer::class)
        val token: CryptographicByteArray,
        @SerialName("response")
        @Serializable(with = CryptographicBase64Serializer::class)
        val response: CryptographicByteArray,
    )

    class ChallengeResponseException : IOException {
        constructor(message: String) : super(message)
        constructor(message: String, cause: Throwable) : super(message, cause)
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
        }
    }
}
