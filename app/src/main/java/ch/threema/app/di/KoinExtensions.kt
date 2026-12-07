package ch.threema.app.di

import kotlin.reflect.KProperty
import org.koin.core.component.KoinComponent
import org.koin.core.component.KoinScopeComponent
import org.koin.core.component.get
import org.koin.core.component.inject
import org.koin.core.parameter.ParametersDefinition
import org.koin.core.qualifier.Qualifier
import org.koin.dsl.module

/**
 * Get an instance of [T] from Koin if available, or null instead.
 */
inline fun <reified T : Any> KoinComponent.getOrNull(
    qualifier: Qualifier? = null,
    noinline parameters: ParametersDefinition? = null,
): T? =
    if (this is KoinScopeComponent) {
        scope.getOrNull(qualifier, parameters)
    } else {
        getKoin().getOrNull(qualifier, parameters)
    }

/**
 * Use this instead of [inject] in places where a dependency needs to be lazily evaluated but no reference should be kept to it, i.e.,
 * a new lookup should be made every time the dependency is accessed. This is mainly useful in long-lived components (e.g. singletons or long-running
 * background services) to access components that are only rarely used and could generally be very short-lived. If [inject] were used instead, these
 * components would be unnecessarily kept in memory for a long time.
 *
 * This is essentially a shorthand for
 *
 * ```kotlin
 * val myDependency: MyDependency
 *     get() = get()
 * ```
 */
inline fun <reified T : Any> KoinComponent.injectNonBinding(
    qualifier: Qualifier? = null,
    noinline parameters: ParametersDefinition? = null,
) = Delegate {
    get<T>(qualifier, parameters)
}

class Delegate<T>(val getValue: () -> T) {
    operator fun getValue(thisRef: Any?, property: KProperty<*>): T = getValue()
}

fun emptyModule() = module {
    // intentionally left empty
}
