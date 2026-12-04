package com.framesync.framesync

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.LifecycleOwner
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.platform.PlatformView
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal class FrameSyncCameraView(
    private val context: Context,
    private val viewId: Int,
    private val params: Map<*, *>,
    messenger: BinaryMessenger,
    private val activityProvider: () -> Activity?
) : PlatformView, EventChannel.StreamHandler, MethodChannel.MethodCallHandler {
    private val previewView = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var eventSink: EventChannel.EventSink? = null
    private var cameraProvider: ProcessCameraProvider? = null
    @Volatile private var boundCamera: androidx.camera.core.Camera? = null
    private val methodChannel = MethodChannel(messenger, "frame_sync/methods_$viewId")
    @Volatile private var disposed = false
    private val includeImageBytes = params["includeImageBytes"] == true
    private var analyzedFrameCount = 0
    private val transformFactory = ImageProxyTransformFactory().apply {
        setUsingCropRect(true)
        setUsingRotationDegrees(true)
    }

    init {
        // Register camera frame event channel
        EventChannel(messenger, "frame_sync/events_$viewId")
            .setStreamHandler(this)

        // Register native Android MethodChannel for Zoom API
        methodChannel.setMethodCallHandler(this)

        // Start CameraX
        startCamera()
    }

    private fun startCamera() {
        val activity = activityProvider()
        if (activity == null) {
            emitError("Activity is not attached.")
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.CAMERA), 7301)
            emitError("Camera permission is required. Grant CAMERA permission and recreate FrameSyncCamera.")
            return
        }

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            try {
                val provider = future.get()
                cameraProvider = provider
                // CameraX must know the current display rotation. Without this,
                // portrait phones can show the camera scene rotated sideways.
                val targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0

                val preview = Preview.Builder()
                    .setTargetRotation(targetRotation)
                    .build()
                    .also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                val resolution = when (params["resolution"] as? String) {
                    "low" -> android.util.Size(640, 480)
                    "high" -> android.util.Size(1920, 1080)
                    else -> android.util.Size(1280, 720)
                }
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(resolution)
                    .setTargetRotation(targetRotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(cameraExecutor) { image ->
                    try {
                        analyzedFrameCount++
                        val shouldSendBytes = includeImageBytes && analyzedFrameCount % 5 == 0
                        publishFrame(image, shouldSendBytes)
                    } catch (t: Throwable) {
                        emitError(t.message ?: "Frame analysis failed.")
                    } finally {
                        image.close()
                    }
                }

                val selector = if (params["lensDirection"] == "back")
                    CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                val owner = activity as? LifecycleOwner
                    ?: throw IllegalStateException("Host Activity must implement LifecycleOwner.")

                // PreviewView exposes the actual viewport used to render the preview.
                // Bind Preview + ImageAnalysis in one UseCaseGroup with that same
                // viewport so CameraX applies a consistent crop to both streams.
                previewView.doOnLayout { view ->
                    if (disposed) return@doOnLayout
                    val viewPort = previewView.viewPort
                    if (viewPort == null) {
                        emitError("PreviewView viewport is not ready. Ensure the camera widget has a non-zero size.")
                        return@doOnLayout
                    }

                    try {
                        val useCaseGroup = androidx.camera.core.UseCaseGroup.Builder()
                            .setViewPort(viewPort)
                            .addUseCase(preview)
                            .addUseCase(analysis)
                            .build()

                        provider.unbindAll()
                        boundCamera = provider.bindToLifecycle(owner, selector, useCaseGroup)
                    } catch (t: Throwable) {
                        emitError(t.message ?: "Unable to bind camera use cases.")
                    }
                }
            } catch (t: Throwable) {
                emitError(t.message ?: "Unable to start CameraX.")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun publishFrame(image: ImageProxy, includeBytes: Boolean) {
        // This transform is tied to the ImageProxy and must be obtained before image.close().
        val imageOutput = try {
            transformFactory.getOutputTransform(image)
        } catch (_: Throwable) {
            null
        }

        val crop = image.cropRect
        val payloadBase = mutableMapOf<String, Any>(
            "width" to image.width,
            "height" to image.height,
            "rotationDegrees" to image.imageInfo.rotationDegrees,
            "timestamp" to image.imageInfo.timestamp,
            "cropRect" to listOf(crop.left, crop.top, crop.right, crop.bottom)
        )
        if (includeBytes) {
            val bytes = yuv420ToNv21(image)
            if (bytes != null) {
                payloadBase["imageBytes"] = bytes
                android.util.Log.d(
                    "FrameSync",
                    "Analysis frame ${image.width}x${image.height}, " +
                            "rotation=${image.imageInfo.rotationDegrees}, NV21 bytes=${bytes.size}"
                )
            } else {
                android.util.Log.w(
                    "FrameSync",
                    "Could not convert analysis frame to NV21; format=${image.format}, planes=${image.planes.size}"
                )
            }
        }

        // PreviewView.outputTransform is UI-thread-only.
        mainHandler.post {
            if (disposed) return@post
            val values = mutableListOf<Double>()
            try {
                val previewOutput = previewView.outputTransform
                if (imageOutput != null && previewOutput != null) {
                    val matrix = Matrix()
                    CoordinateTransform(imageOutput, previewOutput).transform(matrix)
                    val raw = FloatArray(9)
                    matrix.getValues(raw)
                    values.addAll(raw.map { it.toDouble() })
                }
            } catch (t: Throwable) {
                android.util.Log.w("FrameSync", "Preview transform unavailable", t)
            }
            payloadBase["analysisToPreview"] = values
            eventSink?.success(payloadBase)
        }
    }

    /**
     * Converts CameraX YUV_420_888 planes to a tightly packed NV21 byte array:
     * Y plane followed by interleaved VU chroma.
     */
    private fun yuv420ToNv21(image: ImageProxy): ByteArray? {
        if (image.format != android.graphics.ImageFormat.YUV_420_888 || image.planes.size < 3) {
            return null
        }
        val width = image.width
        val height = image.height
        val ySize = width * height
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        val output = ByteArray(ySize + 2 * chromaWidth * chromaHeight)

        copyPlane(image.planes[0].buffer, image.planes[0].rowStride,
            image.planes[0].pixelStride, width, height, output, 0)

        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()
        var outputIndex = ySize
        for (row in 0 until chromaHeight) {
            for (col in 0 until chromaWidth) {
                val uIndex = row * uPlane.rowStride + col * uPlane.pixelStride
                val vIndex = row * vPlane.rowStride + col * vPlane.pixelStride
                output[outputIndex++] = vBuffer.get(vIndex)
                output[outputIndex++] = uBuffer.get(uIndex)
            }
        }
        return output
    }

    private fun copyPlane(
        buffer: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        width: Int,
        height: Int,
        output: ByteArray,
        outputOffset: Int
    ) {
        val source = buffer.duplicate()
        var out = outputOffset
        for (row in 0 until height) {
            val rowStart = row * rowStride
            for (col in 0 until width) {
                output[out++] = source.get(rowStart + col * pixelStride)
            }
        }
    }

    private fun emitError(message: String) {
        mainHandler.post {
            if (!disposed) eventSink?.error("FRAME_SYNC", message, null)
        }
    }


    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        val camera = boundCamera
        if (camera == null || disposed) {
            result.error("CAMERA_NOT_READY", "Camera is not ready for zoom control.", null)
            return
        }
        when (call.method) {
            "getZoomState" -> {
                val state = camera.cameraInfo.zoomState.value
                if (state == null) {
                    result.error("ZOOM_STATE_UNAVAILABLE", "Camera zoom state is not available yet.", null)
                } else {
                    result.success(zoomStateMap(state.minZoomRatio, state.maxZoomRatio, state.zoomRatio))
                }
            }
            "setZoomRatio" -> {
                val ratio = (call.argument<Number>("ratio")?.toFloat())
                if (ratio == null || !ratio.isFinite() || ratio <= 0f) {
                    result.error("INVALID_ZOOM_RATIO", "Zoom ratio must be a finite positive number.", null)
                    return
                }
                val state = camera.cameraInfo.zoomState.value
                if (state == null) {
                    result.error("ZOOM_STATE_UNAVAILABLE", "Camera zoom state is not available yet.", null)
                    return
                }
                val clamped = ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
                camera.cameraControl.setZoomRatio(clamped).addListener({
                    if (disposed) return@addListener
                    val updated = camera.cameraInfo.zoomState.value
                    if (updated == null) {
                        result.error("ZOOM_STATE_UNAVAILABLE", "Zoom applied but state is unavailable.", null)
                    } else {
                        result.success(zoomStateMap(updated.minZoomRatio, updated.maxZoomRatio, updated.zoomRatio))
                    }
                }, ContextCompat.getMainExecutor(context))
            }
            else -> result.notImplemented()
        }
    }

    private fun zoomStateMap(min: Float, max: Float, current: Float): Map<String, Double> = mapOf(
        "minZoomRatio" to min.toDouble(),
        "maxZoomRatio" to max.toDouble(),
        "zoomRatio" to current.toDouble()
    )

    override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
        eventSink = events
    }

    override fun onCancel(arguments: Any?) {
        eventSink = null
    }

    override fun getView(): android.view.View = previewView

    override fun dispose() {
        disposed = true
        eventSink = null
        methodChannel.setMethodCallHandler(null)
        boundCamera = null
        cameraProvider?.unbindAll()
        cameraExecutor.shutdown()
    }
}
