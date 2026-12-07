package ch.threema.app

import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import ch.threema.app.utils.PushUtil
import io.mockk.every
import io.mockk.just
import io.mockk.mockkStatic
import io.mockk.runs

@Suppress("unused")
class ThreemaTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        disablePushUtil()
    }

    private fun disablePushUtil() {
        mockkStatic(PushUtil::class)
        every { PushUtil.enqueuePushTokenUpdate(any(), any(), any()) } just runs
        every { PushUtil.sendTokenToServer(any(), any()) } just runs
    }

    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, ThreemaApplication::class.java.name, context)
}
