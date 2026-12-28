/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

// WearablesUiState - DAT API State Management
//
// This data class aggregates DAT API state for the UI layer

package com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables

import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.RegistrationState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * Glasses conditions the call screen renders inline in its placeholder area.
 * The app has one voice: state speaks through our own surfaces, not system
 * alarm styling, so these are typed states rather than error strings.
 */
sealed class GlassesIssue {
  data object MetaAiMissing : GlassesIssue()

  data object PermissionDenied : GlassesIssue()

  data class DeviceUpdateRequired(val deviceName: String) : GlassesIssue()

  data object Reconnecting : GlassesIssue()
}

/** 수동 선택 목록 한 줄: 기기 이름과 DAT 연결 상태. */
data class GlassesDeviceInfo(
    val id: DeviceIdentifier,
    val name: String,
    val linkState: String,
)

data class WearablesUiState(
    val registrationState: RegistrationState = RegistrationState.UNAVAILABLE,
    val devices: ImmutableList<DeviceIdentifier> = persistentListOf(),
    val deviceInfos: ImmutableList<GlassesDeviceInfo> = persistentListOf(),
    // null이면 자동 선택, 값이 있으면 그 안경만 수동 선택한 상태다.
    val selectedDeviceId: DeviceIdentifier? = null,
    val recentError: String? = null,
    val isStreaming: Boolean = false,
    val hasMockDevices: Boolean = false,
    val isDebugMenuVisible: Boolean = false,
    val isGettingStartedSheetVisible: Boolean = false,
    val hasActiveDevice: Boolean = false,
    val isPhoneMode: Boolean = false,
    val isSettingsVisible: Boolean = false,
    val glassesIssue: GlassesIssue? = null,
) {
  val isRegistered: Boolean = registrationState == RegistrationState.REGISTERED || hasMockDevices

  // 활성 기기 신호가 늦어도 발견된 기기가 있으면 시작을 시도할 수 있다.
  val canStartStreaming: Boolean = hasActiveDevice || devices.isNotEmpty() || hasMockDevices
}
