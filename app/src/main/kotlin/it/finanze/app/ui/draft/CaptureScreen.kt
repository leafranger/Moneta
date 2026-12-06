package it.finanze.app.ui.draft

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fotocamera a tutto schermo con una guida per inquadrare lo scontrino; lo scatto esce già compresso
 * (lato lungo 2048 px, JPEG 85). Senza il permesso mostra un messaggio con il pulsante per le impostazioni.
 */
@Composable
fun CaptureScreen(onPhoto: (ByteArray) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    // Tornando dalle impostazioni il permesso può essere cambiato
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            ask.launch(Manifest.permission.CAMERA)
        }
    }
    var unreadable by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val bytes = loadPickedImage(context.contentResolver, uri)
            if (bytes != null) onPhoto(bytes) else unreadable = true
        }
    }
    val openGallery = {
        unreadable = false
        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) Camera(onPhoto, openGallery, unreadable) else NoPermission(context, openGallery, unreadable)
        IconButton(onClick = onClose, Modifier.safeDrawingPadding().padding(8.dp).align(Alignment.TopStart)) {
            Icon(Icons.Rounded.Close, contentDescription = "Chiudi", tint = Color.White)
        }
    }
}

@Composable
private fun GalleryButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) {
        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text("Galleria", color = Color.White, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun UnreadableNote() {
    Text("Non riesco a leggere questa foto.", color = Color.White, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun NoPermission(context: Context, onGallery: () -> Unit, unreadable: Boolean) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Serve il permesso della fotocamera per fotografare lo scontrino.",
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
        )
        TextButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }) { Text("Apri le impostazioni") }
        GalleryButton(onGallery)
        if (unreadable) UnreadableNote()
    }
}

@Composable
private fun Camera(onPhoto: (ByteArray) -> Unit, onGallery: () -> Unit, unreadable: Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    var failed by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val preview = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    LaunchedEffect(lifecycle) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val provider = future.get()
                val p = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                provider.unbindAll()
                provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, p, capture)
            } catch (e: Exception) {
                failed = true
            }
        }, ContextCompat.getMainExecutor(context))
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ preview }, Modifier.fillMaxSize())
        // Guida: lo scontrino sta in piedi, stretto e lungo
        Box(
            Modifier.align(Alignment.Center).fillMaxHeight(0.7f).fillMaxWidth(0.6f)
                .border(BorderStroke(2.dp, Color.White.copy(alpha = 0.8f)), RoundedCornerShape(12.dp)),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (failed) "La fotocamera non si avvia." else "Inquadra tutto lo scontrino",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Box(Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        capturing = true
                        capture.takePicture(
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    // Conversione, scala e JPEG fuori dal thread principale
                                    scope.launch {
                                        val bytes = withContext(Dispatchers.Default) {
                                            try {
                                                compressForDraft(image.toBitmap(), image.imageInfo.rotationDegrees)
                                            } finally {
                                                image.close()
                                            }
                                        }
                                        onPhoto(bytes)
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    failed = true
                                    capturing = false
                                }
                            },
                        )
                    },
                    enabled = !failed && !capturing,
                    shape = CircleShape,
                    modifier = Modifier.size(72.dp).align(Alignment.Center),
                ) {}
                GalleryButton(onGallery, Modifier.align(Alignment.CenterStart).padding(start = 24.dp))
            }
            if (unreadable) UnreadableNote()
        }
    }
}
