package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.toLibthreemaGroup
import ch.threema.app.services.FileService
import ch.threema.data.models.GroupModel
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.libthreema.GroupWithProfilePicture
import ch.threema.libthreema.ProviderException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import testdata.TestData.GroupIdentities
import testdata.TestData.createGroupModel

class GroupIteratorTest {

    @Test
    fun `next yields all groups in one batch and terminates`() {
        val groupModel1 = createGroupModel(groupIdentity = GroupIdentities.GROUP_1)
        val groupModel2 = createGroupModel(groupIdentity = GroupIdentities.GROUP_2)
        val groupModelRepository = mockk<GroupModelRepository> {
            every { getAll() } returns listOf(groupModel1, groupModel2)
        }
        val fileService = mockk<FileService> {
            every { getGroupProfilePictureBytes(any()) } returns null
        }

        val groupIterator = GroupIterator(
            groupModelRepository = groupModelRepository,
            fileService = fileService,
        )

        assertEquals(
            listOf(
                GroupWithProfilePicture(
                    group = groupModel1.data!!.toLibthreemaGroup(),
                    profilePicture = null,
                ),
                GroupWithProfilePicture(
                    group = groupModel2.data!!.toLibthreemaGroup(),
                    profilePicture = null,
                ),
            ),
            groupIterator.next(),
        )
        assertNull(groupIterator.next())
    }

    @Test
    fun `next throws a contract violation when a group has no data`() {
        val groupModel = createGroupModel(groupIdentity = GroupIdentities.GROUP_1)
        val groupModelWithoutData = mockk<GroupModel> {
            every { groupIdentity } returns GroupIdentities.GROUP_2
            every { data } returns null
        }
        val groupModelRepository = mockk<GroupModelRepository> {
            every { getAll() } returns listOf(groupModel, groupModelWithoutData)
        }
        val fileService = mockk<FileService>()

        val groupIterator = GroupIterator(
            groupModelRepository = groupModelRepository,
            fileService = fileService,
        )

        assertFailsWith<ProviderException.ContractViolation> {
            groupIterator.next()
        }
    }

    @Test
    fun `groups are loaded lazily on the first next call and only once`() {
        val groupModel = createGroupModel(groupIdentity = GroupIdentities.GROUP_1)
        val groupModelRepository = mockk<GroupModelRepository> {
            every { getAll() } returns listOf(groupModel)
        }
        val fileService = mockk<FileService> {
            every { getGroupProfilePictureBytes(any()) } returns null
        }

        val groupIterator = GroupIterator(
            groupModelRepository = groupModelRepository,
            fileService = fileService,
        )

        verify(exactly = 0) { groupModelRepository.getAll() }

        groupIterator.next()
        groupIterator.next()
        groupIterator.next()
        verify(exactly = 1) { groupModelRepository.getAll() }
    }
}
