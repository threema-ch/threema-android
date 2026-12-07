package ch.threema.app.compose.common

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import ch.threema.app.services.ActivityService
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun InhibitAppLock(enabled: Boolean = true) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(enabled, activity) {
        while (isActive) {
            ActivityService.activityUserInteract(activity)
            delay(20.seconds)
        }
    }
}
