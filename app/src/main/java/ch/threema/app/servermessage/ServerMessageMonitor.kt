package ch.threema.app.servermessage

import ch.threema.app.monitors.Monitor
import ch.threema.app.services.notification.NotificationService
import ch.threema.data.repositories.ServerMessageModelRepository

class ServerMessageMonitor(
    private val serverMessageModelRepository: ServerMessageModelRepository,
    private val notificationService: NotificationService,
) : Monitor("ServerMessageMonitor") {

    override suspend fun run() {
        serverMessageModelRepository.watchNewServerMessages().collect {
            notificationService.showServerMessageNotification()
        }
    }
}
