package com.meta.wearable.dat.externalsampleapps.cameraaccess

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesInit
import kotlinx.coroutines.CompletableDeferred

/**
 * Transparent helper activity for the DAT permission request. The
 * Wearables.RequestPermissionContract is only created after the SDK is
 * initialized, and registerForActivityResult must run before the activity
 * starts, so it is registered here in onCreate.
 */
class PermissionRequestActivity : ComponentActivity() {

  companion object {
    @Volatile private var pending: CompletableDeferred<PermissionStatus>? = null
    @Volatile private var pendingPermission: Permission? = null

    /** Call only after SDK init. Returns Denied on failure or cancel. */
    suspend fun request(context: Context, permission: Permission): PermissionStatus {
      if (!WearablesInit.ensure(context)) return PermissionStatus.Denied
      val deferred = CompletableDeferred<PermissionStatus>()
      pending = deferred
      pendingPermission = permission
      val intent = Intent(context, PermissionRequestActivity::class.java)
      val launched = runCatching { context.startActivity(intent) }.isSuccess
      if (!launched) {
        pending = null
        return PermissionStatus.Denied
      }
      return try {
        deferred.await()
      } finally {
        if (pending === deferred) pending = null
      }
    }

    private fun complete(status: PermissionStatus) {
      pending?.complete(status)
      pending = null
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val permission = pendingPermission
    if (permission == null || !WearablesInit.ensure(this)) {
      complete(PermissionStatus.Denied)
      finish()
      return
    }
    val launcher =
        runCatching {
              registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
                complete(result.getOrDefault(PermissionStatus.Denied))
                finish()
              }
            }
            .getOrElse {
              complete(PermissionStatus.Denied)
              finish()
              return
            }
    runCatching { launcher.launch(permission) }
        .onFailure { complete(PermissionStatus.Denied) }
  }

  override fun onDestroy() {
    if (isFinishing) complete(PermissionStatus.Denied)
    super.onDestroy()
  }
}
