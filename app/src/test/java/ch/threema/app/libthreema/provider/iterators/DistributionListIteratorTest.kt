package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.DistributionListModelConverter
import ch.threema.app.services.DistributionListService
import ch.threema.libthreema.DistributionList as LibthreemaDistributionList
import ch.threema.storage.models.DistributionListModel
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DistributionListIteratorTest {

    @Test
    fun `next yields all distribution lists sorted by id in one batch and terminates`() {
        val distributionListModel1 = mockk<DistributionListModel> { every { id } returns 1L }
        val distributionListModel2 = mockk<DistributionListModel> { every { id } returns 2L }
        val distributionListModel3 = mockk<DistributionListModel> { every { id } returns 3L }
        val libthreemaDistributionList1 = mockk<LibthreemaDistributionList>()
        val libthreemaDistributionList2 = mockk<LibthreemaDistributionList>()
        val libthreemaDistributionList3 = mockk<LibthreemaDistributionList>()
        val distributionListService = mockk<DistributionListService> {
            every { getAllNonAdHocIds() } returns setOf(3L, 1L, 2L)
            every { getByIds(listOf(1L, 2L, 3L)) } returns listOf(
                distributionListModel2,
                distributionListModel3,
                distributionListModel1,
            )
        }
        val distributionListModelConverter = mockk<DistributionListModelConverter> {
            every { toLibthreemaDistributionList(distributionListModel1) } returns libthreemaDistributionList1
            every { toLibthreemaDistributionList(distributionListModel2) } returns libthreemaDistributionList2
            every { toLibthreemaDistributionList(distributionListModel3) } returns libthreemaDistributionList3
        }

        val distributionListIterator = DistributionListIterator(
            distributionListService = distributionListService,
            distributionListModelConverter = distributionListModelConverter,
        )

        assertEquals(
            listOf(
                libthreemaDistributionList1,
                libthreemaDistributionList2,
                libthreemaDistributionList3,
            ),
            distributionListIterator.next(),
        )
        assertNull(distributionListIterator.next())
    }

    @Test
    fun `next returns null immediately if there are no distribution lists`() {
        val distributionListService = mockk<DistributionListService> {
            every { getAllNonAdHocIds() } returns emptySet()
            every { getByIds(emptyList()) } returns emptyList()
        }
        val distributionListModelConverter = mockk<DistributionListModelConverter>()

        val distributionListIterator = DistributionListIterator(
            distributionListService = distributionListService,
            distributionListModelConverter = distributionListModelConverter,
        )

        assertNull(distributionListIterator.next())
    }
}
