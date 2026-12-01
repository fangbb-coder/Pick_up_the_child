package com.fbb.pickup

import android.app.Application
import com.fbb.pickup.data.Store
import com.fbb.pickup.diag.CrashLog
import com.fbb.pickup.engine.Engine

class PickupApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Engine.init(Store(this))
    }
}
