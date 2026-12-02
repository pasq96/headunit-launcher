package com.pasq96.headunit

import android.app.Application
import com.pasq96.headunit.ui.LauncherHub

class HeadUnitApp : Application() {
    override fun onCreate() { super.onCreate(); com.pasq96.headunit.embed.Embedder.ensureFreeform(this) }

    val hub by lazy { LauncherHub(this) }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 10 = RUNNING_LOW and above, except 20 (UI hidden, not a memory problem): drop the idle adb sockets
        if (level >= 10 && level != 20) hub.trimMemory()
    }
}
