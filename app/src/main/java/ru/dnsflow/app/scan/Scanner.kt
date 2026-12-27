package ru.dnsflow.app.scan

import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.android.gms.tasks.Tasks
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import ru.dnsflow.app.App
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking
import java.util.concurrent.Executors

/**
 * Live camera preview that reports decoded codes as (raw text, zxing format name).
 * The same value is not reported again for [repeatMs] so a code held in front of the
 * camera is accepted once.
 */
@Composable
fun ScannerView(
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    torch: Boolean = false,
    repeatMs: Long = 3000,
    /** Chooses one of the codes seen in the same frame (raw, format); default = the first. */
    pick: (List<Pair<String, String>>) -> Pair<String, String>? = { it.firstOrNull() },
    /** A QR is in view but does not decode (damaged label); null = don't look for that. */
    onUnreadableQr: (() -> Unit)? = null,
    onCode: (raw: String, format: String) -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    Box(modifier.clipToBounds().background(Color.Black), contentAlignment = Alignment.Center) {
        if (granted) {
            CameraPreview(paused, torch, repeatMs, pick, onUnreadableQr, onCode)
            // Dim outside the real scanning region so it is unmistakable where the scanner reads.
            Canvas(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            ) {
                drawRect(Color(0x66000000))
                val rw = size.width * ScanRegion.FRAME_WIDTH_FRACTION
                val rh = size.height * ScanRegion.FRAME_HEIGHT_FRACTION
                val left = (size.width - rw) / 2f
                val top = (size.height - rh) / 2f
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(left, top),
                    size = ComposeSize(rw, rh),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    blendMode = BlendMode.Clear,
                )
            }
            // Aiming frame matching ScanRegion filter exactly.
            Box(
                Modifier
                    .fillMaxWidth(ScanRegion.FRAME_WIDTH_FRACTION)
                    .fillMaxHeight(ScanRegion.FRAME_HEIGHT_FRACTION)
                    .border(2.dp, if (paused) Color.Gray else Color(0xFFFC8507), RoundedCornerShape(12.dp))
            )
        } else {
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.padding(16.dp)) {
                Text("Разрешить камеру")
            }
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraPreview(
    paused: Boolean,
    torch: Boolean,
    repeatMs: Long,
    pick: (List<Pair<String, String>>) -> Pair<String, String>?,
    onUnreadableQr: (() -> Unit)?,
    onCode: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnCode by rememberUpdatedState(onCode)
    val currentPick by rememberUpdatedState(pick)
    val currentPaused by rememberUpdatedState(paused)
    val currentUnreadable by rememberUpdatedState(onUnreadableQr)
    // COMPATIBLE (TextureView) keeps the preview inside its bounds; the default
    // SurfaceView drew over the top bar and the list on MIUI.
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val scanner = BarcodeScanning.getClient()
        var lastValue = ""
        var lastAt = 0L
        val confirm = ReadConfirm()
        val watch = UnreadableQrWatch()
        var lastProbe = 0L
        // Reads the big printed number when the QR next to it does not decode; made on first use.
        val text by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
        run {
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { proxy ->
                val media = proxy.image
                if (media == null || currentPaused) {
                    proxy.close(); return@setAnalyzer
                }
                // Nothing has decoded for a moment: is a cargo label in view whose QR won't read?
                // Signs: the QR's corner squares, or the label's big 9-digit number.
                val probeAt = System.currentTimeMillis()
                val probing = currentUnreadable != null && probeAt - lastProbe >= UnreadableQrWatch.PROBE_EVERY_MS && watch.shouldProbe(probeAt)
                var sawSquares = false
                if (probing) {
                    lastProbe = probeAt
                    val plane = proxy.planes[0]
                    val w = proxy.width
                    val h = proxy.height
                    val y = ByteArray(w * h)
                    val buf = plane.buffer
                    for (r in 0 until h) { buf.position(r * plane.rowStride); buf.get(y, r * w, w) }
                    sawSquares = QrProbe.seesQr(y, w, h)
                }
                val rot = proxy.imageInfo.rotationDegrees
                val imgW = if (rot == 90 || rot == 270) proxy.height else proxy.width
                val imgH = if (rot == 90 || rot == 270) proxy.width else proxy.height
                val viewW = previewView.width
                val viewH = previewView.height
                val input = InputImage.fromMediaImage(media, rot)
                val read = scanner.process(input)
                val words = if (probing && !sawSquares) text.process(input) else null
                read
                    .addOnSuccessListener { codes ->
                        // Ignore barcodes outside the visible orange aiming frame so neighboring boxes are never read.
                        val inside = codes.filter { c ->
                            val box = c.boundingBox ?: return@filter true
                            ScanRegion.isInsideAimFrame(
                                centerX = box.exactCenterX(),
                                centerY = box.exactCenterY(),
                                imgW = imgW,
                                imgH = imgH,
                                viewW = viewW,
                                viewH = viewH,
                            )
                        }
                        if (inside.any { !it.rawValue.isNullOrEmpty() || (it.rawBytes?.isNotEmpty() == true) }) watch.decoded(System.currentTimeMillis())
                        val seen = inside.mapNotNull { c -> decodeBarcodeText(c)?.let { it to Codes.formatName(c.format) } }
                        val (raw, format) = currentPick(seen) ?: return@addOnSuccessListener
                        val now = System.currentTimeMillis()
                        if (currentPaused) return@addOnSuccessListener
                        if (!confirm.feed(now, raw, format)) return@addOnSuccessListener
                        if (raw == lastValue && now - lastAt < repeatMs) {
                            lastAt = now // keep suppressing while the code stays in view
                            return@addOnSuccessListener
                        }
                        if (now - lastAt < 700) return@addOnSuccessListener
                        lastValue = raw
                        lastAt = now
                        currentOnCode(raw, format)
                    }
                // The frame stays open until both readers are done with it; a failed task must close it too.
                Tasks.whenAllComplete(listOfNotNull(read, words)).addOnCompleteListener {
                    if (probing) {
                        val sawNumber = words?.takeIf { it.isSuccessful }?.result?.text?.let(QrProbe::hasPlaceNumber) == true
                        val decodedNow = read.isSuccessful && read.result.any { !it.rawValue.isNullOrEmpty() }
                        if (!decodedNow && watch.probed(probeAt, sawSquares || sawNumber)) {
                            ContextCompat.getMainExecutor(context).execute { if (!currentPaused) currentUnreadable?.invoke() }
                        }
                    }
                    proxy.close()
                }
            }
            val release = bindBackCamera(context, lifecycleOwner, listOf(preview, analysis)) { camera = it }
            onDispose {
                release()
                analysis.clearAnalyzer()
                scanner.close()
                executor.shutdown()
            }
        }
    }

    LaunchedEffect(camera, torch) {
        camera?.let { if (it.cameraInfo.hasFlashUnit()) it.cameraControl.enableTorch(torch) }
    }

    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/**
 * Sound + vibration after a scan. The beep goes on the media stream so it is heard on a phone
 * set to vibrate; an error buzzes long twice, an OK once briefly — easy to tell apart in gloves.
 */
object Feedback {
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull() }

    fun ok(context: Context) = play(context, ToneGenerator.TONE_PROP_BEEP, 120, longArrayOf(0, 60))

    fun error(context: Context) = play(context, ToneGenerator.TONE_SUP_ERROR, 500, longArrayOf(0, 400, 150, 400))

    private fun play(context: Context, toneType: Int, toneMs: Int, pattern: LongArray) {
        val prefs = App.instance.prefs
        if (prefs.sound) tone?.startTone(toneType, toneMs)
        if (prefs.vibrate) {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        }
    }
}

/**
 * Extracts text from an ML Kit [Barcode]. For GS1 DataMatrix codes, falls back to [Barcode.getRawBytes]
 * (ISO-8859-1) when [Barcode.getRawValue] contains replacement chars or drops valid marking structure,
 * and logs non-printable characters once to diagnose scanner issues.
 */
private fun decodeBarcodeText(c: Barcode): String? {
    val rawVal = c.rawValue?.takeIf { it.isNotEmpty() }
    if (c.format != Barcode.FORMAT_DATA_MATRIX) return rawVal
    val bytesText = c.rawBytes?.takeIf { it.isNotEmpty() }?.let { String(it, Charsets.ISO_8859_1) }
    val chosen = when {
        rawVal == null -> bytesText
        rawVal.contains('\uFFFD') && bytesText != null -> bytesText
        Marking.parse(rawVal) == null && bytesText != null && Marking.parse(bytesText) != null -> bytesText
        else -> rawVal
    } ?: return null
    if (Marking.parse(chosen) != null && Marking.hasStrayChars(chosen)) {
        val desc = chosen.map { if (it < ' ' || it == '\u007F' || it == '\uFFFD') "<${it.code}>" else it }.joinToString("")
        android.util.Log.d("Scanner", "DataMatrix marking had stray chars before normalize: $desc")
    }
    return chosen
}
