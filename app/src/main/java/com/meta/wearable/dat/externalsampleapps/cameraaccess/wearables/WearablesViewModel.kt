/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

// WearablesViewModel - Core DAT SDK Integration
//
// This ViewModel demonstrates the core DAT API patterns for:
// - Device registration and unregistration using the DAT SDK
// - Permission management for wearable devices
// - Device discovery and state management
// - Integration with MockDeviceKit for testing

package com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables

import android.app.Activity
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.core.selectors.SpecificDeviceSelector
import com.meta.wearable.dat.core.types.LinkState
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionError
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class WearablesViewModel(application: Application) : AndroidViewModel(application) {
  companion object {
    private const val TAG = "WearablesViewModel"
  }

  private val _uiState = MutableStateFlow(WearablesUiState())
  val uiState: StateFlow<WearablesUiState> = _uiState.asStateFlow()

  // 기기 선택자는 SDK 초기화 뒤에만 만들 수 있다(초기화 전 생성 시
  // NOT_INITIALIZED 예외). 그래서 처음 쓸 때 만들고, 그 전에 초기화를 보장한다.
  // 자동 선택이 활성 안경을 못 고르면 사용자가 직접 고른 기기로 바꿀 수 있게
  // 선택자를 교체 가능하게 둔다. 스트리밍 시작 시점에 이 값을 다시 읽는다.
  private var selectorInstance: DeviceSelector? = null
  val deviceSelector: DeviceSelector
    get() {
      WearablesInit.ensure(getApplication())
      return selectorInstance ?: AutoDeviceSelector().also { selectorInstance = it }
    }
  private var deviceSelectorJob: Job? = null

  private var monitoringStarted = false
  private val deviceMonitoringJobs = mutableMapOf<DeviceIdentifier, Job>()

  fun startMonitoring() {
    if (monitoringStarted) {
      return
    }
    if (!WearablesInit.ensure(getApplication())) {
      setRecentError("안경 연결을 시작하지 못했습니다. 진단 정보를 확인해 주세요.")
      return
    }
    monitoringStarted = true

    subscribeActiveDevice()

    // This allows the app to react to registration changes (registered, unregistered, etc.)
    viewModelScope.launch {
      Wearables.registrationState.collect { value ->
        val previousState = _uiState.value.registrationState
        val showGettingStartedSheet =
            value == RegistrationState.REGISTERED && previousState == RegistrationState.REGISTERING
        _uiState.update {
          it.copy(registrationState = value, isGettingStartedSheetVisible = showGettingStartedSheet)
        }
      }
    }
    // This automatically updates when devices are discovered, connected, or disconnected
    viewModelScope.launch {
      Wearables.devices.collect { value ->
        val hasMockDevices = MockDeviceKit.getInstance(getApplication()).pairedDevices.isNotEmpty()
        _uiState.update { state ->
          val kept = state.deviceInfos.filter { info -> info.id in value }
          val known = kept.map { it.id }.toSet()
          val placeholders =
              value.filter { it !in known }.map { id ->
                GlassesDeviceInfo(id, "안경 ${id.toString().takeLast(4)}", "확인 중")
              }
          state.copy(
              devices = value.toList().toImmutableList(),
              deviceInfos = (kept + placeholders).toImmutableList(),
              hasMockDevices = hasMockDevices,
          )
        }
        // Monitor device metadata for compatibility issues
        monitorDeviceCompatibility(value)
      }
    }
  }

  private fun subscribeActiveDevice() {
    deviceSelectorJob?.cancel()
    deviceSelectorJob =
        viewModelScope.launch {
          deviceSelector.activeDeviceFlow().collect { device ->
            _uiState.update { it.copy(hasActiveDevice = device != null) }
          }
        }
  }

  /**
   * 안경 수동 선택. null이면 자동 선택으로 돌아간다.
   * 블루투스에 연결돼 있어도 자동 선택이 활성 안경을 못 고르는 경우,
   * 착용한 안경을 직접 골라 그 기기 전용 선택자로 교체한다.
   */
  fun selectDevice(deviceId: DeviceIdentifier?) {
    if (!WearablesInit.ensure(getApplication())) {
      setRecentError("안경 연결을 시작하지 못했습니다. 진단 정보를 확인해 주세요.")
      return
    }
    selectorInstance =
        if (deviceId == null) AutoDeviceSelector() else SpecificDeviceSelector(deviceId)
    _uiState.update { it.copy(selectedDeviceId = deviceId, hasActiveDevice = false) }
    if (monitoringStarted) subscribeActiveDevice()
  }

  /** 다시 찾기: 같은 선택자 재구독이 아니라 선택자를 새로 만들어 다시 고르게 한다. */
  fun retryDeviceSearch() {
    if (!monitoringStarted) {
      startMonitoring()
      return
    }
    selectDevice(_uiState.value.selectedDeviceId)
  }

  private fun monitorDeviceCompatibility(devices: Set<DeviceIdentifier>) {
    // Cancel monitoring jobs for devices that are no longer in the list
    val removedDevices = deviceMonitoringJobs.keys - devices
    removedDevices.forEach { deviceId ->
      deviceMonitoringJobs[deviceId]?.cancel()
      deviceMonitoringJobs.remove(deviceId)
    }

    // Start monitoring jobs only for new devices (not already being monitored)
    val newDevices = devices - deviceMonitoringJobs.keys
    newDevices.forEach { deviceId ->
      val job =
          viewModelScope.launch {
            Wearables.devicesMetadata[deviceId]?.collect { metadata ->
              val linkLabel =
                  when (metadata.linkState) {
                    LinkState.CONNECTED -> "연결됨"
                    LinkState.CONNECTING -> "연결 중"
                    LinkState.DISCONNECTED -> "연결 안 됨"
                  }
              _uiState.update { state ->
                val info =
                    GlassesDeviceInfo(
                        deviceId,
                        metadata.name.ifEmpty { "안경 ${deviceId.toString().takeLast(4)}" },
                        linkLabel,
                    )
                val others = state.deviceInfos.filter { it.id != deviceId }
                state.copy(deviceInfos = (others + info).toImmutableList())
              }
              if (
                  metadata.compatibility ==
                      com.meta.wearable.dat.core.types.DeviceCompatibility.DEVICE_UPDATE_REQUIRED
              ) {
                val deviceName = metadata.name.ifEmpty { deviceId.toString() }
                // Glasses state renders inline on the call screen, not as an
                // alarm-styled snackbar.
                _uiState.update {
                  it.copy(glassesIssue = GlassesIssue.DeviceUpdateRequired(deviceName))
                }
              }
            }
          }
      deviceMonitoringJobs[deviceId] = job
    }
  }

  fun startRegistration(activity: Activity) {
    if (!WearablesInit.ensure(activity)) {
      setRecentError("안경 연결을 시작하지 못했습니다. 진단 정보를 확인해 주세요.")
      return
    }
    runCatching { Wearables.startRegistration(activity) }
        .onFailure { setRecentError("안경 등록을 시작하지 못했습니다.") }
  }

  fun startUnregistration(activity: Activity) {
    if (!WearablesInit.ensure(activity)) return
    runCatching { Wearables.startUnregistration(activity) }
  }

  fun navigateToStreaming(
      onRequestWearablesPermission: suspend (Permission) -> PermissionStatus,
      quietIfUnavailable: Boolean = false,
  ) {
    viewModelScope.launch {
      if (!WearablesInit.ensure(getApplication())) {
        setRecentError("안경 연결을 시작하지 못했습니다. 진단 정보를 확인해 주세요.")
        return@launch
      }
      _uiState.update { it.copy(glassesIssue = null) }
      val permission = Permission.CAMERA // Camera permission is required for streaming
      val result = Wearables.checkPermissionStatus(permission)

      // Handle the result
      result.onFailure { error, _ ->
        // Under auto-start the call screen's placeholder is the user-facing
        // surface, so glasses conditions render there as typed states: asleep
        // or disconnected glasses are the plain waiting state, the rest get a
        // state-specific line. The snackbar remains only for the manual flow.
        if (!quietIfUnavailable) {
          setRecentError(
              when (error) {
                PermissionError.NO_DEVICE,
                PermissionError.NO_DEVICE_WITH_CONNECTION ->
                    "안경이 아직 안 보입니다. 안경을 펴서 착용하고, 블루투스와 Meta AI 앱 연결을 확인한 뒤 다시 눌러 주세요."
                PermissionError.META_AI_NOT_INSTALLED -> "Meta AI 앱이 필요합니다."
                else -> "안경 연결 확인 오류: ${error.description}"
              }
          )
          return@launch
        }
        when (error) {
          PermissionError.NO_DEVICE,
          PermissionError.NO_DEVICE_WITH_CONNECTION -> {
            Log.i(TAG, "glasses unavailable, waiting for a device: ${error.description}")
          }
          PermissionError.META_AI_NOT_INSTALLED -> {
            _uiState.update { it.copy(glassesIssue = GlassesIssue.MetaAiMissing) }
          }
          PermissionError.CONNECTION_ERROR,
          PermissionError.REQUEST_IN_PROGRESS,
          PermissionError.REQUEST_TIMEOUT,
          PermissionError.INTERNAL_ERROR -> {
            Log.i(TAG, "glasses connection issue: ${error.description}")
            _uiState.update { it.copy(glassesIssue = GlassesIssue.Reconnecting) }
          }
        }
        return@launch
      }

      val permissionStatus = result.getOrNull()
      if (permissionStatus == PermissionStatus.Granted) {
        _uiState.update { it.copy(isStreaming = true, glassesIssue = null) }
        return@launch
      }

      // Request permission
      val requestedPermissionStatus = onRequestWearablesPermission(permission)
      when (requestedPermissionStatus) {
        PermissionStatus.Denied -> {
          if (quietIfUnavailable) {
            _uiState.update { it.copy(glassesIssue = GlassesIssue.PermissionDenied) }
          } else {
            setRecentError("Permission denied")
          }
        }
        PermissionStatus.Granted -> {
          _uiState.update { it.copy(isStreaming = true, glassesIssue = null) }
        }
      }
    }
  }

  fun navigateToPhoneMode() {
    _uiState.update { it.copy(isStreaming = true, isPhoneMode = true) }
  }

  fun navigateToDeviceSelection() {
    _uiState.update { it.copy(isStreaming = false, isPhoneMode = false, glassesIssue = null) }
  }

  fun showSettings() {
    _uiState.update { it.copy(isSettingsVisible = true) }
  }

  fun hideSettings() {
    _uiState.update { it.copy(isSettingsVisible = false) }
  }

  fun showDebugMenu() {
    _uiState.update { it.copy(isDebugMenuVisible = true) }
  }

  fun hideDebugMenu() {
    _uiState.update { it.copy(isDebugMenuVisible = false) }
  }

  fun clearCameraPermissionError() {
    _uiState.update { it.copy(recentError = null) }
  }

  fun setRecentError(error: String) {
    _uiState.update { it.copy(recentError = error) }
  }

  fun showGettingStartedSheet() {
    _uiState.update { it.copy(isGettingStartedSheetVisible = true) }
  }

  fun hideGettingStartedSheet() {
    _uiState.update { it.copy(isGettingStartedSheetVisible = false) }
  }

  override fun onCleared() {
    super.onCleared()
    // Cancel all device monitoring jobs when ViewModel is cleared
    deviceMonitoringJobs.values.forEach { it.cancel() }
    deviceMonitoringJobs.clear()
    deviceSelectorJob?.cancel()
  }
}
