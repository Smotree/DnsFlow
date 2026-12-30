package ru.dnsflow.app.picker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ru.dnsflow.app.data.CellCodes
import ru.dnsflow.app.data.CellKind
import ru.dnsflow.app.data.CellsRepo
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.scan.Feedback
import ru.dnsflow.app.scan.ScannerView
import ru.dnsflow.app.ui.AppTheme
import ru.dnsflow.app.ui.CameraChip
import ru.dnsflow.app.ui.Orange
import ru.dnsflow.app.ui.ProblemRed

/**
 * Translucent floating QR-scanner card displayed directly over Веб-база.
 *
 * Launching the camera inside a lightweight translucent `singleInstance` activity avoids
 * Android 14/15 & MIUI restrictions on opening CameraX from a background overlay service,
 * while visually keeping the user right inside Веб-база. Scanning a `CELL:...` QR saves the
 * placement and closes immediately back to Веб-база.
 */
class OverlayScanActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()

        setContent {
            AppTheme {
                OverlayScanCard(
                    initialCode = code,
                    initialName = name,
                    onDone = { finish() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PickerState.setOverlayScanActive(true)
    }

    override fun onPause() {
        PickerState.setOverlayScanActive(false)
        super.onPause()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_CODE = "overlay_scan_code"
        const val EXTRA_NAME = "overlay_scan_name"
    }
}

@Composable
private fun OverlayScanCard(
    initialCode: String,
    initialName: String,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCamera = granted
    }
    LaunchedEffect(Unit) {
        if (!hasCamera) camLauncher.launch(Manifest.permission.CAMERA)
    }

    var productCode by remember { mutableStateOf(initialCode) }
    var productName by remember { mutableStateOf(initialName) }
    var kind by remember { mutableStateOf(CellKind.PRODUCT) }
    var torch by remember { mutableStateOf(false) }
    var manualCell by remember { mutableStateOf("") }
    var status by remember {
        mutableStateOf(if (initialCode.isNotBlank()) "Наведите камеру на QR ячейки (CELL:…)" else "Сканируйте товар или QR ячейки")
    }
    var statusError by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun saveToCell(cellCode: String) {
        if (saving) return
        val code = productCode.trim()
        if (code.isBlank()) {
            status = "Сначала укажите или отсканируйте код товара"
            statusError = true
            Feedback.error(context)
            return
        }
        saving = true
        scope.launch {
            val norm = CellCodes.normalize(cellCode)
            val saved = CellsRepo.placeInCell(
                productCode = code,
                ean = null,
                productName = productName,
                cellCode = norm,
                kind = kind,
                note = "",
                incrementQty = true,
            )
            Feedback.ok(context)
            val qtyText = if (saved.qty > 1) " · ×${saved.qty}" else ""
            Toast.makeText(context, "✓ $code → $norm (${kind.title}$qtyText)", Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    // Full-screen translucent tap-outside catcher so tapping beside the card returns to Веб-база.
    Box(
        Modifier.fillMaxSize()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDone,
            )
            .imePadding()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {},
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (productCode.isNotBlank()) "В ячейку · $productCode" else "Положить в ячейку",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black,
                    )
                    if (productName.isNotBlank()) {
                        Text(productName, fontSize = 12.sp, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = onDone) { Text("Закрыть", color = Orange, fontWeight = FontWeight.Bold) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = kind == CellKind.PRODUCT,
                    onClick = { kind = CellKind.PRODUCT },
                    label = { Text("Товар", maxLines = 1) },
                )
                FilterChip(
                    selected = kind == CellKind.DOP_STOCK,
                    onClick = { kind = CellKind.DOP_STOCK },
                    label = { Text("Доп. склад", maxLines = 1) },
                )
                FilterChip(
                    selected = kind == CellKind.EMPTY_BOX,
                    onClick = { kind = CellKind.EMPTY_BOX },
                    label = { Text("Пустая", maxLines = 1) },
                )
            }

            if (hasCamera) {
                Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(12.dp))) {
                    ScannerView(
                        modifier = Modifier.fillMaxSize(),
                        paused = saving,
                        torch = torch,
                        pick = { codes ->
                            codes.firstOrNull { CellCodes.isCellCode(it.first) }
                                ?: if (productCode.isBlank()) Codes.pick(codes, waitingForEan = true) else null
                        },
                        onCode = { raw, format ->
                            val cell = CellCodes.parseQr(raw)
                            val localQr = if (format == "QR_CODE") ru.dnsflow.app.data.DnsLocalCode.parseQr(raw) else null
                            when {
                                cell != null -> saveToCell(cell)
                                productCode.isBlank() && localQr != null -> {
                                    productCode = localQr
                                    status = "Локальник $localQr — теперь сканируйте QR ячейки"
                                    statusError = false
                                    Feedback.ok(context)
                                }
                                productCode.isBlank() && Codes.isProduct(format) -> {
                                    val code = if (format == "EAN_8") ru.dnsflow.app.data.DnsLocalCode.extract(raw, format) ?: raw else raw
                                    productCode = code
                                    status = "Товар $code — теперь сканируйте QR ячейки"
                                    statusError = false
                                    Feedback.ok(context)
                                }
                                else -> {
                                    status = "Это не QR ячейки (нужен CELL:…)"
                                    statusError = true
                                    Feedback.error(context)
                                }
                            }
                        },
                    )
                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                        CameraChip(if (torch) "свет вкл" else "свет", active = torch) { torch = !torch }
                    }
                }
            } else {
                Button(onClick = { camLauncher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Разрешить камеру")
                }
            }

            Text(status, fontSize = 12.sp, color = if (statusError) ProblemRed else Color.DarkGray)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = manualCell,
                    onValueChange = { manualCell = it },
                    placeholder = { Text("Или вручную: S-A1-02") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = !saving && CellCodes.isValidManual(manualCell),
                    onClick = { saveToCell(manualCell) },
                ) { Text("ОК") }
            }
        }
    }
}
