/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stream

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addStream
import com.meta.wearable.dat.camera.removeStream
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState as StreamSessionState
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.camera.types.VideoFrame
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.GeminiSessionViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.phone.PhoneCameraManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.webrtc.WebRTCSessionViewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class StreamViewModel(
    application: Application,
    private val wearablesViewModel: WearablesViewModel,
) : AndroidViewModel(application) {

  companion object {
    private const val TAG = "StreamViewModel"
    private val INITIAL_STATE = StreamUiState()
  }

  // 수동 선택이 반영되도록 스트리밍 시작 시점에 선택자를 다시 읽는다.
  private val deviceSelector: DeviceSelector get() = wearablesViewModel.deviceSelector
  private var streamSession: Stream? = null
  private var deviceSession: DeviceSession? = null
  private val sessionMutex = Mutex()

  private val _uiState = MutableStateFlow(INITIAL_STATE)
  val uiState: StateFlow<StreamUiState> = _uiState.asStateFlow()

  private var videoJob: Job? = null
  private var stateJob: Job? = null
  private var watchdogJob: Job? = null
  private var retryJob: Job? = null
  @Volatile private var wantStreaming = false
  @Volatile private var lastFrameAtMs = 0L
  @Volatile private var lastProcessedAtMs = 0L
  private var retryCount = 0

  // VisionClaw additions
  var geminiViewModel: GeminiSessionViewModel? = null
  var webrtcViewModel: WebRTCSessionViewModel? = null
  private var phoneCameraManager: PhoneCameraManager? = null

  fun startStream() {
    wantStreaming = true
    retryCount = 0
    startStreamInternal()
  }

  private fun scheduleRetry(reason: String) {
    if (!wantStreaming) return
    retryCount += 1
    val waitMs = minOf(15_000L, 2_000L shl minOf(retryCount - 1, 3))
    Log.w(TAG, "Stream retry $retryCount in ${waitMs}ms: $reason")
    _uiState.update {
      it.copy(statusMessage = "화면 연결이 끊겼습니다. 자동으로 다시 연결 중입니다 (${retryCount}회)")
    }
    retryJob?.cancel()
    retryJob = viewModelScope.launch {
      delay(waitMs)
      if (wantStreaming) startStreamInternal()
    }
  }

  private fun startStreamInternal() {
    videoJob?.cancel()
    stateJob?.cancel()
    watchdogJob?.cancel()
    lastFrameAtMs = System.currentTimeMillis()
    _uiState.update { it.copy(statusMessage = it.statusMessage ?: "안경 화면을 연결 중입니다") }

    // Start foreground service to keep streaming alive in background / screen locked
    StreamingService.start(getApplication())
    _uiState.update { it.copy(streamingMode = StreamingMode.GLASSES) }

    viewModelScope.launch {
      sessionMutex.withLock {
        // Wait for any previous session to finish tearing down first.
        stopSessionLocked()
        val sessionResult = Wearables.createSession(deviceSelector)
        sessionResult.onFailure { error, _ ->
          Log.e(TAG, "Failed to create device session: ${error.description}")
        }
        val session = sessionResult.getOrNull()
        if (session == null) {
          scheduleRetry("device session create failed")
          return@withLock
        }
        deviceSession = session
        session.start()
        // Only add the stream once the session is STARTED. Do not mistake the
        // initial STOPPED/IDLE for failure: only a STOPPED seen after STARTING counts.
        var hasStarted = false
        val started =
            withTimeoutOrNull(10_000L) {
              session.state.first { st ->
                if (st == DeviceSessionState.STARTING) hasStarted = true
                st == DeviceSessionState.STARTED ||
                    (hasStarted && st == DeviceSessionState.STOPPED)
              }
            }
        if (started != DeviceSessionState.STARTED) {
          Log.e(TAG, "Device session did not start: $started")
          stopSessionLocked()
          scheduleRetry("device session not started: $started")
          return@withLock
        }
        val streamResult =
            session.addStream(
                // Match iOS: highest resolution, legal frame rate (see LiveKitSessionViewModel).
                StreamConfiguration(videoQuality = VideoQuality.HIGH, 15),
            )
        streamResult.onFailure { error, _ ->
          Log.e(TAG, "Failed to add stream: ${error.description}")
        }
        val stream = streamResult.getOrNull()
        if (stream == null) {
          stopSessionLocked()
          scheduleRetry("add stream failed")
          return@withLock
        }
        streamSession = stream
        stream.start()
        lastFrameAtMs = System.currentTimeMillis()
        videoJob = viewModelScope.launch {
          try {
            stream.videoStream.collect { frame ->
              // 한 프레임 변환 오류가 수집 전체를 죽여 흰 화면으로 남지 않게 한다.
              runCatching { handleVideoFrame(frame) }
                  .onFailure { Log.e(TAG, "Frame handling failed", it) }
            }
            if (wantStreaming) scheduleRetry("video stream ended")
          } catch (e: Exception) {
            if (wantStreaming) {
              Log.e(TAG, "Video stream failed", e)
              scheduleRetry("video stream error")
            }
          }
        }
        // 상태가 STOPPED로 바뀌지 않아도 프레임이 끊기면 자동으로 다시 붙는다.
        watchdogJob = viewModelScope.launch {
          while (isActive && wantStreaming) {
            delay(1_000L)
            val silentMs = System.currentTimeMillis() - lastFrameAtMs
            if (wantStreaming && silentMs > 10_000L) {
              Log.w(TAG, "No frame for ${silentMs}ms, restarting stream")
              scheduleRetry("no frame for ${silentMs}ms")
              break
            }
          }
        }
        stateJob =
            viewModelScope.launch {
              stream.state.collect { currentState ->
                val prevState = _uiState.value.streamSessionState
                _uiState.update { it.copy(streamSessionState = currentState) }

                if (currentState != prevState && currentState == StreamSessionState.STOPPED) {
                  if (wantStreaming) {
                    scheduleRetry("stream stopped")
                  } else {
                    wearablesViewModel.navigateToDeviceSelection()
                  }
                }
              }
            }
      }
    }
  }

  /** Caller must hold sessionMutex. Releases references only after teardown completes. */
  private suspend fun stopSessionLocked() {
    val sessionToClose = deviceSession ?: run { streamSession = null; return }
    withContext(NonCancellable) {
      runCatching { sessionToClose.removeStream() }
      sessionToClose.stop()
      withTimeoutOrNull(5_000L) {
        sessionToClose.state.first { it == DeviceSessionState.STOPPED }
      }
      if (deviceSession === sessionToClose) deviceSession = null
      streamSession = null
    }
  }

  fun startPhoneCamera(lifecycleOwner: LifecycleOwner) {
    val manager = PhoneCameraManager(getApplication())
    phoneCameraManager = manager

    manager.onFrameCaptured = { bitmap ->
      _uiState.update { it.copy(videoFrame = bitmap) }
      // Forward to Gemini (throttled inside the VM)
      geminiViewModel?.sendVideoFrameIfThrottled(bitmap)
      // Forward to WebRTC (every frame)
      webrtcViewModel?.pushVideoFrame(bitmap)
    }

    _uiState.update {
      it.copy(
        streamingMode = StreamingMode.PHONE,
        streamSessionState = StreamSessionState.STREAMING,
      )
    }
    manager.start(lifecycleOwner)
    Log.d(TAG, "Phone camera mode started")
  }

  fun stopStream() {
    wantStreaming = false
    retryJob?.cancel()
    retryJob = null
    watchdogJob?.cancel()
    watchdogJob = null
    // Stop foreground service
    StreamingService.stop(getApplication())

    videoJob?.cancel()
    videoJob = null
    stateJob?.cancel()
    stateJob = null
    viewModelScope.launch { sessionMutex.withLock { stopSessionLocked() } }
    phoneCameraManager?.stop()
    phoneCameraManager = null
    _uiState.update { INITIAL_STATE }
  }

  fun capturePhoto() {
    if (uiState.value.isCapturing) {
      Log.d(TAG, "Photo capture already in progress, ignoring request")
      return
    }

    if (uiState.value.streamSessionState == StreamSessionState.STREAMING) {
      // Phone mode: capture current video frame as photo
      if (uiState.value.streamingMode == StreamingMode.PHONE) {
        uiState.value.videoFrame?.let { frame ->
          _uiState.update { it.copy(capturedPhoto = frame, isShareDialogVisible = true) }
        }
        return
      }

      Log.d(TAG, "Starting photo capture")
      _uiState.update { it.copy(isCapturing = true) }

      viewModelScope.launch {
        streamSession
            ?.capturePhoto()
            ?.onSuccess { photoData ->
              Log.d(TAG, "Photo capture successful")
              handlePhotoData(photoData)
              _uiState.update { it.copy(isCapturing = false) }
            }
            ?.onFailure { error, _ ->
              Log.e(TAG, "Photo capture failed: ${error.description}")
              _uiState.update { it.copy(isCapturing = false) }
            }
      }
    } else {
      Log.w(
          TAG,
          "Cannot capture photo: stream not active (state=${uiState.value.streamSessionState})",
      )
    }
  }

  fun showShareDialog() {
    _uiState.update { it.copy(isShareDialogVisible = true) }
  }

  fun hideShareDialog() {
    _uiState.update { it.copy(isShareDialogVisible = false) }
  }

  fun sharePhoto(bitmap: Bitmap) {
    val context = getApplication<Application>()
    val imagesFolder = File(context.cacheDir, "images")
    try {
      imagesFolder.mkdirs()
      val file = File(imagesFolder, "shared_image.png")
      FileOutputStream(file).use { stream ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 90, stream)
      }

      val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
      val intent = Intent(Intent.ACTION_SEND)
      intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
      intent.putExtra(Intent.EXTRA_STREAM, uri)
      intent.type = "image/png"
      intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

      val chooser = Intent.createChooser(intent, "Share Image")
      chooser.flags = Intent.FLAG_ACTIVITY_NEW_TASK
      context.startActivity(chooser)
    } catch (e: Exception) {
      // 공유 앱이 없어도(ActivityNotFound 등) 앱이 죽지 않게 한다.
      Log.e("StreamViewModel", "Failed to share photo", e)
    }
  }

  private fun handleVideoFrame(videoFrame: VideoFrame) {
    val now = System.currentTimeMillis()
    lastFrameAtMs = now
    // 미리보기·전송은 초당 10장까지만 변환해 발열과 메모리 churn을 줄인다.
    if (now - lastProcessedAtMs < 100L) return
    lastProcessedAtMs = now
    if (retryCount != 0 || _uiState.value.statusMessage != null) {
      retryCount = 0
      _uiState.update { it.copy(statusMessage = null) }
    }
    // VideoFrame contains raw I420 video data in a ByteBuffer
    val buffer = videoFrame.buffer
    val dataSize = buffer.remaining()
    val expectedSize = videoFrame.width * videoFrame.height * 3 / 2
    if (videoFrame.width <= 0 || videoFrame.height <= 0 || dataSize < expectedSize) {
      Log.w(TAG, "Skipping malformed frame: ${videoFrame.width}x${videoFrame.height} size=$dataSize")
      return
    }
    val byteArray = ByteArray(expectedSize)

    // Save current position
    val originalPosition = buffer.position()
    buffer.get(byteArray)
    // Restore position
    buffer.position(originalPosition)

    // Convert I420 to NV21 format which is supported by Android's YuvImage
    val nv21 = convertI420toNV21(byteArray, videoFrame.width, videoFrame.height)
    val image = YuvImage(nv21, ImageFormat.NV21, videoFrame.width, videoFrame.height, null)
    val out =
        ByteArrayOutputStream().use { stream ->
          image.compressToJpeg(Rect(0, 0, videoFrame.width, videoFrame.height), 50, stream)
          stream.toByteArray()
        }

    val bitmap = BitmapFactory.decodeByteArray(out, 0, out.size) ?: return
    _uiState.update { it.copy(videoFrame = bitmap) }

    // Forward to Gemini (throttled inside the VM)
    geminiViewModel?.sendVideoFrameIfThrottled(bitmap)
    // Forward to WebRTC (every frame)
    webrtcViewModel?.pushVideoFrame(bitmap)
  }

  // Convert I420 (YYYYYYYY:UUVV) to NV21 (YYYYYYYY:VUVU)
  private fun convertI420toNV21(input: ByteArray, width: Int, height: Int): ByteArray {
    val output = ByteArray(input.size)
    val size = width * height
    val quarter = size / 4

    input.copyInto(output, 0, 0, size) // Y is the same

    for (n in 0 until quarter) {
      output[size + n * 2] = input[size + quarter + n] // V first
      output[size + n * 2 + 1] = input[size + n] // U second
    }
    return output
  }

  private fun handlePhotoData(photo: PhotoData) {
    val capturedPhoto =
        when (photo) {
          is PhotoData.Bitmap -> photo.bitmap
          is PhotoData.HEIC -> {
            val byteArray = ByteArray(photo.data.remaining())
            photo.data.get(byteArray)

            // Extract EXIF transformation matrix and apply to bitmap
            val exifInfo = getExifInfo(byteArray)
            val transform = getTransform(exifInfo)
            decodeHeic(byteArray, transform)
          }
        }
    _uiState.update { it.copy(capturedPhoto = capturedPhoto, isShareDialogVisible = true) }
  }

  // HEIC Decoding with EXIF transformation
  private fun decodeHeic(heicBytes: ByteArray, transform: Matrix): Bitmap {
    val bitmap = BitmapFactory.decodeByteArray(heicBytes, 0, heicBytes.size)
    return applyTransform(bitmap, transform)
  }

  private fun getExifInfo(heicBytes: ByteArray): ExifInterface? {
    return try {
      ByteArrayInputStream(heicBytes).use { inputStream -> ExifInterface(inputStream) }
    } catch (e: IOException) {
      Log.w(TAG, "Failed to read EXIF from HEIC", e)
      null
    }
  }

  private fun getTransform(exifInfo: ExifInterface?): Matrix {
    val matrix = Matrix()

    if (exifInfo == null) {
      return matrix // Identity matrix (no transformation)
    }

    when (
        exifInfo.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    ) {
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_180 -> {
        matrix.postRotate(180f)
      }
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
        matrix.postScale(1f, -1f)
      }
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        matrix.postRotate(90f)
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_90 -> {
        matrix.postRotate(90f)
      }
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        matrix.postRotate(270f)
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_270 -> {
        matrix.postRotate(270f)
      }
      ExifInterface.ORIENTATION_NORMAL,
      ExifInterface.ORIENTATION_UNDEFINED -> {
        // No transformation needed
      }
    }

    return matrix
  }

  private fun applyTransform(bitmap: Bitmap, matrix: Matrix): Bitmap {
    if (matrix.isIdentity) {
      return bitmap
    }

    return try {
      val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
      if (transformed != bitmap) {
        bitmap.recycle()
      }
      transformed
    } catch (e: OutOfMemoryError) {
      Log.e(TAG, "Failed to apply transformation due to memory", e)
      bitmap
    }
  }

  override fun onCleared() {
    super.onCleared()
    stopStream()
    stateJob?.cancel()
  }

  class Factory(
      private val application: Application,
      private val wearablesViewModel: WearablesViewModel,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      if (modelClass.isAssignableFrom(StreamViewModel::class.java)) {
        @Suppress("UNCHECKED_CAST", "KotlinGenericsCast")
        return StreamViewModel(
            application = application,
            wearablesViewModel = wearablesViewModel,
        )
            as T
      }
      throw IllegalArgumentException("Unknown ViewModel class")
    }
  }
}
