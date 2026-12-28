/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.meta.wearable.dat.externalsampleapps.cameraaccess

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.CAMERA
import android.Manifest.permission.RECORD_AUDIO
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.ui.CameraAccessScaffold
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesInit
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {
  companion object {
    // Runtime permissions only: legacy BLUETOOTH and INTERNET are install-time
    // grants that the runtime dialog reports as "denied" on modern Android,
    // which made an all-of-them check fail on every launch.
    val PERMISSIONS: Array<String> = arrayOf(
        BLUETOOTH_CONNECT, RECORD_AUDIO, CAMERA,
    )
  }

  val viewModel: WearablesViewModel by viewModels()

  private val permissionMutex = Mutex()
  private var runtimePermissionLauncher: ActivityResultLauncher<Array<String>>? = null
  private var onPermissionsGranted: (() -> Unit)? = null

  suspend fun requestWearablesPermission(permission: Permission): PermissionStatus {
    return permissionMutex.withLock {
      PermissionRequestActivity.request(this, permission)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    // Initialize settings with app context
    SettingsManager.init(this)

    // Keep screen on while streaming
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    runCatching {
      runtimePermissionLauncher =
          registerForActivityResult(RequestMultiplePermissions()) { permissionsResult ->
            val missing = PERMISSIONS.filter { permissionsResult[it] == false }
            // 권한 하나가 거부돼도 안경 모니터링은 반드시 시작한다.
            // 예전에는 여기서 멈춰 hasActiveDevice가 영원히 false였고
            // 스트리밍 버튼이 처음부터 죽어 있었다.
            onPermissionsGranted?.invoke()
            if (missing.isNotEmpty()) {
              viewModel.setRecentError(
                  "권한이 필요합니다: " + missing.joinToString { it.substringAfterLast('.') }
              )
            }
          }
    }

    checkPermissions {
      // Initialize the DAT SDK once the permissions are granted.
      if (WearablesInit.ensure(this)) {
        viewModel.startMonitoring()
      } else {
        viewModel.setRecentError("안경 SDK 초기화에 실패했습니다.")
      }
    }

    setContent {
      CameraAccessScaffold(
          viewModel = viewModel,
          onRequestWearablesPermission = ::requestWearablesPermission,
      )
    }
  }

  override fun onResume() {
    super.onResume()
    // 설정에서 권한을 켜고 돌아온 경우, Meta AI 앱에서 안경을 깨우고
    // 돌아온 경우 모두 여기서 모니터링을 다시 붙인다.
    if (WearablesInit.ensure(this)) {
      viewModel.startMonitoring()
      viewModel.retryDeviceSearch()
    }
  }

  fun checkPermissions(onGranted: () -> Unit) {
    onPermissionsGranted = onGranted
    val launcher = runtimePermissionLauncher
    if (launcher == null) {
      onGranted()
      return
    }
    runCatching { launcher.launch(PERMISSIONS) }.onFailure { onGranted() }
  }
}
