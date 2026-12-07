package ch.threema.app.protocolsteps

import ch.threema.app.BuildFlavor
import ch.threema.app.services.license.LicenseService
import ch.threema.base.ThreemaException
import ch.threema.data.datatypes.PredefinedContact
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.BasicContact
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.IdentityType
import ch.threema.domain.models.UserCredentials
import ch.threema.domain.models.VerificationLevel
import ch.threema.domain.models.WorkVerificationLevel
import ch.threema.domain.protocol.api.APIConnector
import ch.threema.domain.protocol.api.APIConnector.FetchIdentityResult
import ch.threema.domain.protocol.api.work.WorkContact
import ch.threema.domain.stores.ContactStore
import ch.threema.domain.taskmanager.ProtocolException
import ch.threema.domain.types.IdentityString
import ch.threema.test.TestIdentityProvider
import ch.threema.testhelpers.TestTimeProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Assume
import testdata.TestData

class ValidContactsLookupStepsTest {

    private lateinit var contactStore: ContactStore
    private lateinit var contactModelRepository: ContactModelRepository
    private lateinit var licenseService: LicenseService<*>
    private lateinit var apiConnector: APIConnector

    private lateinit var steps: ValidContactsLookupSteps

    private val myIdentity = TestData.Identities.ME.value
    private val identity = TestData.Identities.OTHER_1.value

    @BeforeTest
    fun setup() {
        contactStore = mockk()
        contactModelRepository = mockk()
        licenseService = mockk()
        apiConnector = mockk()

        steps = ValidContactsLookupSteps(
            identityProvider = TestIdentityProvider(TestData.Identities.ME),
            contactStore = contactStore,
            contactModelRepository = contactModelRepository,
            licenseService = licenseService,
            apiConnector = apiConnector,
            timeProvider = TestTimeProvider(),
        )
    }

    private fun stubUnknownIdentity(identity: IdentityString) {
        every { contactModelRepository.getByIdentity(identity) } returns null
        every { contactStore.getCachedContact(identity) } returns null
    }

    // On work builds, looking up an unknown identity also reads the work credentials
    private fun stubLicenseService(credentials: UserCredentials? = null) {
        every { licenseService.loadCredentials() } returns credentials
    }

    private fun createFetchIdentityResult(
        identity: IdentityString,
        publicKey: ByteArray = TestData.testPublicKey,
        featureMask: Long = 0x0F,
        state: Int = IdentityState.ACTIVE.value,
        type: Int = 0,
    ) = FetchIdentityResult().apply {
        this.identity = identity
        this.publicKey = publicKey
        this.featureMask = featureMask
        this.state = state
        this.type = type
    }

    private fun createBasicContact(
        identity: IdentityString,
        publicKey: ByteArray = TestData.testPublicKey,
        firstName: String? = null,
        lastName: String? = null,
    ) = BasicContact(
        identity = identity,
        publicKey = publicKey,
        featureMask = 0x1234u,
        identityState = IdentityState.ACTIVE,
        identityType = IdentityType.REGULAR,
        verificationLevel = VerificationLevel.UNVERIFIED,
        workVerificationLevel = WorkVerificationLevel.NONE,
        firstName = firstName,
        lastName = lastName,
    )

    @Test
    fun `returns UserContact for the user's own identity`() {
        // act
        val result = steps.run(myIdentity)

        // assert
        assertIs<UserContact>(result)
        verify(exactly = 0) {
            apiConnector.fetchIdentities(any())
        }
    }

    @Test
    fun `returns SpecialContact for a special contact`() {
        Assume.assumeFalse(BuildFlavor.IS_ON_PREM)

        // act
        val result = steps.run(PredefinedContact.SPECIAL_CONTACT_3MAPUSH_IDENTITY)

        // assert
        val specialContact = assertIs<SpecialContact>(result)
        assertEquals(PredefinedContact.SPECIAL_CONTACT_3MAPUSH_IDENTITY, specialContact.cachedContact.identity)
        assertEquals(VerificationLevel.FULLY_VERIFIED, specialContact.cachedContact.verificationLevel)
        verify(exactly = 0) {
            apiConnector.fetchIdentities(any())
        }
    }

    @Test
    fun `returns Contact for a known contact`() {
        // arrange
        val contactModel = TestData.createContactModel(identity = TestData.Identities.OTHER_1)
        every { contactModelRepository.getByIdentity(identity) } returns contactModel

        // act
        val result = steps.run(identity)

        // assert
        val contact = assertIs<Contact>(result)
        assertEquals(contactModel, contact.contactModel)
        verify(exactly = 0) {
            apiConnector.fetchIdentities(any())
        }
    }

    @Test
    fun `returns Init for a cached contact`() {
        // arrange
        val basicContact = createBasicContact(identity = identity, firstName = "John", lastName = "Doe")
        every { contactModelRepository.getByIdentity(identity) } returns null
        every { contactStore.getCachedContact(identity) } returns basicContact

        // act
        val result = steps.run(identity)

        // assert
        val contactModelData = assertIs<Init>(result).contactModelData
        assertEquals(identity, contactModelData.identity)
        assertTrue(TestData.testPublicKey.contentEquals(contactModelData.publicKey))
        assertEquals("John", contactModelData.firstName)
        assertEquals(0x1234uL, contactModelData.featureMask)
        assertEquals(IdentityState.ACTIVE, contactModelData.activityState)
        assertEquals(VerificationLevel.UNVERIFIED, contactModelData.verificationLevel)
        verify(exactly = 0) {
            apiConnector.fetchIdentities(any())
        }
    }

    @Test
    fun `fetches unknown identity from the server`() {
        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = identity, featureMask = 0x42, type = 1),
        )

        // act
        val result = steps.run(identity)

        // assert
        val contactModelData = assertIs<Init>(result).contactModelData
        assertTrue(TestData.testPublicKey.contentEquals(contactModelData.publicKey))
        assertEquals(0x42uL, contactModelData.featureMask)
        assertEquals(IdentityType.WORK, contactModelData.identityType)
        assertEquals(IdentityState.ACTIVE, contactModelData.activityState)
        assertEquals(VerificationLevel.UNVERIFIED, contactModelData.verificationLevel)
        verify(exactly = 1) {
            apiConnector.fetchIdentities(listOf(identity))
        }
    }

    @Test
    fun `returns Invalid if the server reports the identity as invalid`() {
        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = identity, state = IdentityState.INVALID.value),
        )

        // act
        val result = steps.run(identity)

        // assert
        assertIs<Invalid>(result)
    }

    @Test
    fun `returns Invalid if the server does not respond for the identity`() {
        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns emptyList()

        // act
        val result = steps.run(identity)

        // assert
        assertIs<Invalid>(result)
    }

    @Test
    fun `marks predefined contact as fully verified if the public key matches`() {
        Assume.assumeFalse(BuildFlavor.IS_ON_PREM)

        // arrange
        val supportIdentity = PredefinedContact.THREEMA_SUPPORT_IDENTITY
        val predefinedContact = PredefinedContact.getPredefinedContact(supportIdentity)!!
        stubUnknownIdentity(supportIdentity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = supportIdentity, publicKey = predefinedContact.publicKey),
        )

        // act
        val result = steps.run(supportIdentity)

        // assert
        val contactModelData = assertIs<Init>(result).contactModelData
        assertEquals(VerificationLevel.FULLY_VERIFIED, contactModelData.verificationLevel)
        assertEquals(predefinedContact.nickname, contactModelData.nickname)
    }

    @Test
    fun `returns PredefinedContactPublicKeyMismatch if the public key does not match`() {
        Assume.assumeFalse(BuildFlavor.IS_ON_PREM)

        // arrange
        val supportIdentity = PredefinedContact.THREEMA_SUPPORT_IDENTITY
        stubUnknownIdentity(supportIdentity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = supportIdentity),
        )

        // act
        val result = steps.run(supportIdentity)

        // assert
        assertIs<PredefinedContactPublicKeyMismatch>(result)
    }

    @Test
    fun `translates IOException to ProtocolException`() {
        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } throws IOException("Network error")

        // act & assert
        assertFailsWith<ProtocolException> {
            steps.run(identity)
        }
    }

    @Test
    fun `translates ThreemaException to ProtocolException`() {
        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } throws ThreemaException("Could not fetch server url")

        // act & assert
        assertFailsWith<ProtocolException> {
            steps.run(identity)
        }
    }

    @Test
    fun `returns a result for every identity in batch mode`() {
        // arrange
        val knownIdentity = TestData.Identities.OTHER_2.value
        val cachedIdentity = TestData.Identities.OTHER_3.value
        val unknownIdentity = TestData.Identities.OTHER_4.value
        val silentIdentity = TestData.Identities.OTHER_5.value

        val knownContactModel = TestData.createContactModel(identity = TestData.Identities.OTHER_2)
        every { contactModelRepository.getByIdentity(knownIdentity) } returns knownContactModel
        every { contactModelRepository.getByIdentity(cachedIdentity) } returns null
        every { contactStore.getCachedContact(cachedIdentity) } returns createBasicContact(cachedIdentity)
        stubUnknownIdentity(unknownIdentity)
        stubUnknownIdentity(silentIdentity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = unknownIdentity),
        )

        val identities = setOf(myIdentity, knownIdentity, cachedIdentity, unknownIdentity, silentIdentity)

        // act
        val result = steps.run(identities)

        // assert
        assertEquals(identities, result.keys.toSet())
        assertIs<UserContact>(result[myIdentity])
        assertIs<Contact>(result[knownIdentity])
        assertIs<Init>(result[cachedIdentity])
        assertIs<Init>(result[unknownIdentity])
        assertIs<Invalid>(result[silentIdentity])
    }

    @Test
    fun `combines work contact data with server data`() {
        Assume.assumeTrue(BuildFlavor.IS_WORK)

        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService(UserCredentials(username = "user", password = "pass"))
        val workContact = WorkContact(
            threemaId = identity,
            publicKey = TestData.testPublicKey,
            firstName = "John",
            lastName = "Doe",
            jobTitle = "Developer",
            department = "Engineering",
            availability = null,
            workLastFullSyncAt = null,
        )
        every { apiConnector.fetchWorkContacts(any(), any(), any()) } returns listOf(workContact)
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = identity),
        )

        // act
        val result = steps.run(identity)

        // assert
        val contactModelData = assertIs<Init>(result).contactModelData
        assertEquals("John", contactModelData.firstName)
        assertEquals("Doe", contactModelData.lastName)
        assertEquals(VerificationLevel.SERVER_VERIFIED, contactModelData.verificationLevel)
        assertEquals(WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED, contactModelData.workVerificationLevel)
        assertEquals("Developer", contactModelData.jobTitle)
        assertEquals("Engineering", contactModelData.department)
    }

    @Test
    fun `fails if work and server public key do not match`() {
        Assume.assumeTrue(BuildFlavor.IS_WORK)

        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService(UserCredentials(username = "user", password = "pass"))
        val workContact = WorkContact(
            threemaId = identity,
            publicKey = ByteArray(32) { (it + 1).toByte() },
            firstName = null,
            lastName = null,
            jobTitle = null,
            department = null,
            availability = null,
            workLastFullSyncAt = null,
        )
        every { apiConnector.fetchWorkContacts(any(), any(), any()) } returns listOf(workContact)
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = identity),
        )

        // act & assert
        assertFailsWith<IllegalArgumentException> {
            steps.run(identity)
        }
    }

    @Test
    fun `ignores work api if no user credentials are available`() {
        Assume.assumeTrue(BuildFlavor.IS_WORK)

        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService()
        every { apiConnector.fetchIdentities(any()) } returns listOf(
            createFetchIdentityResult(identity = identity),
        )

        // act
        val result = steps.run(identity)

        // assert
        val contactModelData = assertIs<Init>(result).contactModelData
        assertEquals(VerificationLevel.UNVERIFIED, contactModelData.verificationLevel)
        verify(exactly = 0) {
            apiConnector.fetchWorkContacts(any(), any(), any())
        }
    }

    @Test
    fun `propagates work api errors`() {
        Assume.assumeTrue(BuildFlavor.IS_WORK)

        // arrange
        stubUnknownIdentity(identity)
        stubLicenseService(UserCredentials(username = "user", password = "pass"))
        every { apiConnector.fetchWorkContacts(any(), any(), any()) } throws IOException("Work api error")

        // act & assert
        assertFailsWith<IOException> {
            steps.run(identity)
        }
    }
}
