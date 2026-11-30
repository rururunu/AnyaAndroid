package ai.anya.companion.feature.pairing

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ai.anya.companion.core.designsystem.haptic.rememberAnyaHaptics
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.Size
import java.util.concurrent.atomic.AtomicBoolean

private val ScannerBackground = Color(0xFF151516)

@Composable
internal fun QrScanScreen(onResult: (String) -> Unit, onCancel: () -> Unit, onManualEntry: () -> Unit) {
    BackHandler(onBack = onCancel)
    val host = LocalContext.current
    val rootView = LocalView.current
    val owner = LocalLifecycleOwner.current
    val feedback = rememberAnyaHaptics()
    val latestResult by rememberUpdatedState(onResult)
    val hasFlash = remember(host) { host.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH) }
    var barcodeView by remember { mutableStateOf<BarcodeView?>(null) }
    var frame by remember { mutableStateOf<Rect?>(null) }
    var failed by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val handled = remember { AtomicBoolean() }

    DisposableEffect(host, rootView) {
        val window = generateSequence<Context>(host) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, rootView) }
        val lightStatus = bars?.isAppearanceLightStatusBars == true
        val lightNavigation = bars?.isAppearanceLightNavigationBars == true
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            bars?.isAppearanceLightStatusBars = lightStatus
            bars?.isAppearanceLightNavigationBars = lightNavigation
        }
    }
    DisposableEffect(owner, barcodeView) {
        val camera = barcodeView ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (!handled.get()) camera.resume()
                Lifecycle.Event.ON_PAUSE -> {
                    torch = false
                    camera.setTorch(false)
                    camera.pause()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            camera.pause()
        }
    }

    Column(Modifier.fillMaxSize().background(ScannerBackground).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp)) {
            IconButton(onClick = { feedback.buttonPress(); onCancel() }, modifier = Modifier.align(Alignment.CenterStart)) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.pairing_close), Modifier.size(30.dp), tint = Color.White)
            }
            Text(stringResource(R.string.pairing_scan_title),
                Modifier.align(Alignment.Center).padding(horizontal = 52.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium, color = Color.White, textAlign = TextAlign.Center)
            if (hasFlash && !failed) {
                IconToggleButton(
                    checked = torch, enabled = ready, modifier = Modifier.align(Alignment.CenterEnd),
                    onCheckedChange = { enabled ->
                        feedback.selection()
                        torch = enabled
                        barcodeView?.setTorch(enabled)
                    },
                ) {
                    Icon(if (torch) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                        stringResource(if (torch) R.string.pairing_torch_off else R.string.pairing_torch_on),
                        tint = if (ready) Color.White else Color.Gray)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
            if (failed) {
                Text(stringResource(R.string.scanner_camera_unavailable), Modifier.padding(24.dp),
                    color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
            } else {
                val side = minOf(maxWidth * .70f, maxHeight * .76f, 300.dp)
                val sidePx = with(androidx.compose.ui.platform.LocalDensity.current) { side.roundToPx().coerceAtLeast(1) }
                key(sidePx) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            BarcodeView(context).apply {
                                layoutParams = ViewGroup.LayoutParams(-1, -1)
                                framingRectSize = Size(sidePx, sidePx)
                                decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                                addStateListener(object : CameraPreview.StateListener {
                                    override fun previewSized() { frame = framingRect?.let { Rect(it) } }
                                    override fun previewStarted() { ready = true }
                                    override fun previewStopped() { ready = false }
                                    override fun cameraError(error: Exception) { failed = true; ready = false }
                                    override fun cameraClosed() = Unit
                                })
                                decodeContinuous(BarcodeCallback { result ->
                                    val text = result?.text?.trim().orEmpty()
                                    if (text.isNotEmpty() && handled.compareAndSet(false, true)) {
                                        pause()
                                        latestResult(text)
                                    }
                                })
                                barcodeView = this
                            }
                        },
                    )
                }
                frame?.let { ScannerFrame(it) }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!failed) Text(stringResource(R.string.pairing_scan_align), color = Color.White,
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            TextButton(
                onClick = { feedback.buttonPress(); onManualEntry() },
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                shape = CircleShape,
            ) {
                Text(stringResource(R.string.scanner_manual_entry), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ScannerFrame(frame: Rect) {
    Canvas(Modifier.fillMaxSize()) {
        val x = frame.left.toFloat()
        val y = frame.top.toFloat()
        val right = frame.right.toFloat()
        val bottom = frame.bottom.toFloat()
        val radius = minOf(16.dp.toPx(), frame.width() / 6f, frame.height() / 6f)
        val corner = CornerRadius(radius)
        val opening = androidx.compose.ui.geometry.Rect(x, y, right, bottom)
        val mask = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
            addRoundRect(RoundRect(opening, corner))
        }
        drawPath(mask, Color.Black.copy(alpha = .54f))
        val arm = radius * 1.8f
        val corners = Path().apply {
            moveTo(x, y + arm); lineTo(x, y + radius); quadraticTo(x, y, x + radius, y); lineTo(x + arm, y)
            moveTo(right - arm, y); lineTo(right - radius, y); quadraticTo(right, y, right, y + radius); lineTo(right, y + arm)
            moveTo(right, bottom - arm); lineTo(right, bottom - radius); quadraticTo(right, bottom, right - radius, bottom); lineTo(right - arm, bottom)
            moveTo(x + arm, bottom); lineTo(x + radius, bottom); quadraticTo(x, bottom, x, bottom - radius); lineTo(x, bottom - arm)
        }
        drawPath(corners, Color.White, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
    }
}
