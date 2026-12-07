package ch.threema.app.poll

import ch.threema.app.eventbus.GlobalEventFlows
import ch.threema.app.eventbus.events.GroupEvent
import ch.threema.app.monitors.AppReadinessDependentMonitor
import ch.threema.app.services.GroupService
import ch.threema.app.services.poll.PollService
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.domain.types.Identity

class PollVoteRemovalMonitor(
    appStartupMonitor: AppStartupMonitor,
    private val globalEventFlows: GlobalEventFlows,
    private val groupService: GroupService,
    private val pollService: PollService,
) : AppReadinessDependentMonitor("PollVoteRemovalMonitor", appStartupMonitor) {

    override suspend fun runWhenAppReady() {
        globalEventFlows.groups.collect { event ->
            when (event) {
                is GroupEvent.MemberKicked -> removeVotes(event.groupIdentity, event.identity)
                is GroupEvent.MemberLeft -> removeVotes(event.groupIdentity, event.identity)
                is GroupEvent.GroupProfilePictureUpdated,
                is GroupEvent.GroupRemoved,
                is GroupEvent.GroupRenamed,
                is GroupEvent.GroupStateChanged,
                is GroupEvent.GroupUpdated,
                is GroupEvent.NewGroup,
                is GroupEvent.NewMember,
                is GroupEvent.UserLeftGroup,
                -> Unit
            }
        }
    }

    private fun removeVotes(groupIdentity: GroupIdentity, identity: Identity) {
        val receiver = groupService.createReceiver(groupIdentity) ?: return
        pollService.removeVotes(receiver, identity.value)
    }
}
