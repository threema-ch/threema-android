package ch.threema.app.tasks

import ch.threema.domain.models.MessageId
import ch.threema.domain.protocol.csp.messages.voip.VoipICECandidatesData
import ch.threema.domain.protocol.csp.messages.voip.VoipICECandidatesMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.types.IdentityString
import java.time.Instant

class OutgoingVoipICECandidateMessageTask(
    private val voipICECandidatesData: VoipICECandidatesData,
    private val toIdentity: IdentityString,
) : OutgoingCspMessageTask<Unit>() {
    override val type: String = "OutgoingVoipICECandidateMessageTask"

    override val shortLogInfo: String = "cid=${voipICECandidatesData.callId}"

    override suspend fun runSendingSteps(handle: ActiveTaskCodec) {
        val message = VoipICECandidatesMessage()
        message.data = voipICECandidatesData

        sendContactMessage(
            message = message,
            messageModel = null,
            toIdentity = toIdentity,
            messageId = MessageId.random(),
            createdAt = Instant.now(),
            handle = handle,
        )
    }

    // We do not need to persist this message
    override fun serialize(): SerializableTaskData? = null
}
