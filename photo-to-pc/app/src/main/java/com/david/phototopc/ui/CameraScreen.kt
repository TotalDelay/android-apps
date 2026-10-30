package com.david.phototopc.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.PhotoLibrary
import com.david.phototopc.data.Pictures
import com.david.phototopc.data.Shot

/**
 * Full-screen viewfinder with a shutter ring, flash, front/back, a gallery button and a settings gear.
 * Taking a picture writes an upright JPEG into the cache folder and calls [onShot]; picking from the
 * gallery (one or more) calls [onPicked] with the pictures' content addresses.
 */
@Composable
fun CameraScreen(onShot: (Shot) -> Unit, onPicked: (List<Uri>) -> Unit, onSettings: () -> Unit, hint: String? = null) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            imageCaptureFlashMode = ImageCapture.FLASH_MODE_OFF
        }
    }
    var flash by remember { mutableStateOf(ImageCapture.FLASH_MODE_OFF) }
    var front by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    var flashWhite by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris -> if (uris.isNotEmpty()) onPicked(uris) }

    DisposableEffect(lifecycle) {
        controller.bindToLifecycle(lifecycle)
        onDispose { controller.unbind() }
    }
    LaunchedEffect(flashWhite) { if (flashWhite) { kotlinx.coroutines.delay(90); flashWhite = false } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    this.controller = controller
                }
            },
        )
        // the brief white blink of a taken picture
        val blink by animateFloatAsState(if (flashWhite) 0.85f else 0f, tween(if (flashWhite) 0 else 220), label = "blink")
        if (blink > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = blink)))

        // top row: flash, settings
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(onClick = {
                flash = when (flash) {
                    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                    else -> ImageCapture.FLASH_MODE_OFF
                }
                controller.imageCaptureFlashMode = flash
            }) {
                Icon(
                    when (flash) { ImageCapture.FLASH_MODE_ON -> Icons.Filled.FlashOn; ImageCapture.FLASH_MODE_AUTO -> Icons.Filled.FlashAuto; else -> Icons.Filled.FlashOff },
                    contentDescription = "Flash", tint = if (flash == ImageCapture.FLASH_MODE_OFF) Paper else Sky,
                )
            }
            RoundButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = Paper) }
        }

        // bottom: hint, shutter, flip
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val msg = error ?: hint
            if (msg != null) {
                Text(
                    msg, color = if (error != null) Rose else Paper.copy(alpha = 0.8f), fontSize = 14.sp,
                    modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 6.dp),
                )
                Spacer(Modifier.height(18.dp))
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                RoundButton(
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 40.dp),
                    onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                ) { Icon(Icons.Filled.PhotoLibrary, contentDescription = "From the gallery", tint = Paper) }
                Shutter(enabled = !taking) {
                    taking = true; error = null; flashWhite = true
                    takeShot(context, controller, front, { shot -> taking = false; onShot(shot) }, { e -> taking = false; error = e })
                }
                RoundButton(
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 40.dp),
                    onClick = {
                        front = !front
                        controller.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    },
                ) { Icon(Icons.Filled.Cameraswitch, contentDescription = "Switch camera", tint = Paper) }
            }
        }
    }
}

@Composable
private fun RoundButton(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f))) { content() }
}

/** The big ring: a thin white ring with a filled disc that shrinks while pressed. */
@Composable
private fun Shutter(enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val inner by animateFloatAsState(if (pressed) 0.78f else 1f, tween(90), label = "shutter")
    val tint by animateColorAsState(if (enabled) Color.White else Fog, label = "shutterTint")
    Box(
        Modifier.size(84.dp).clip(CircleShape).border(4.dp, tint, CircleShape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(66.dp).scale(inner).clip(CircleShape).background(tint).alpha(if (enabled) 1f else 0.6f))
    }
}

private fun takeShot(context: Context, controller: LifecycleCameraController, mirror: Boolean, done: (Shot) -> Unit, failed: (String) -> Unit) {
    val main = ContextCompat.getMainExecutor(context)
    controller.takePicture(main, object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
            Thread {
                try {
                    val shot = writeUpright(context, image, mirror)
                    main.execute { done(shot) }
                } catch (e: Exception) {
                    main.execute { failed("Could not save the picture (${e.message})") }
                } finally { image.close() }
            }.start()
        }
        override fun onError(e: ImageCaptureException) { failed("The camera failed (${e.message})") }
    })
}

/** Rotates the captured JPEG so the file is upright on every viewer, then writes it to the cache. */
private fun writeUpright(context: Context, image: ImageProxy, mirror: Boolean): Shot {
    val buf = image.planes[0].buffer
    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
    val deg = image.imageInfo.rotationDegrees
    val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("not a picture")
    val m = Matrix()
    if (deg != 0) m.postRotate(deg.toFloat())
    if (mirror) m.postScale(-1f, 1f)   // a selfie as the viewfinder showed it
    val out: Bitmap = if (deg != 0 || mirror) Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true) else src
    try { return Pictures.write(context, out, Pictures.stamp()) } finally {
        if (out !== src) src.recycle()
        out.recycle()
    }
}
