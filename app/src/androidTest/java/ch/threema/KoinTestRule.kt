package ch.threema

import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.core.module.Module

class KoinTestRule(
    private val modules: List<Module>,
) : TestWatcher() {
    override fun starting(description: Description) {
        loadKoinModules(modules)
    }

    override fun finished(description: Description) {
        unloadKoinModules(modules)
    }
}
