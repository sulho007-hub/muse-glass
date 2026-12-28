package com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables

import android.content.Context
import android.util.Log
import com.meta.wearable.dat.core.Wearables

/**
 * One-time Meta Wearables DAT SDK initializer. SDK APIs (device selectors,
 * registration, sessions) throw NOT_INITIALIZED if called before init, so
 * every glasses path goes through here first. Never throws outward.
 */
object WearablesInit {
    private const val TAG = "WearablesInit"

    @Volatile private var initialized = false

    val isInitialized: Boolean get() = initialized

    fun ensure(context: Context): Boolean {
        if (initialized) return true
        synchronized(this) {
            if (initialized) return true
            return try {
                Wearables.initialize(context.applicationContext)
                initialized = true
                Log.i(TAG, "Wearables SDK initialized")
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Wearables SDK init failed: ${t.javaClass.simpleName}: ${t.message}", t)
                false
            }
        }
    }
}
