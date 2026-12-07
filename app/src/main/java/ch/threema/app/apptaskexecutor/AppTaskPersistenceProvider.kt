package ch.threema.app.apptaskexecutor

import ch.threema.app.startup.awaitAppReady
import ch.threema.storage.factories.AppTaskPersistenceFactory

class AppTaskPersistenceProvider(
    private val appTaskPersistenceFactory: AppTaskPersistenceFactory,
) {
    suspend fun getAppTaskPersistence(): AppTaskPersistence {
        awaitAppReady()
        return DatabaseAppTaskPersistence(appTaskPersistenceFactory)
    }
}
