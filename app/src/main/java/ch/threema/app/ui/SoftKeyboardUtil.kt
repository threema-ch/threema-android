package ch.threema.app.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.preference.PreferenceManager
import ch.threema.app.R
import ch.threema.app.utils.ConfigUtils
import ch.threema.base.utils.getThreemaLogger

private val logger = getThreemaLogger("SoftKeyboardUtil")

class SoftKeyboardUtil
private constructor(
    private val appContext: Context,
) : DefaultLifecycleObserver {

    private val softKeyboardChangedListeners = mutableSetOf<OnSoftKeyboardChangedListener>()
    var isSoftKeyboardOpen: Boolean = false
        private set
    private var minEmojiPickerHeight = 0

    interface OnSoftKeyboardChangedListener {
        fun onKeyboardHidden() {}

        fun onKeyboardShown() {}
    }

    fun addOnSoftKeyboardChangedListener(listener: OnSoftKeyboardChangedListener) {
        softKeyboardChangedListeners.add(listener)
    }

    fun removeOnSoftKeyboardChangedListener(listener: OnSoftKeyboardChangedListener?) {
        softKeyboardChangedListeners.remove(listener)
    }

    fun onSoftKeyboardOpened(softKeyboardHeight: Int) {
        logger.debug("Soft keyboard open detected")

        if (!isSoftKeyboardOpen) {
            isSoftKeyboardOpen = true
            saveSoftKeyboardHeight(softKeyboardHeight)
            softKeyboardChangedListeners.toList().forEach(OnSoftKeyboardChangedListener::onKeyboardShown)
        }
    }

    fun onSoftKeyboardClosed() {
        logger.debug("Soft keyboard closed")

        if (isSoftKeyboardOpen) {
            isSoftKeyboardOpen = false
            softKeyboardChangedListeners.toList().forEach(OnSoftKeyboardChangedListener::onKeyboardHidden)
        }
    }

    fun runOnSoftKeyboardClose(runnable: Runnable) {
        if (isSoftKeyboardOpen) {
            addOnSoftKeyboardChangedListener(object : OnSoftKeyboardChangedListener {
                override fun onKeyboardHidden() {
                    removeOnSoftKeyboardChangedListener(this)
                    runnable.run()
                }
            })
        } else {
            runnable.run()
        }
    }

    fun runOnSoftKeyboardOpen(runnable: Runnable) {
        if (!isSoftKeyboardOpen) {
            addOnSoftKeyboardChangedListener(object : OnSoftKeyboardChangedListener {
                override fun onKeyboardShown() {
                    removeOnSoftKeyboardChangedListener(this)
                    runnable.run()
                }
            })
        } else {
            runnable.run()
        }
    }

    private fun saveSoftKeyboardHeight(softKeyboardHeight: Int) {
        PreferenceManager.getDefaultSharedPreferences(appContext).edit {
            if (ConfigUtils.isLandscape(appContext)) {
                putInt(LANDSCAPE_HEIGHT, softKeyboardHeight)
            } else {
                putInt(PORTRAIT_HEIGHT, softKeyboardHeight)
            }
        }
    }

    fun loadStoredSoftKeyboardHeight(): Int {
        val resources = appContext.resources
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(appContext)
        val isLandscape = ConfigUtils.isLandscape(appContext)
        val savedSoftKeyboardHeight = if (isLandscape) {
            sharedPreferences.getInt(LANDSCAPE_HEIGHT, resources.getDimensionPixelSize(R.dimen.default_emoji_picker_height_landscape))
        } else {
            sharedPreferences.getInt(PORTRAIT_HEIGHT, resources.getDimensionPixelSize(R.dimen.default_emoji_picker_height))
        }
        if (savedSoftKeyboardHeight < minEmojiPickerHeight) {
            return resources.getDimensionPixelSize(
                if (isLandscape) R.dimen.default_emoji_picker_height_landscape else R.dimen.default_emoji_picker_height,
            )
        }
        return savedSoftKeyboardHeight
    }

    override fun onCreate(owner: LifecycleOwner) {
        minEmojiPickerHeight = appContext.resources.getDimensionPixelSize(R.dimen.min_emoji_keyboard_height)
        softKeyboardChangedListeners.clear()
        isSoftKeyboardOpen = false
    }

    override fun onDestroy(owner: LifecycleOwner) {
        softKeyboardChangedListeners.clear()
    }

    companion object {
        private const val PORTRAIT_HEIGHT = "kbd_portrait_height"
        private const val LANDSCAPE_HEIGHT = "kbd_landscape_height"

        @JvmStatic
        fun createAndRegister(activity: ComponentActivity): SoftKeyboardUtil {
            val softKeyboardUtil = SoftKeyboardUtil(activity.applicationContext)
            activity.lifecycle.addObserver(softKeyboardUtil)
            activity.addOnConfigurationChangedListener {
                softKeyboardUtil.loadStoredSoftKeyboardHeight()
            }
            return softKeyboardUtil
        }
    }
}
