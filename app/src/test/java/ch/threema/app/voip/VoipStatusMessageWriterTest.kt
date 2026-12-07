package ch.threema.app.voip

import ch.threema.app.services.ContactService
import ch.threema.app.services.MessageService
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.CallInitiator
import ch.threema.data.datatypes.CallOutcome
import ch.threema.data.datatypes.CallRecord
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.storage.models.data.status.VoipStatusDataModel
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import testdata.TestData

class VoipStatusMessageWriterTest {

    private val closureDate = Instant.parse("2026-01-01T00:00:00Z")
    private val peerIdentity = TestData.Identities.OTHER_1.value
    private val appStartupMonitorMock: AppStartupMonitor = mockk {
        coEvery { awaitAll() } just Runs
    }

    @Test
    fun `an open record has no status message`() {
        assertNull(deriveStatusMessageParameters(initiator = CallInitiator.ME, outcome = null))
    }

    @Test
    fun `an ended answered outgoing call is finished with the duration since the accept`() {
        val params = deriveStatusMessageParameters(CallInitiator.ME, closureDate.minusSeconds(30), CallOutcome.ENDED)
        assertNotNull(params)
        assertEquals(VoipStatusDataModel.FINISHED, params.status.status)
        assertEquals(CALL_ID, params.status.callId)
        assertEquals(30.seconds, params.status.duration)
        assertTrue(params.isOutbox)
        assertTrue(params.isRead)
    }

    @Test
    fun `an ended answered incoming call is finished in the inbox`() {
        val params = deriveStatusMessageParameters(CallInitiator.PEER, closureDate.minusSeconds(30), CallOutcome.ENDED)
        assertNotNull(params)
        assertEquals(VoipStatusDataModel.FINISHED, params.status.status)
        assertEquals(30.seconds, params.status.duration)
        assertFalse(params.isOutbox)
        assertTrue(params.isRead)
    }

    @Test
    fun `an ended unanswered outgoing call is aborted`() {
        val params = deriveStatusMessageParameters(CallInitiator.ME, outcome = CallOutcome.ENDED)
        assertNotNull(params)
        assertEquals(VoipStatusDataModel.ABORTED, params.status.status)
        assertTrue(params.isOutbox)
        assertTrue(params.isRead)
    }

    @Test
    fun `an ended answered call with a non-positive duration is aborted`() {
        val params = deriveStatusMessageParameters(CallInitiator.ME, closureDate, CallOutcome.ENDED)
        assertNotNull(params)
        assertEquals(VoipStatusDataModel.ABORTED, params.status.status)
    }

    @Test
    fun `a missed call is missed in the inbox and unread`() {
        val params = deriveStatusMessageParameters(CallInitiator.PEER, outcome = CallOutcome.MISSED)
        assertNotNull(params)
        assertEquals(VoipStatusDataModel.MISSED, params.status.status)
        assertEquals(CALL_ID, params.status.callId)
        assertEquals(closureDate, params.status.instant)
        assertFalse(params.isOutbox)
        assertFalse(params.isRead)
    }

    @Test
    fun `a rejected call is rejected and read, the outbox depends on the initiator`() {
        val outgoing = deriveStatusMessageParameters(CallInitiator.ME, outcome = CallOutcome.REJECTED)
        assertNotNull(outgoing)
        assertEquals(VoipStatusDataModel.createRejected(CALL_ID, VoipCallAnswerData.RejectReason.REJECTED), outgoing.status)
        assertTrue(outgoing.isOutbox)
        assertTrue(outgoing.isRead)

        val incoming = deriveStatusMessageParameters(CallInitiator.PEER, outcome = CallOutcome.REJECTED)
        assertNotNull(incoming)
        assertEquals(VoipStatusDataModel.REJECTED, incoming.status.status)
        assertFalse(incoming.isOutbox)
        assertTrue(incoming.isRead)
    }

    @Test
    fun `a timed-out call is rejected and unread if outgoing, otherwise missed`() {
        val outgoing = deriveStatusMessageParameters(CallInitiator.ME, outcome = CallOutcome.REJECTED_TIMEOUT)
        assertNotNull(outgoing)
        assertEquals(VoipStatusDataModel.REJECTED, outgoing.status.status)
        assertEquals(VoipCallAnswerData.RejectReason.TIMEOUT, outgoing.status.reason)
        assertTrue(outgoing.isOutbox)
        assertFalse(outgoing.isRead)

        val incoming = deriveStatusMessageParameters(CallInitiator.PEER, outcome = CallOutcome.REJECTED_TIMEOUT)
        assertNotNull(incoming)
        assertEquals(VoipStatusDataModel.MISSED, incoming.status.status)
        assertFalse(incoming.isOutbox)
        assertFalse(incoming.isRead)
    }

    @Test
    fun `a call with unknown rejection reason is rejected and read if outgoing, otherwise missed`() {
        val outgoing = deriveStatusMessageParameters(CallInitiator.ME, outcome = CallOutcome.REJECTED_UNKNOWN)
        assertNotNull(outgoing)
        assertEquals(VoipStatusDataModel.REJECTED, outgoing.status.status)
        assertEquals(VoipCallAnswerData.RejectReason.UNKNOWN, outgoing.status.reason)
        assertTrue(outgoing.isOutbox)
        assertTrue(outgoing.isRead)

        val incoming = deriveStatusMessageParameters(CallInitiator.PEER, outcome = CallOutcome.REJECTED_UNKNOWN)
        assertNotNull(incoming)
        assertEquals(VoipStatusDataModel.MISSED, incoming.status.status)
        assertFalse(incoming.isOutbox)
        assertFalse(incoming.isRead)
    }

    @Test
    fun `write does nothing if no contact with the peer identity exists`() = runTest {
        val contactService = mockk<ContactService>()
        val messageService = mockk<MessageService>()
        val identityProvider = mockk<IdentityProvider>()
        every { identityProvider.getIdentityString() } returns TestData.Identities.ME.value
        every { contactService.createReceiver(peerIdentity) } returns null
        val writer = VoipStatusMessageWriter(appStartupMonitorMock, contactService, identityProvider, messageService)

        writer.write(createRecord(outcome = CallOutcome.MISSED), closureDate)

        verify(exactly = 0) { messageService.createVoipStatus(any(), any(), any(), any()) }
    }

    private fun createRecord(
        initiator: CallInitiator = CallInitiator.ME,
        answeredAt: Instant? = null,
        outcome: CallOutcome? = null,
    ) = CallRecord(
        callId = CALL_ID,
        peerIdentity = peerIdentity,
        date = closureDate,
        initiator = initiator,
        ringingAt = null,
        answeredAt = answeredAt,
        outcome = outcome,
    )

    private fun deriveStatusMessageParameters(initiator: CallInitiator, answeredAt: Instant? = null, outcome: CallOutcome? = null) =
        createRecord(initiator, answeredAt, outcome).deriveVoipStatusMessageParameters(closureDate)

    companion object {
        private const val CALL_ID = 42L
    }
}
