package ch.threema.app.activities

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import ch.threema.android.context
import ch.threema.app.R
import ch.threema.app.startup.AppStartupActivity
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.app.ui.InsetSides.Companion.ltr
import ch.threema.app.ui.applyDeviceInsetsAsPadding
import ch.threema.app.utils.ConnectionIndicatorUtil
import ch.threema.common.waitAtMost
import ch.threema.domain.protocol.connection.ServerConnection
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * The base class for activities with non-Compose UI.
 *
 * This provides the following base functionality:
 * - App readiness is checked. If the app is not ready at the time the activity is created, instantiation is delayed. This may not always be possible
 *   or work reliably. In particular, extra care needs to be taken when overriding public methods from [AppCompatActivity], such as [onStart] or
 *   [onNewIntent], as they might be called *before* the activity is ready. Since this situation is expected to be very rare, it may be acceptable
 *   to just finish the activity in those cases.
 * - The app bar is set up, if the layout includes one
 * - The connection indicator is set up, if the layout includes one
 * - A back handler is registered, if the activity implements [BackPressHandler]
 * - Device insets are applied
 *
 * New activities should not extend this class. Instead, [ThreemaActivity] should be used.
 *
 * @see ThreemaActivity
 */
@Deprecated("New activities should not extend this class. Instead, [ThreemaActivity] or [AppCompatActivity] should be used.")
abstract class ThreemaLegacyActivity : ThreemaActivity() {

    private val appStartupMonitor: AppStartupMonitor by inject()
    private val serverConnection: ServerConnection by inject()
    private val connectionIndicatorUtil: ConnectionIndicatorUtil by inject()

    var toolbar: Toolbar? = null
    protected var appBarLayout: AppBarLayout? = null
        private set
    protected var connectionIndicator: View? = null
        private set

    protected var isAppReady = false
        private set

    final override fun onCreate(savedInstanceState: Bundle?) {
        isAppReady = appStartupMonitor.isReady()
        if (!isAppReady) {
            val splashScreen = installSplashScreen()
            splashScreen.setKeepOnScreenCondition { !isAppReady }
        }
        super.onCreate(savedInstanceState)
        if (isFinishing) {
            return
        }

        if (isAppReady) {
            onAppReady(savedInstanceState)
        } else {
            lifecycleScope.launch {
                waitAtMost(3.seconds) {
                    appStartupMonitor.awaitAll()
                }
                if (!isFinishing) {
                    if (!appStartupMonitor.isReady()) {
                        startActivity(AppStartupActivity.createIntent(context, intent))
                        finish()
                    } else {
                        isAppReady = true
                        onAppReady(savedInstanceState)
                    }
                }
            }
        }
    }

    private fun onAppReady(savedInstanceState: Bundle?) {
        if (this is BackPressHandler) {
            onBackPressedDispatcher.addCallback(
                this,
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        this@ThreemaLegacyActivity.handleOnBackPressed()
                    }
                },
            )
        }

        initActivity(savedInstanceState)
        if (isFinishing) {
            return
        }
        handleDeviceInsets()
    }

    /**
     * Called from onCreate once the app is ready
     *
     * @param savedInstanceState the bundle provided to onCreate()
     */
    protected abstract fun initActivity(savedInstanceState: Bundle?)

    override fun setContentView(layoutResID: Int) {
        super.setContentView(layoutResID)

        appBarLayout = findViewById(R.id.appbar)

        toolbar = findViewById<Toolbar>(R.id.toolbar)
            ?.also { toolbar ->
                setSupportActionBar(toolbar)
            }

        appBarLayout?.findViewById<MaterialToolbar?>(R.id.material_toolbar)?.setNavigationContentDescription(R.string.abc_action_bar_up_description)

        setUpConnectionIndicator()
    }

    private fun setUpConnectionIndicator() {
        connectionIndicator = findViewById(R.id.connection_indicator)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                serverConnection.watchConnectionState().collect { connectionState ->
                    connectionIndicator?.let { connectionIndicator ->
                        connectionIndicatorUtil.updateConnectionIndicator(connectionIndicator, connectionState)
                    }
                }
            }
        }
    }

    /**
     * Applies left, top and right device insets padding to the AppBarLayout `R.id.appbar` if present.
     */
    protected open fun handleDeviceInsets() {
        appBarLayout?.applyDeviceInsetsAsPadding(ltr())
    }

    override fun onStop() {
        super.onStop()
        if (!isAppReady) {
            finish()
        }
    }
}
