package ch.threema.app.androidcontactsync.usecases

import ch.threema.app.androidcontactsync.ContactSyncService
import ch.threema.app.preference.service.PreferenceService
import ch.threema.data.models.ContactModel
import ch.threema.data.models.ContactModelData
import ch.threema.testhelpers.testDispatcherProvider
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import testdata.TestData
import testdata.TestData.Identities

class RemoveDuplicateContactNamesUseCaseTest {

    private lateinit var contactSyncServiceMock: ContactSyncService
    private lateinit var preferenceServiceMock: PreferenceService

    private fun TestScope.createUseCase() =
        RemoveDuplicateContactNamesUseCase(
            contactSyncService = contactSyncServiceMock,
            preferenceService = preferenceServiceMock,
            dispatcherProvider = testDispatcherProvider(),
        )

    @Before
    fun before() {
        contactSyncServiceMock = mockk()
        preferenceServiceMock = mockk()
    }

    private fun stubContactSyncService() {
        coEvery { contactSyncServiceMock.suppressSync(true) } just Runs
        coEvery { contactSyncServiceMock.suppressSync(false) } just Runs
        coEvery { contactSyncServiceMock.disableSyncFromLocal() } just Runs
        coEvery { contactSyncServiceMock.enableSyncFromLocal() } returns true
    }

    private fun createContactModelMock(
        contactModelData: ContactModelData? = TestData.createContactModelData(),
    ): ContactModel = mockk {
        every { data } returns contactModelData
        every { setNameFromLocal("", "") } just Runs
    }

    @Test
    fun `does nothing if no contacts are given`() = runTest {
        // arrange
        stubContactSyncService()

        // act
        createUseCase().call(emptySet())

        // assert
        verify(exactly = 0) { preferenceServiceMock.isContactSyncEnabled() }
        coVerify(exactly = 0) { contactSyncServiceMock.suppressSync(any()) }
        coVerify(exactly = 0) { contactSyncServiceMock.disableSyncFromLocal() }
        coVerify(exactly = 0) { contactSyncServiceMock.enableSyncFromLocal() }
    }

    @Test
    fun `aborts if not all given contacts have the same name`() = runTest {
        // arrange
        stubContactSyncService()
        val contact1 = createContactModelMock(
            contactModelData = TestData.createContactModelData(identity = Identities.OTHER_1, firstName = "Erika", lastName = "Muster"),
        )
        val contact2 = createContactModelMock(
            contactModelData = TestData.createContactModelData(identity = Identities.OTHER_2, firstName = "Max", lastName = "Muster"),
        )

        // act
        createUseCase().call(setOf(contact1, contact2))

        // assert
        verify(exactly = 0) { preferenceServiceMock.isContactSyncEnabled() }
        verify(exactly = 0) { contact1.setNameFromLocal(any(), any()) }
        verify(exactly = 0) { contact2.setNameFromLocal(any(), any()) }
        coVerify(exactly = 0) { contactSyncServiceMock.suppressSync(any()) }
        coVerify(exactly = 0) { contactSyncServiceMock.disableSyncFromLocal() }
        coVerify(exactly = 0) { contactSyncServiceMock.enableSyncFromLocal() }
    }

    @Test
    fun `removes the names of all given contacts if contact sync is disabled`() = runTest {
        // arrange
        stubContactSyncService()
        val contact1 = createContactModelMock()
        val contact2 = createContactModelMock()
        every { preferenceServiceMock.isContactSyncEnabled() } returns false

        // act
        createUseCase().call(setOf(contact1, contact2))

        // assert
        verify(exactly = 1) { contact1.setNameFromLocal("", "") }
        verify(exactly = 1) { contact2.setNameFromLocal("", "") }
        coVerify(exactly = 0) { contactSyncServiceMock.suppressSync(any()) }
        coVerify(exactly = 0) { contactSyncServiceMock.disableSyncFromLocal() }
        coVerify(exactly = 0) { contactSyncServiceMock.enableSyncFromLocal() }
    }

    @Test
    fun `temporarily disables and re-enables contact sync if it was enabled`() = runTest {
        // arrange
        stubContactSyncService()
        val contact1 = createContactModelMock()
        every { preferenceServiceMock.isContactSyncEnabled() } returns true

        // act
        createUseCase().call(setOf(contact1))

        // assert
        verify(exactly = 1) { contact1.setNameFromLocal("", "") }
        coVerifyOrder {
            contactSyncServiceMock.suppressSync(true)
            contactSyncServiceMock.disableSyncFromLocal()
            contactSyncServiceMock.suppressSync(false)
            contactSyncServiceMock.enableSyncFromLocal()
        }
    }
}
