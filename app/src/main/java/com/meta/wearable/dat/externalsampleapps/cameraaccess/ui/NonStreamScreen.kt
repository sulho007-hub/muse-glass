package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.R
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel
import kotlinx.coroutines.launch

private val MetaBlue = Color(0xFF0064E0)
private val Ink = Color(0xFF1C1E21)
private val Muted = Color(0xFF606770)
private val CardGray = Color(0xFFF0F2F5)
private val Cream = Color(0xFFF3E9D7)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NonStreamScreen(
    viewModel: WearablesViewModel,
    onRequestWearablesPermission: suspend (Permission) -> PermissionStatus,
    modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val scope = rememberCoroutineScope()
  var dropdownExpanded by remember { mutableStateOf(false) }
  val isDisconnectEnabled = uiState.registrationState == RegistrationState.REGISTERED
  val activity = LocalActivity.current
  val context = LocalContext.current
  val registered = uiState.registrationState == RegistrationState.REGISTERED

  MaterialTheme(colorScheme = lightColorScheme(primary = MetaBlue, background = Color.White, surface = Color.White, onBackground = Ink, onSurface = Ink)) {
    Column(
        modifier = modifier.fillMaxSize().background(Color.White).systemBarsPadding().navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
      // 상단 바: 정식 구성 화면처럼 작은 원형 버튼
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = CardGray) {
          Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Text("‹", fontSize = 26.sp, color = Ink)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Surface(shape = CircleShape, color = CardGray) {
            IconButton(onClick = { viewModel.showSettings() }, modifier = Modifier.size(40.dp)) {
              Icon(Icons.Default.Settings, contentDescription = "설정", tint = Ink, modifier = Modifier.size(22.dp))
            }
          }
          Box {
            Surface(shape = CircleShape, color = CardGray) {
              IconButton(onClick = { dropdownExpanded = true }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.LinkOff, contentDescription = "연결 해제", tint = Ink, modifier = Modifier.size(22.dp))
              }
            }
            DropdownMenu(expanded = dropdownExpanded, onDismissRequest = { dropdownExpanded = false }) {
              DropdownMenuItem(
                  text = { Text("안경 등록 해제", color = if (isDisconnectEnabled) AppColor.Red else Color.Gray) },
                  enabled = isDisconnectEnabled,
                  onClick = {
                    activity?.let { viewModel.startUnregistration(it) }
                        ?: Toast.makeText(context, "지금은 등록 해제를 할 수 없습니다.", Toast.LENGTH_SHORT).show()
                    dropdownExpanded = false
                  },
              )
            }
          }
        }
      }

      Column(
          modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 28.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        // 중앙 뮤즈 사진: 정식 구성 화면처럼 안경 쓴 뮤즈 캐릭터
        Image(
            painter = painterResource(id = R.drawable.muse_character),
            contentDescription = "안경 쓴 뮤즈",
            modifier = Modifier.size(210.dp),
        )
        Spacer(Modifier.height(18.dp))
        Surface(shape = RoundedCornerShape(50), color = Color(0xFFE7F0FE)) {
          Text("베타", color = MetaBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(
            if (registered) "뮤즈가 안경에서\n거의 준비됐어요" else "뮤즈를 안경에\n연결해 주세요",
            fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold,
            color = Ink, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "안경을 펴서 착용하면 뮤즈가 같은 화면을 보고\n음성으로 답합니다. \"하이 뮤즈\"라고 불러 주세요.",
            fontSize = 15.sp, lineHeight = 22.sp, color = Muted, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))

        // 상태 카드: 글자 겹침 없이 행으로 분리
        Surface(shape = RoundedCornerShape(20.dp), color = CardGray, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StatusRow("등록 상태", if (registered) "등록됨" else uiState.registrationState.name)
            StatusRow("발견된 안경", "${uiState.devices.size}대")
            StatusRow("활성 안경", if (uiState.hasActiveDevice) "있음" else "없음")
            if (!uiState.canStartStreaming) {
              Text("안경을 펴서 착용해 주세요. 접혀 있거나 자고 있으면 카메라가 꺼져 있어 찾을 수 없습니다.",
                  fontSize = 13.sp, lineHeight = 19.sp, color = Muted)
            }
          }
        }
        // 안경 수동 선택: 자동 선택이 활성 안경을 못 고르면 착용한 안경을 직접 고른다
        if (uiState.deviceInfos.isNotEmpty()) {
          Spacer(Modifier.height(16.dp))
          Surface(shape = RoundedCornerShape(20.dp), color = CardGray, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Text("안경 직접 선택", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
              Text("활성 안경이 없음이면 착용한 안경을 직접 골라 주세요.", fontSize = 13.sp, color = Muted)
              DevicePickRow("자동 선택", if (uiState.selectedDeviceId == null) "선택됨" else "", uiState.selectedDeviceId == null) {
                viewModel.selectDevice(null)
                Toast.makeText(context, "자동 선택으로 바꿨습니다.", Toast.LENGTH_SHORT).show()
              }
              uiState.deviceInfos.forEach { info ->
                val picked = uiState.selectedDeviceId == info.id
                DevicePickRow(info.name, if (picked) "선택됨 · ${info.linkState}" else info.linkState, picked) {
                  viewModel.selectDevice(info.id)
                  Toast.makeText(context, "${info.name} 안경을 선택했습니다. 계속 버튼을 눌러 주세요.", Toast.LENGTH_LONG).show()
                }
              }
            }
          }
        }

        // 베타 후보 3·4: 안 되는 것 먼저 표시 + 비서 전환 상태
        Spacer(Modifier.height(16.dp))
        Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFFFFF4E5), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("먼저 알려드립니다", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("공식 뮤즈 베타는 미국·영어 대상이라 이 폰에서는 켜지지 않습니다. 이 앱은 뮤즈처럼 동작하는 전용 연결입니다.", fontSize = 13.sp, lineHeight = 19.sp, color = Muted)
            Text("안 되는 것: 연속 라이브 AI, 하이 뮤즈 호출 가로채기, EV·제미나이 응답 회수(연결 전). 되는 것: 같은 화면 1장 첨부, 검색·메모·화면 저장 지시, 세션 기억.", fontSize = 13.sp, lineHeight = 19.sp, color = Muted)
            Text(
                if (SettingsManager.assistantMode == "meta") "현재 비서: 메타 AI로 표시됨 · 실제 전환은 메타 AI 앱 설정에서 해야 합니다. 이 앱으로 돌아오려면 설정에서 뮤즈로 바꿔 주세요."
                else "현재 비서: 뮤즈(이 앱) · 메타 AI로 바꾸려면 설정에서 표시를 바꾸고 메타 AI 앱에서도 전환해 주세요.",
                fontSize = 13.sp, lineHeight = 19.sp, color = Muted)
            if (SettingsManager.reducedMode) {
              Text("축소 모드: 서버·한도 문제로 실행이 막힌 상태입니다. 사진 저장과 기본 안내는 계속 됩니다.", fontSize = 13.sp, lineHeight = 19.sp, color = Color(0xFFB3261E))
            }
          }
        }
        Spacer(Modifier.height(16.dp))
        Text("계속하면 개인정보 안내를 확인한 것으로 봅니다.",
            fontSize = 12.sp, color = Muted, textAlign = TextAlign.Center)
      }

      // 하단 버튼: 파란 계속 1개 + 회색 보조 1개 + 글자 버튼
      Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
        Button(
            onClick = { viewModel.navigateToStreaming(onRequestWearablesPermission) },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = MetaBlue, contentColor = Color.White),
        ) { Text("계속 · 안경 스트리밍 시작", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        Button(
            onClick = {
              viewModel.retryDeviceSearch()
              Toast.makeText(context, "안경을 다시 찾고 있습니다. 안경을 펴서 착용해 주세요.", Toast.LENGTH_LONG).show()
            },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = CardGray, contentColor = Ink),
        ) { Text("안경 다시 찾기", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        TextButton(onClick = { viewModel.navigateToPhoneMode() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
          Text("폰 카메라로 시작", color = MetaBlue, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
      }
    }

    if (uiState.isGettingStartedSheetVisible) {
      ModalBottomSheet(onDismissRequest = { viewModel.hideGettingStartedSheet() }, sheetState = sheetState, containerColor = Color.White) {
        GettingStartedSheetContent(onContinue = {
          scope.launch { sheetState.hide(); viewModel.hideGettingStartedSheet() }
        })
      }
    }
  }
}

@Composable
private fun DevicePickRow(name: String, state: String, picked: Boolean, onClick: () -> Unit) {
  Button(
      onClick = onClick,
      modifier = Modifier.fillMaxWidth().height(50.dp),
      shape = RoundedCornerShape(14.dp),
      colors = ButtonDefaults.buttonColors(
          containerColor = if (picked) MetaBlue else Color.White,
          contentColor = if (picked) Color.White else Ink,
      ),
  ) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
      Text(state, fontSize = 13.sp)
    }
  }
}

@Composable
private fun StatusRow(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(label, fontSize = 15.sp, color = Muted)
    Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
  }
}

@Composable
private fun GettingStartedSheetContent(onContinue: () -> Unit, modifier: Modifier = Modifier) {
  Column(
      modifier = modifier.fillMaxWidth().background(Color.White).padding(horizontal = 24.dp).padding(bottom = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Image(
        painter = painterResource(id = R.drawable.muse_character),
        contentDescription = "안경 쓴 뮤즈",
        modifier = Modifier.size(140.dp),
    )
    Text("뮤즈와 이야기할 준비를 해요", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink, textAlign = TextAlign.Center)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
      TipItem(R.drawable.video_icon, "안경 카메라를 쓰려면 먼저 권한이 필요합니다.")
      TipItem(R.drawable.tap_icon, "카메라 버튼을 눌러 사진을 찍을 수 있습니다.")
      TipItem(R.drawable.smart_glasses_icon, "촬영 불빛은 다른 사람에게 촬영 중임을 알립니다.")
    }
    Button(
        onClick = onContinue,
        modifier = Modifier.fillMaxWidth().height(54.dp).navigationBarsPadding(),
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(containerColor = MetaBlue, contentColor = Color.White),
    ) { Text("계속", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
  }
}

@Composable
private fun TipItem(iconResId: Int, text: String, modifier: Modifier = Modifier) {
  Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Surface(shape = CircleShape, color = CardGray) {
      Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Icon(painter = painterResource(id = iconResId), contentDescription = null, tint = Ink, modifier = Modifier.size(22.dp))
      }
    }
    Spacer(modifier = Modifier.width(12.dp))
    Text(text, fontSize = 15.sp, lineHeight = 21.sp, color = Ink)
  }
}
