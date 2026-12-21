package app.geostamp.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.geostamp.R
import app.geostamp.location.hasPermission
import java.io.File

enum class PhotoRequest { MENU, GALLERY, CAMERA, BATCH }

@Composable
fun PhotoSourcePicker(
    onGallery: () -> Unit,
    onBatch: () -> Unit,
    onCapture: (Uri, Long) -> Unit,
    content: @Composable ((PhotoRequest) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    var camera by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        camera = granted
        denied = !granted
        choosing = !granted
    }
    if (camera && context.hasPermission(Manifest.permission.CAMERA)) {
        CaptureScreen(onClose = { camera = false }) { uri, time ->
            camera = false
            onCapture(uri, time)
        }
        return
    }
    fun pick(request: PhotoRequest) {
        choosing = request == PhotoRequest.MENU
        when (request) {
            PhotoRequest.MENU -> return
            PhotoRequest.GALLERY -> onGallery()
            PhotoRequest.BATCH -> onBatch()
            PhotoRequest.CAMERA -> {
                if (context.hasPermission(Manifest.permission.CAMERA)) camera = true
                else permission.launch(Manifest.permission.CAMERA)
            }
        }
    }
    content(::pick)
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.photo_source)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (denied) Text(stringResource(R.string.camera_denied), color = MaterialTheme.colorScheme.error)
                    Button(onClick = { pick(PhotoRequest.CAMERA) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.take_photo))
                    }
                    OutlinedButton(onClick = { pick(PhotoRequest.GALLERY) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.gallery))
                    }
                    FilledTonalButton(onClick = { pick(PhotoRequest.BATCH) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.batch_photos))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun CaptureScreen(onClose: () -> Unit, onCapture: (Uri, Long) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = ContextCompat.getMainExecutor(context)
    val controller = remember(context) { LifecycleCameraController(context).apply {
        setEnabledUseCases(CameraController.IMAGE_CAPTURE)
    } }
    var ready by remember { mutableStateOf(false) }
    var canFlip by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val active = remember(controller) { mutableStateOf(true) }
    DisposableEffect(controller, owner) {
        active.value = true
        val future = controller.initializationFuture
        future.addListener({
            if (active.value) {
                try {
                    future.get()
                    val back = controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    val front = controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    check(back || front)
                    if (!back) controller.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
                    controller.bindToLifecycle(owner)
                    canFlip = back && front
                    ready = true
                } catch (_: Exception) {
                    error = true
                }
            }
        }, executor)
        onDispose {
            active.value = false
            controller.unbind()
        }
    }
    BackHandler { if (!taking) onClose() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            AndroidView(
                factory = { PreviewView(it).apply {
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    this.controller = controller
                } },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            if (error) Text(stringResource(R.string.camera_failed), color = MaterialTheme.colorScheme.error)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose, enabled = !taking) { Text(stringResource(R.string.cancel)) }
                Button(enabled = ready && !taking, onClick = {
                    taking = true
                    error = false
                    val time = System.currentTimeMillis()
                    val file = File(context.cacheDir, "capture-$time.jpg")
                    try {
                        controller.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), executor,
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    if (active.value) onCapture(Uri.fromFile(file), time) else file.delete()
                                }
                                override fun onError(exception: ImageCaptureException) {
                                    file.delete()
                                    error = true
                                    taking = false
                                }
                            })
                    } catch (_: Exception) {
                        file.delete()
                        error = true
                        taking = false
                    }
                }) { Text(stringResource(if (taking) R.string.saving else R.string.capture)) }
                TextButton(enabled = canFlip && !taking, onClick = {
                    val back = CameraSelector.DEFAULT_BACK_CAMERA
                    controller.cameraSelector = if (controller.cameraSelector == back) CameraSelector.DEFAULT_FRONT_CAMERA else back
                }) { Text(stringResource(R.string.flip)) }
            }
        }
    }
}
