package ch.threema.app.spamreporting

import ch.threema.domain.models.GroupId
import ch.threema.domain.protocol.ChallengeResponseApiInterceptor
import ch.threema.test.TestIdentityProvider
import ch.threema.testhelpers.bodyAsString
import ch.threema.testhelpers.createOkHttpClient
import ch.threema.testhelpers.path
import ch.threema.testhelpers.verifyNoUncheckedRequests
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Interceptor
import okhttp3.internal.closeQuietly
import testdata.TestData

class SpamReportingApiClientTest {

    private lateinit var challengeResponseApiInterceptorMock: ChallengeResponseApiInterceptor
    private lateinit var mockWebServer: MockWebServer
    private lateinit var spamReportingApiClient: SpamReportingApiClient

    @BeforeTest
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()
        challengeResponseApiInterceptorMock = mockk<ChallengeResponseApiInterceptor> {
            every { intercept(any()) } answers {
                val chain = firstArg<Interceptor.Chain>()
                val request = chain.request()
                chain.proceed(request)
            }
        }
        spamReportingApiClient = SpamReportingApiClient(
            okHttpClient = createOkHttpClient(),
            identityProvider = TestIdentityProvider(TestData.Identities.ME),
            serverAddressProvider = mockk {
                every { getDirectoryServerUrl("identity/report_group") } answers { mockWebServer.url(firstArg()).toString() }
                every { getDirectoryServerUrl("identity/report_identity") } answers { mockWebServer.url(firstArg()).toString() }
            },
            challengeResponseApiInterceptor = challengeResponseApiInterceptorMock,
        )
    }

    @AfterTest
    fun tearDown() {
        mockWebServer.closeQuietly()
    }

    @Test
    fun `successful group reporting`() = runTest {
        enqueueChallengeHttpResponse()
        enqueueSuccessResponse()

        val result = makeReportGroupRequest()

        assertEquals(SpamReportingApiClient.Result.SUCCESS, result)
        verifyReportGroupRequest()
        verify(exactly = 1) {
            challengeResponseApiInterceptorMock.intercept(any())
        }
    }

    @Test
    fun `group reporting, server returns code that is treated as temporary failure`() = runTest {
        enqueueErrorResponse(code = "INTERNAL_ERROR")

        val result = makeReportGroupRequest()

        assertEquals(SpamReportingApiClient.Result.TEMPORARY_FAILURE, result)
        verifyReportGroupRequest()
    }

    @Test
    fun `group reporting, server returns code that is treated as success`() = runTest {
        enqueueErrorResponse(code = "DUPLICATE_VALUE")

        val result = makeReportGroupRequest()

        assertEquals(SpamReportingApiClient.Result.SUCCESS, result)
        verifyReportGroupRequest()
    }

    @Test
    fun `group reporting, server returns code that is treated as permanent failure`() = runTest {
        enqueueErrorResponse(code = "INVALID_PARAMETER")

        val result = makeReportGroupRequest()

        assertEquals(SpamReportingApiClient.Result.PERMANENT_FAILURE, result)
        verifyReportGroupRequest()
    }

    @Test
    fun `successful identity reporting`() = runTest {
        enqueueChallengeHttpResponse()
        enqueueSuccessResponse()

        val result = makeReportIdentityRequest()

        assertEquals(SpamReportingApiClient.Result.SUCCESS, result)
        verifyReportIdentityRequest()
        verify(exactly = 1) {
            challengeResponseApiInterceptorMock.intercept(any())
        }
    }

    @Test
    fun `identity reporting, server returns code that is treated as temporary failure`() = runTest {
        enqueueErrorResponse(code = "INTERNAL_ERROR")

        val result = makeReportIdentityRequest()

        assertEquals(SpamReportingApiClient.Result.TEMPORARY_FAILURE, result)
        verifyReportIdentityRequest()
    }

    @Test
    fun `identity reporting, server returns code that is treated as success`() = runTest {
        enqueueErrorResponse(code = "DUPLICATE_VALUE")

        val result = makeReportIdentityRequest()

        assertEquals(SpamReportingApiClient.Result.SUCCESS, result)
        verifyReportIdentityRequest()
    }

    @Test
    fun `identity reporting, server returns code that is treated as permanent failure`() = runTest {
        enqueueErrorResponse(code = "INVALID_PARAMETER")

        val result = makeReportIdentityRequest()

        assertEquals(SpamReportingApiClient.Result.PERMANENT_FAILURE, result)
        verifyReportIdentityRequest()
    }

    private fun enqueueChallengeHttpResponse() {
        mockWebServer.enqueue(
            MockResponse(
                body = """{"token":"dG9rZW4=","tokenRespKeyPub":"cHVibGljLWtleQ=="}""",
            ),
        )
    }

    private fun enqueueSuccessResponse() {
        mockWebServer.enqueue(
            MockResponse(
                body = """{"status":"success"}""",
            ),
        )
    }

    private fun enqueueErrorResponse(code: String) {
        mockWebServer.enqueue(
            MockResponse(
                code = 400,
                body = """{"code":"$code","message":"Error code=$code"}""",
            ),
        )
    }

    private suspend fun makeReportGroupRequest() =
        spamReportingApiClient.reportSpamGroup(
            groupId = GroupId(123),
            groupCreatorIdentity = TestData.Identities.OTHER_1.value,
            groupCreatorNickname = "Spamy McSpamface",
            groupMemberCount = 99,
        )

    private fun verifyReportGroupRequest() {
        mockWebServer.takeRequest().let { request ->
            assertEquals("POST", request.method)
            assertEquals("/identity/report_group", request.path())
            assertEquals(
                """{"group_creator_identity":"11111111","group_creator_nickname":"Spamy McSpamface","group_id":"123",""" +
                    """"group_member_count":99,"group_name":null,"reporter_identity":"12345678"}""",
                request.bodyAsString(),
            )
        }
        mockWebServer.verifyNoUncheckedRequests()
    }

    private suspend fun makeReportIdentityRequest() =
        spamReportingApiClient.reportSpamIdentity(
            peerIdentity = TestData.Identities.OTHER_1.value,
            peerNickname = "Spamy McSpamface",
        )

    private fun verifyReportIdentityRequest() {
        mockWebServer.takeRequest().let { request ->
            assertEquals("POST", request.method)
            assertEquals("/identity/report_identity", request.path())
            assertEquals(
                """{"peer_identity":"11111111","peer_nickname":"Spamy McSpamface","reporter_identity":"12345678"}""",
                request.bodyAsString(),
            )
        }
        mockWebServer.verifyNoUncheckedRequests()
    }
}
