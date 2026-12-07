package ch.threema.domain.protocol

import ch.threema.common.Http
import ch.threema.common.buildRequest
import ch.threema.common.execute
import ch.threema.domain.protocol.ChallengeResponseApiInterceptor.ChallengeResponseException
import ch.threema.domain.stores.IdentityStore
import ch.threema.testhelpers.bodyAsString
import ch.threema.testhelpers.createOkHttpClient
import ch.threema.testhelpers.path
import ch.threema.testhelpers.verifyNoUncheckedRequests
import io.mockk.every
import io.mockk.mockk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.closeQuietly

class ChallengeResponseApiInterceptorTest {

    private lateinit var okHttpClient: OkHttpClient
    private lateinit var identityStoreMock: IdentityStore
    private lateinit var challengeResponseHelperMock: ChallengeResponseHelper
    private lateinit var mockWebServer: MockWebServer

    @BeforeTest
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()

        identityStoreMock = mockk {
            every { requireIdentityString() } returns ME
            every { calcSharedSecret(PUBLIC_KEY) } returns SHARED_SECRET
        }
        challengeResponseHelperMock = mockk {
            every { calculateResponse(SHARED_SECRET, CHALLENGE_TOKEN) } returns CHALLENGE_RESPONSE
        }
        okHttpClient = createOkHttpClient {
            addInterceptor(
                ChallengeResponseApiInterceptor(
                    identityStore = identityStoreMock,
                    challengeResponseHelper = challengeResponseHelperMock,
                ),
            )
        }
    }

    @AfterTest
    fun tearDown() {
        mockWebServer.closeQuietly()
    }

    @Test
    fun `request is made with challenge-response flow`() {
        enqueueChallengeHttpResponse()
        enqueueRealResponse()

        val response = makeRequest()

        verifyInitialRequest()
        verifyChallengeResponseRequest()
        verifyRealResponse(response)

        mockWebServer.verifyNoUncheckedRequests()
    }

    @Test
    fun `if the initial request fails with an error response, the response is returned`() {
        enqueueNotFoundResponse()

        val response = makeRequest()

        verifyInitialRequest()
        assertEquals(404, response.code)

        mockWebServer.verifyNoUncheckedRequests()
    }

    @Test
    fun `shared secret can not be calculated`() {
        enqueueChallengeHttpResponse()
        every { identityStoreMock.calcSharedSecret(any()) } returns null

        assertFailsWith<ChallengeResponseException> {
            makeRequest()
        }
    }

    @Test
    fun `challenge response can not be computed`() {
        enqueueChallengeHttpResponse()
        every { challengeResponseHelperMock.calculateResponse(any(), any()) } answers { throw IllegalArgumentException() }

        assertFailsWith<ChallengeResponseException> {
            makeRequest()
        }
    }

    private fun makeRequest(): Response {
        val blobRequest = buildRequest {
            post("""{"foo":"bar"}""".toRequestBody())
            url(mockWebServer.url("/foo"))
        }
        return okHttpClient.execute(blobRequest)
    }

    private fun verifyInitialRequest() {
        mockWebServer.takeRequest().let { request ->
            assertEquals("POST", request.method)
            assertEquals("/foo", request.path())
            assertEquals(
                """{"foo":"bar"}""",
                request.bodyAsString(),
            )
        }
    }

    private fun verifyChallengeResponseRequest() {
        mockWebServer.takeRequest().let { request ->
            assertEquals("POST", request.method)
            assertEquals("/foo", request.path())
            assertEquals(
                """{"foo":"bar","token":"dG9rZW4=","response":"cmVzcG9uc2U="}""",
                request.bodyAsString(),
            )
        }
    }

    private fun verifyRealResponse(response: Response) {
        assertEquals(200, response.code)
        assertEquals("real-response", response.body.string())
    }

    private fun enqueueChallengeHttpResponse() {
        mockWebServer.enqueue(
            MockResponse(
                body = """{"token":"dG9rZW4=","tokenRespKeyPub":"cHVibGljLWtleQ=="}""",
            ),
        )
    }

    private fun enqueueRealResponse() {
        mockWebServer.enqueue(
            MockResponse(
                body = "real-response",
            ),
        )
    }

    private fun enqueueNotFoundResponse() {
        mockWebServer.enqueue(
            MockResponse(code = Http.StatusCode.NOT_FOUND),
        )
    }

    companion object {
        private const val ME = "12345678"
        private val PUBLIC_KEY = "public-key".toByteArray()
        private val SHARED_SECRET = "shared-secret".toByteArray()
        private val CHALLENGE_TOKEN = "token".toByteArray()
        private val CHALLENGE_RESPONSE = "response".toByteArray()
    }
}
