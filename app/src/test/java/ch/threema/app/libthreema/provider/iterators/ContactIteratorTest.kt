package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.toLibthreemaContact
import ch.threema.app.services.FileService
import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.libthreema.ContactWithProfilePictures
import ch.threema.libthreema.ProviderException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import testdata.TestData.Identities
import testdata.TestData.createContactModel

class ContactIteratorTest {

    @Test
    fun `next yields all contacts in one batch and terminates`() {
        val contactModel1 = createContactModel(identity = Identities.OTHER_1)
        val contactModel2 = createContactModel(identity = Identities.OTHER_2)
        val contactModelRepository = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModel1, contactModel2)
        }
        val fileService = mockk<FileService> {
            every { getContactDefinedProfilePicture(any()) } returns null
            every { getUserDefinedProfilePicture(any()) } returns null
        }

        val contactIterator = ContactIterator(
            contactModelRepository = contactModelRepository,
            fileService = fileService,
        )

        assertEquals(
            listOf(
                ContactWithProfilePictures(
                    contact = contactModel1.data!!.toLibthreemaContact(),
                    contactDefinedProfilePicture = null,
                    userDefinedProfilePicture = null,
                ),
                ContactWithProfilePictures(
                    contact = contactModel2.data!!.toLibthreemaContact(),
                    contactDefinedProfilePicture = null,
                    userDefinedProfilePicture = null,
                ),
            ),
            contactIterator.next(),
        )
        assertNull(contactIterator.next())
    }

    @Test
    fun `next throws a contract violation when a contact has no data`() {
        val contactModel = createContactModel(identity = Identities.OTHER_1)
        val contactModelWithoutData = mockk<ContactModel> {
            every { identity } returns Identities.OTHER_2.value
            every { data } returns null
        }
        val contactModelRepository = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModel, contactModelWithoutData)
        }
        val fileService = mockk<FileService>()

        val contactIterator = ContactIterator(
            contactModelRepository = contactModelRepository,
            fileService = fileService,
        )

        assertFailsWith<ProviderException.ContractViolation> {
            contactIterator.next()
        }
    }

    @Test
    fun `contacts are loaded lazily on the first next call and only once`() {
        val contactModel = createContactModel(identity = Identities.OTHER_1)
        val contactModelRepository = mockk<ContactModelRepository> {
            every { getAll() } returns listOf(contactModel)
        }
        val fileService = mockk<FileService> {
            every { getContactDefinedProfilePicture(any()) } returns null
            every { getUserDefinedProfilePicture(any()) } returns null
        }

        val contactIterator = ContactIterator(
            contactModelRepository = contactModelRepository,
            fileService = fileService,
        )

        verify(exactly = 0) { contactModelRepository.getAll() }

        contactIterator.next()
        contactIterator.next()
        contactIterator.next()
        verify(exactly = 1) { contactModelRepository.getAll() }
    }
}
