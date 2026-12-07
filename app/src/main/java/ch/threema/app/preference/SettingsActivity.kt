package ch.threema.app.preference

import android.content.Context
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import ch.threema.android.buildActivityIntent
import ch.threema.android.getSerializableExtraCompat
import ch.threema.app.R
import ch.threema.app.activities.ThreemaLegacyActivity
import ch.threema.app.utils.ConfigUtils
import ch.threema.app.utils.ConfigUtils.isTabletLayout
import ch.threema.app.utils.logScreenVisibility
import ch.threema.base.utils.getThreemaLogger

private val logger = getThreemaLogger("SettingsActivity")

class SettingsActivity : ThreemaLegacyActivity(), PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {
    init {
        logScreenVisibility(logger)
    }

    private val settingsSummaryFragment by lazy {
        SettingsSummaryFragment()
    }

    override fun initActivity(savedInstanceState: Bundle?) {
        setContentView(if (isTabletLayout()) R.layout.activity_settings_tablet else R.layout.activity_settings)

        if (isTabletLayout() && ConfigUtils.isTheDarkSide(this)) {
            findViewById<View>(R.id.settings_separator).visibility = View.INVISIBLE
        }

        if (savedInstanceState == null) {
            when (intent.getSerializableExtraCompat<InitialScreen>(EXTRA_INITIAL_SCREEN)) {
                InitialScreen.MEDIA -> showSpecificSettings(SettingsMediaFragment())
                InitialScreen.NOTIFICATIONS -> showSpecificSettings(SettingsNotificationsFragment())
                InitialScreen.SECURITY -> showSpecificSettings(SettingsSecurityFragment())
                null -> showDefaultSettings()
            }
        } else if (isTabletLayout()) {
            // Remove and recreate fragments on tablets because they are not attached to the activity anymore
            supportFragmentManager.fragments.forEach {
                supportFragmentManager.beginTransaction().remove(it).commit()
            }
            showDefaultSettings()
        }
    }

    /**
     * This is called if the settings should be displayed after the user opened the settings normally.
     * On phones, the headers are shown, whereas on tablet layouts the headers are shown on the left side and the privacy settings are shown on the right side.
     */
    private fun showDefaultSettings() {
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.settings, settingsSummaryFragment)
            .commit()

        // Show first preference screen (privacy) on the right side on tablets per default.
        if (isTabletLayout()) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings_detailed, SettingsPrivacyFragment())
                .commit()
        }
    }

    /**
     * This is called, when the settings must jump to a specific category. This is the case for the security settings when
     * marking a private chat when no lock mechanism is set.
     *
     * @param fragment the fragment that should be shown (directly)
     */
    private fun showSpecificSettings(fragment: Fragment) {
        // Show first preference screen (privacy) on the right side on tablets per default.
        if (isTabletLayout()) {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings, settingsSummaryFragment)
                .commit()

            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings_detailed, fragment)
                .commit()
        } else {
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.settings, fragment)
                .commit()
        }
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat,
        pref: Preference,
    ): Boolean {
        val fragmentClassName = pref.fragment
        if (fragmentClassName == null) {
            logger.error("Fragment should not be null")
            return false
        }
        val fragment = supportFragmentManager.fragmentFactory.instantiate(
            classLoader,
            fragmentClassName,
        )

        val layoutID = if (isTabletLayout()) R.id.settings_detailed else R.id.settings
        val transaction =
            if (isTabletLayout()) {
                supportFragmentManager
                    .beginTransaction()
                    .replace(layoutID, fragment)
            } else {
                supportFragmentManager
                    .beginTransaction()
                    .setCustomAnimations(
                        R.anim.slide_in_right_short,
                        R.anim.slide_out_left_short,
                        R.anim.slide_in_left_short,
                        R.anim.slide_out_right_short,
                    )
                    .replace(layoutID, fragment)
            }
        // On tablets there is no need to add the fragment to the back stack except for nested fragments (i.e. troubleshooting)
        if (!isTabletLayout() || fragment is SettingsAdvancedOptionsFragment) {
            transaction.addToBackStack(null)
        }
        transaction.commit()

        settingsSummaryFragment.selectActivePreference(pref.key)

        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                onBackPressed()
            }
        }
        return false
    }

    fun setActionBarTitle(@StringRes title: Int = R.string.menu_settings) {
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setTitle(title)
    }

    enum class InitialScreen {
        MEDIA,
        NOTIFICATIONS,
        SECURITY,
    }

    companion object {
        @JvmStatic
        @JvmOverloads
        fun createIntent(
            context: Context,
            initialScreen: InitialScreen? = null,
        ) = buildActivityIntent<SettingsActivity>(context) {
            if (initialScreen != null) {
                putExtra(EXTRA_INITIAL_SCREEN, initialScreen)
            }
        }

        const val EXTRA_INITIAL_SCREEN = "extra_initial_screen"
    }
}
