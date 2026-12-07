package ch.threema.app.tasks

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory

val tasksFeatureModule = module {
    factory<TaskCreator>()
}
