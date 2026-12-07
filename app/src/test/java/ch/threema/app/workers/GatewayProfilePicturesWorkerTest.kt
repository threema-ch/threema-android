package ch.threema.app.workers

import ch.threema.app.GlobalAppState
import ch.threema.app.profilepicture.CheckedProfilePicture
import ch.threema.app.profilepicture.RawProfilePicture
import ch.threema.app.services.ApiService
import ch.threema.app.services.ContactService
import ch.threema.app.services.FileService
import ch.threema.app.test.koinTestModuleRule
import ch.threema.app.test.mockAppReady
import ch.threema.common.Http
import ch.threema.common.plus
import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.taskmanager.TriggerSource
import ch.threema.testhelpers.TestTimeProvider
import ch.threema.testhelpers.buildResponse
import ch.threema.testhelpers.mockOkHttpClient
import ch.threema.testhelpers.respondWith
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.net.URL
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule

class GatewayProfilePicturesWorkerTest {
    private lateinit var contactModelRepositoryMock: ContactModelRepository
    private val timeProvider = TestTimeProvider()
    private var okHttpClientMock: OkHttpClient? = null
    private lateinit var contactServiceMock: ContactService
    private var fileServiceMock: FileService? = null
    private val apiServiceMock = mockk<ApiService> {
        every { getAvatarURL(IDENTITY) } returns URL("https://test.threema.com/avatar")
        every { getAuthToken() } returns "my-token-123"
    }
    private val globalAppStateMock = mockk<GlobalAppState> {
        every { specialMode } returns null
    }

    @get:Rule
    val koinTestRule = koinTestModuleRule {
        factory { mockAppReady() }
    }

    @BeforeTest
    fun setUp() {
        mockkObject(CheckedProfilePicture)
    }

    @AfterTest
    fun tearDown() {
        unmockkObject(CheckedProfilePicture)
    }

    @Test
    fun `profile picture is updated, expiration date is updated`() = runTest {
        val profilePicture = byteArrayOf(0, 1, 2, 3)
        contactServiceMock = mockk<ContactService> {
            every {
                setUserDefinedProfilePicture(IDENTITY, RawProfilePicture.getFromBytes(profilePicture), TriggerSource.LOCAL)
            } returns true
        }
        val contactModelMock = mockk<ContactModel>(relaxed = true) {
            every { identity } returns IDENTITY
            every { data } returns mockk {
                every { isProfilePictureExpired(any(), 12.hours) } returns true
                every { isGatewayContact() } returns true
            }
        }
        contactModelRepositoryMock = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModelMock)
        }
        fileServiceMock = mockk<FileService> {
            every { getUserDefinedProfilePicture(IDENTITY) } returns ByteArrayInputStream(byteArrayOf(42))
        }
        okHttpClientMock = mockOkHttpClient { request ->
            assertEquals("GET", request.method)
            assertEquals("https://test.threema.com/avatar", request.url.toString())

            request.buildResponse {
                header("Expires", "Tue, 05 Aug 2025 07:28:00 GMT")
                body(profilePicture.toResponseBody())
            }
        }

        val worker = createGatewayProfilePicturesWorker()
        worker.doWork()

        verify(exactly = 1) {
            contactServiceMock.setUserDefinedProfilePicture(
                IDENTITY,
                RawProfilePicture.getFromBytes(profilePicture),
                TriggerSource.LOCAL,
            )
        }
        verify(exactly = 1) { contactModelMock.setLocalProfilePictureExpires(Instant.parse("2025-08-05T07:28:00Z")) }
    }

    @Test
    fun `profile picture stays the same, expiration date is updated`() = runTest {
        val profilePicture = byteArrayOf(0, 1, 2, 3)
        contactServiceMock = mockk<ContactService>()
        val contactModelMock = mockk<ContactModel>(relaxed = true) {
            every { identity } returns IDENTITY
            every { data } returns mockk {
                every { isProfilePictureExpired(any(), 12.hours) } returns true
                every { isGatewayContact() } returns true
            }
        }
        contactModelRepositoryMock = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModelMock)
        }
        fileServiceMock = mockk<FileService> {
            every { getUserDefinedProfilePicture(IDENTITY) } returns ByteArrayInputStream(profilePicture)
        }
        okHttpClientMock = mockOkHttpClient { request ->
            assertEquals("GET", request.method)
            assertEquals("https://test.threema.com/avatar", request.url.toString())

            request.buildResponse {
                header("Expires", "Tue, 05 Aug 2025 07:28:00 GMT")
                body(profilePicture.toResponseBody())
            }
        }

        val worker = createGatewayProfilePicturesWorker()
        worker.doWork()

        verify(exactly = 0) {
            contactServiceMock.setUserDefinedProfilePicture(
                IDENTITY,
                any(),
                TriggerSource.LOCAL,
            )
        }
        verify(exactly = 1) { contactModelMock.setLocalProfilePictureExpires(Instant.parse("2025-08-05T07:28:00Z")) }
    }

    @Test
    fun `profile picture is updated if forced`() = runTest {
        val profilePicture = byteArrayOf(0, 1, 2, 3)
        contactServiceMock = mockk<ContactService> {
            every {
                setUserDefinedProfilePicture(IDENTITY, RawProfilePicture.getFromBytes(profilePicture), TriggerSource.LOCAL)
            } returns true
        }
        val contactModelMock = mockk<ContactModel>(relaxed = true) {
            every { identity } returns IDENTITY
            every { data } returns mockk {
                every { isGatewayContact() } returns true
            }
        }
        contactModelRepositoryMock = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModelMock)
        }
        fileServiceMock = mockk<FileService> {
            every { getUserDefinedProfilePicture(IDENTITY) } returns ByteArrayInputStream(byteArrayOf(42))
        }
        okHttpClientMock = mockOkHttpClient { request ->
            assertEquals("GET", request.method)
            assertEquals("https://test.threema.com/avatar", request.url.toString())

            request.buildResponse {
                header("Expires", "Tue, 05 Aug 2025 07:28:00 GMT")
                body(profilePicture.toResponseBody())
            }
        }

        val worker = createGatewayProfilePicturesWorker(force = true)
        worker.doWork()

        verify(exactly = 1) {
            contactServiceMock.setUserDefinedProfilePicture(
                IDENTITY,
                RawProfilePicture.getFromBytes(profilePicture),
                TriggerSource.LOCAL,
            )
        }
        verify(exactly = 1) { contactModelMock.setLocalProfilePictureExpires(Instant.parse("2025-08-05T07:28:00Z")) }
    }

    @Test
    fun `profile picture is not refreshed if profile picture is not expired`() = runTest {
        contactServiceMock = mockk<ContactService>()
        val contactModelMock = mockk<ContactModel>(relaxed = true) {
            every { identity } returns IDENTITY
            every { data } returns mockk {
                every { isProfilePictureExpired(any(), 12.hours) } returns false
                every { isGatewayContact() } returns true
            }
        }
        contactModelRepositoryMock = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModelMock)
        }

        val worker = createGatewayProfilePicturesWorker()
        worker.doWork()
    }

    @Test
    fun `profile picture is not refreshed if contact is not a gateway contact`() = runTest {
        contactServiceMock = mockk<ContactService>()
        val contactModelMock = mockk<ContactModel>(relaxed = true) {
            every { identity } returns IDENTITY
            every { data } returns mockk {
                every { isGatewayContact() } returns false
            }
        }
        contactModelRepositoryMock = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModelMock)
        }

        val worker = createGatewayProfilePicturesWorker()
        worker.doWork()
    }

    @Test
    fun `profile picture is removed and expiration date is updated if profile picture not found`() = runTest {
        contactServiceMock = mockk<ContactService> {
            every {
                removeUserDefinedProfilePicture(IDENTITY, TriggerSource.LOCAL)
            } returns true
        }
        val contactModelMock = mockk<ContactModel>(relaxed = true) {
            every { identity } returns IDENTITY
            every { data } returns mockk {
                every { isProfilePictureExpired(any(), 12.hours) } returns true
                every { isGatewayContact() } returns true
            }
        }
        contactModelRepositoryMock = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModelMock)
        }
        okHttpClientMock = mockOkHttpClient { request ->
            assertEquals("GET", request.method)
            assertEquals("https://test.threema.com/avatar", request.url.toString())

            request.respondWith(code = Http.StatusCode.NOT_FOUND)
        }

        val worker = createGatewayProfilePicturesWorker()
        worker.doWork()

        verify(exactly = 1) { contactServiceMock.removeUserDefinedProfilePicture(IDENTITY, TriggerSource.LOCAL) }
        verify(exactly = 1) { contactModelMock.setLocalProfilePictureExpires(timeProvider.get() + 1.days) }
    }

    private fun createGatewayProfilePicturesWorker(force: Boolean = false) =
        GatewayProfilePicturesWorker(
            context = mockk(),
            workerParams = mockk {
                every { inputData } returns mockk {
                    every { getBoolean("force", false) } returns force
                }
            },
            timeProvider = timeProvider,
            okHttpClient = okHttpClientMock ?: mockk(),
            contactService = contactServiceMock,
            contactModelRepository = contactModelRepositoryMock,
            fileService = fileServiceMock ?: mockk(),
            apiService = apiServiceMock,
            globalAppState = globalAppStateMock,
        )

    companion object {
        private const val IDENTITY = "*TESTING"
    }
}
