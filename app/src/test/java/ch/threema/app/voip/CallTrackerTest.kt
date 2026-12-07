package ch.threema.app.voip

import ch.threema.app.startup.AppStartupMonitor
import ch.threema.app.test.mockAppReady
import ch.threema.common.minus
import ch.threema.common.plus
import ch.threema.data.datatypes.CallInitiator
import ch.threema.data.datatypes.CallMessageEvent
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.data.datatypes.CallOutcome
import ch.threema.data.datatypes.CallRecord
import ch.threema.data.datatypes.CallTimeouts
import ch.threema.data.models.CallRecordDataFactory
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.storage.DbCallRecord
import ch.threema.storage.factories.CallRecordFactory
import ch.threema.testhelpers.TestTimeProvider
import io.mockk.Runs
import io.mockk.andThenJust
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import testdata.TestData

class CallTrackerTest {

    private val callRecordFactory = mockk<CallRecordFactory>()
    private val contactModelRepository = mockk<ContactModelRepository>()
    private val voipStatusMessageWriter = mockk<VoipStatusMessageWriter>(relaxed = true)
    private val timeProvider = TestTimeProvider()
    private val appStartupMonitorMock: AppStartupMonitor = mockAppReady()
    private val tracker = CallTracker(appStartupMonitorMock, callRecordFactory, contactModelRepository, voipStatusMessageWriter, timeProvider)
    private val peerIdentity = TestData.Identities.OTHER_1.value

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val t1 = t0 + 1.seconds

    @Test
    fun `an event is recorded if a contact with the peer identity exists`() = runTest {
        every { contactModelRepository.existsByIdentity(peerIdentity) } returns true
        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns null
        every { callRecordFactory.createOrUpdate(any()) } just Runs

        tracker.record(CallMessageEvent.Offer(CALL_ID, peerIdentity, t0), CallMessageOrigin.RECEIVED)

        verify(exactly = 1) { callRecordFactory.createOrUpdate(any()) }
        coVerify(exactly = 0) { voipStatusMessageWriter.write(any(), any()) }
    }

    @Test
    fun `an event is not recorded if no contact with the peer identity exists`() = runTest {
        every { contactModelRepository.existsByIdentity(peerIdentity) } returns false

        tracker.record(CallMessageEvent.Offer(CALL_ID, peerIdentity, t0), CallMessageOrigin.RECEIVED)

        verify(exactly = 0) { callRecordFactory.read(any(), any()) }
        verify(exactly = 0) { callRecordFactory.createOrUpdate(any()) }
        coVerify(exactly = 0) { voipStatusMessageWriter.write(any(), any()) }
    }

    @Test
    fun `hasOpenCallFor returns true if an open call with the identity exists`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(createDbRecord(initiator = CallInitiator.PEER))

        assertTrue(tracker.hasOpenCallFor(peerIdentity))
    }

    @Test
    fun `hasOpenCallFor returns false if no open call with the identity exists`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(
            createDbRecord(initiator = CallInitiator.PEER, peerIdentity = TestData.Identities.OTHER_2.value),
        )

        assertFalse(tracker.hasOpenCallFor(peerIdentity))
    }

    @Test
    fun `canBeAnswered returns true if the call is still offered or ringing`() = runTest {
        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns createDbRecord(initiator = CallInitiator.PEER)

        assertTrue(tracker.canBeAnswered(CALL_ID, peerIdentity))

        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns createDbRecord(initiator = CallInitiator.PEER, ringingAt = t1)

        assertTrue(tracker.canBeAnswered(CALL_ID, peerIdentity))
    }

    @Test
    fun `canBeAnswered returns false if the call was accepted`() = runTest {
        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns createDbRecord(answeredAt = t1)

        assertFalse(tracker.canBeAnswered(CALL_ID, peerIdentity))
    }

    @Test
    fun `canBeAnswered returns false if the call was rejected`() = runTest {
        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns createDbRecord(outcome = CallOutcome.REJECTED)

        assertFalse(tracker.canBeAnswered(CALL_ID, peerIdentity))
    }

    @Test
    fun `canBeAnswered returns false if the call was ended by the caller`() = runTest {
        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns createDbRecord(initiator = CallInitiator.PEER, outcome = CallOutcome.MISSED)

        assertFalse(tracker.canBeAnswered(CALL_ID, peerIdentity))
    }

    @Test
    fun `canBeAnswered returns false if no call with the id and identity exists`() = runTest {
        every { callRecordFactory.read(CALL_ID, peerIdentity) } returns null

        assertFalse(tracker.canBeAnswered(CALL_ID, peerIdentity))
    }

    @Test
    fun `an overdue incoming call is closed as missed and its status message is dated at the timeout`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(createDbRecord(initiator = CallInitiator.PEER))
        every { callRecordFactory.createOrUpdate(any()) } just Runs
        timeProvider.set(t0 + 90.seconds)
        tracker.expireOverdueCalls()

        val captured = slot<DbCallRecord>()
        verify(exactly = 1) { callRecordFactory.createOrUpdate(capture(captured)) }
        assertEquals(CallOutcome.MISSED.serializedValue, captured.captured.outcome)
        coVerify(exactly = 1) { voipStatusMessageWriter.write(any(), t0 + 60.seconds) }
    }

    @Test
    fun `an overdue outgoing call is closed as ended and its status message is dated at the ringing timeout`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(createDbRecord(initiator = CallInitiator.ME, ringingAt = t1))
        every { callRecordFactory.createOrUpdate(any()) } just Runs
        timeProvider.set(t1 + 80.seconds)
        tracker.expireOverdueCalls()

        val captured = slot<DbCallRecord>()
        verify(exactly = 1) { callRecordFactory.createOrUpdate(capture(captured)) }
        assertEquals(CallOutcome.ENDED.serializedValue, captured.captured.outcome)
        coVerify(exactly = 1) { voipStatusMessageWriter.write(any(), t1 + 50.seconds) }
    }

    @Test
    fun `an error expiring one call does not prevent the expiry of the other calls`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(
            createDbRecord(callId = 1L, initiator = CallInitiator.PEER),
            createDbRecord(callId = 2L, initiator = CallInitiator.PEER),
        )
        every { callRecordFactory.createOrUpdate(any()) } throws IllegalStateException("could not write") andThenJust Runs
        timeProvider.set(t0 + 90.seconds)
        tracker.expireOverdueCalls()

        verify(exactly = 2) { callRecordFactory.createOrUpdate(any()) }
        coVerify(exactly = 1) { voipStatusMessageWriter.write(any(), any()) }
    }

    @Test
    fun `a call that is not expired yet is not touched`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(createDbRecord(initiator = CallInitiator.PEER))
        timeProvider.set(t0 + 89.seconds)
        tracker.expireOverdueCalls()

        verify(exactly = 0) { callRecordFactory.createOrUpdate(any()) }
        coVerify(exactly = 0) { voipStatusMessageWriter.write(any(), any()) }
    }

    @Test
    fun `a call that never expires is not touched`() = runTest {
        every { callRecordFactory.readOpen() } returns listOf(
            createDbRecord(initiator = CallInitiator.UNKNOWN),
            createDbRecord(initiator = CallInitiator.PEER, answeredAt = t1),
        )
        timeProvider.set(t1)
        tracker.expireOverdueCalls()

        verify(exactly = 0) { callRecordFactory.createOrUpdate(any()) }
        coVerify(exactly = 0) { voipStatusMessageWriter.write(any(), any()) }
    }

    @Test
    fun `pruneOldCalls deletes all calls older than the retention period`() = runTest {
        every { callRecordFactory.deleteOlderThan(any()) } returns 5
        timeProvider.set(t0)

        tracker.pruneOldCalls()

        verify { callRecordFactory.deleteOlderThan(t0 - CallTimeouts.retention) }
    }

    @Test
    fun `pruneOldCalls swallows factory errors`() = runTest {
        every { callRecordFactory.deleteOlderThan(any()) } throws IllegalStateException("could not delete")
        timeProvider.set(t0)

        tracker.pruneOldCalls()
    }

    private fun createDbRecord(
        callId: Long = CALL_ID,
        peerIdentity: String = this.peerIdentity,
        initiator: CallInitiator = CallInitiator.UNKNOWN,
        ringingAt: Instant? = null,
        answeredAt: Instant? = null,
        outcome: CallOutcome? = null,
    ) = CallRecordDataFactory.toDbType(
        CallRecord(
            callId = callId,
            peerIdentity = peerIdentity,
            date = t0,
            initiator = initiator,
            ringingAt = ringingAt,
            answeredAt = answeredAt,
            outcome = outcome,
        ),
    )

    companion object {
        private const val CALL_ID = 42L
    }
}
