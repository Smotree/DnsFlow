package ru.dnsflow.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.CellCodes
import ru.dnsflow.app.data.CellKind
import ru.dnsflow.app.data.CellPlacement
import ru.dnsflow.app.data.CellsCloudSync
import ru.dnsflow.app.data.CellsRepo
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.DnsLocalCode
import ru.dnsflow.app.data.ListImportParser
import ru.dnsflow.app.data.LookupStatus
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.StorageZone
import ru.dnsflow.app.export.BtThermalPrinter
import ru.dnsflow.app.export.CellLabelPdf
import ru.dnsflow.app.export.Export
import ru.dnsflow.app.export.LabelSize
import ru.dnsflow.app.picker.PickerState
import ru.dnsflow.app.picker.WhereOverlayService
import ru.dnsflow.app.scan.Feedback
import ru.dnsflow.app.scan.ScannerView
import ru.dnsflow.app.ui.help.ScreenHelp

private enum class CellsTab(val label: String) { LIST("Список"), SCAN("Забивка") }

private enum class ZoneFilter(val label: String) {
    ALL("Все"),
    NO_CODE("Без кода"),
    WAREHOUSE("Склад"),
    GLASS("Стекло"),
    TENT("Тэнт"),
    NOT_IN_CELL("Нет ячейки"),
}

/**
 * Clean Material 3 screen for the **"Ячейки"** module with two focused tabs:
 * - **Список:** calm, full-height list with search, zone chips, shelf header (with 1-tap print & blitz),
 *   and a bottom thumb-zone `+ Положить` FAB.
 * - **Забивка:** dedicated continuous camera scanner (scan shelf QR once → scan every box non-stop)
 *   with a single hero shelf card, crisp 3-way kind selector, live shelf items, and 1-tap batch print.
 */
@Composable
fun CellsScreen(
    initialCode: String = "",
    initialName: String = "",
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val placements by remember { CellsRepo.placements() }.collectAsState(initial = emptyList())
    val products by remember { App.instance.dao.products() }.collectAsState(initial = emptyList())
    val productMap = remember(products) { products.associateBy { it.ean } }
    val overlayState by PickerState.state.collectAsState()
    val cloudStatus by CellsCloudSync.status.collectAsState()

    LaunchedEffect(Unit) {
        CellsCloudSync.refreshPendingCount()
        CellsCloudSync.pullInBackgroundIfStale()
    }
    LaunchedEffect(products.size, placements.size) {
        CellsRepo.syncMissingCodesFromProducts()
    }

    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) overlayOk = Settings.canDrawOverlays(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    var tab by rememberSaveable { mutableStateOf(CellsTab.LIST) }
    var query by rememberSaveable { mutableStateOf(initialCode) }
    var filter by remember { mutableStateOf(ZoneFilter.ALL) }
    var torch by rememberSaveable { mutableStateOf(false) }
    var showLabelsDialog by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    var activeShelf by rememberSaveable { mutableStateOf<String?>(null) }
    var activeKind by remember { mutableStateOf(CellKind.PRODUCT) }
    var takeAwayMode by rememberSaveable { mutableStateOf(false) }
    var scanFeedback by remember { mutableStateOf("Наведите рамку на QR полки") }
    var scanFeedbackError by remember { mutableStateOf(false) }
    var scanFeedbackOk by remember { mutableStateOf(false) }

    var placingProduct by remember {
        mutableStateOf(
            initialCode.takeIf { it.isNotBlank() }?.let { PendingProduct(code = it, ean = null, name = initialName, dialogOpen = true) }
        )
    }
    var movingPlacement by remember { mutableStateOf<CellPlacement?>(null) }
    var editingPlacement by remember { mutableStateOf<CellPlacement?>(null) }
    var printingBatch by remember { mutableStateOf(false) }

    val noCodeCount = remember(placements) { placements.count { it.productCode.isBlank() } }

    fun okMsg(msg: String) {
        scanFeedback = msg; scanFeedbackOk = true; scanFeedbackError = false; Feedback.ok(context)
    }

    fun errMsg(msg: String) {
        scanFeedback = msg; scanFeedbackOk = false; scanFeedbackError = true; Feedback.error(context)
    }

    fun printCellStickers(cellCode: String) {
        val prefs = App.instance.prefs
        if (prefs.btPrinterAddress.isBlank()) {
            showLabelsDialog = true
            Toast.makeText(context, "Выберите Bluetooth-принтер", Toast.LENGTH_SHORT).show()
            return
        }
        val rows = placements.filter { !it.notInCell && it.cellCode == cellCode && it.kind != CellKind.EMPTY_BOX.name }
        val stickers = rows.flatMap { r ->
            val c = r.productCode.filter(Char::isDigit)
            if (c.length !in 6..8) emptyList()
            else {
                val name = r.productName.ifBlank { r.ean?.let { productMap[it]?.name }.orEmpty() }
                List(r.qty.coerceAtLeast(1)) { c to name }
            }
        }
        if (stickers.isEmpty()) {
            Toast.makeText(context, "В ячейке $cellCode нет товаров с кодом", Toast.LENGTH_SHORT).show()
            return
        }
        printingBatch = true
        scope.launch {
            val res = BtThermalPrinter.printLocalStickersBatch(context, prefs.btPrinterAddress, stickers)
            printingBatch = false
            val msg = when (res) {
                is BtThermalPrinter.PrintResult.Ok -> "✓ Напечатано: ${stickers.size} шт. ($cellCode)"
                is BtThermalPrinter.PrintResult.Error -> res.message
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun placeIntoActiveShelf(shelf: String, code: String, ean: String?, name: String) {
        scope.launch {
            if (takeAwayMode) {
                val res = CellsRepo.decrementFromShelf(shelf, code, ean, activeKind)
                val label = code.ifBlank { ean.orEmpty() }
                if (res == null) {
                    errMsg("На полке $shelf нет товара $label")
                } else {
                    val (_, remaining) = res
                    val tail = if (remaining > 0) "осталось $remaining шт." else "убрано с полки"
                    okMsg("−1 · $label · $tail")
                }
                return@launch
            }
            val saved = CellsRepo.placeInCell(
                productCode = code,
                ean = ean,
                productName = name,
                cellCode = shelf,
                kind = activeKind,
                note = "",
                incrementQty = true,
            )
            val label = code.ifBlank { ean.orEmpty() }
            val qtyPart = if (saved.qty > 1) " · ×${saved.qty}" else ""
            val namePart = name.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            okMsg("✓ $label$qtyPart$namePart")
        }
    }

    fun handleScan(raw: String, format: String) {
        val cell = CellCodes.parseQr(raw)
        if (cell != null) {
            val moving = movingPlacement
            if (moving != null) {
                scope.launch {
                    CellsRepo.movePlacement(moving.id, cell)
                    okMsg("✓ Перемещено в $cell")
                    movingPlacement = null
                    tab = CellsTab.LIST
                    query = cell
                }
                return
            }
            activeShelf = cell
            okMsg("Полка $cell выбрана — сканируйте товары")
            return
        }
        val shelf = activeShelf ?: run {
            errMsg("Сначала отсканируйте QR полки (CELL:…)")
            return
        }
        val localQr = if (format == "QR_CODE") DnsLocalCode.parseQr(raw) else null
        if (localQr != null) {
            val ean8 = DnsLocalCode.toEan8(localQr)
            val name = ean8?.let { productMap[it]?.name }.orEmpty()
            ean8?.let { App.instance.lookup.request(it) }
            placeIntoActiveShelf(shelf, localQr, ean8, name)
            return
        }
        val marking = if (Marking.isMarking(raw, format)) Marking.parse(raw) else null
        if (marking != null) {
            val prod = productMap[marking.ean]
            val code = prod?.code?.substringBefore(" / ").orEmpty()
            App.instance.lookup.request(marking.ean)
            placeIntoActiveShelf(shelf, code, marking.ean, prod?.name.orEmpty())
            return
        }
        if (Codes.isProduct(format)) {
            val localCode = if (format == "EAN_8") ListImportParser.localCodeOf(raw).orEmpty() else ""
            val prod = productMap[raw]
            val resolvedCode = prod?.code?.substringBefore(" / ").orEmpty().ifBlank { localCode }
            App.instance.lookup.request(raw)
            placeIntoActiveShelf(shelf, resolvedCode, raw, prod?.name.orEmpty())
            return
        }
        errMsg("Не похоже на QR полки, локальник или EAN")
    }

    Scaffold(
        containerColor = Surfaces.Screen,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            TopBar(
                title = if (tab == CellsTab.SCAN && activeShelf != null) "Полка $activeShelf" else "Ячейки",
                subtitle = when {
                    tab == CellsTab.SCAN -> "Скан полки → товары подряд"
                    cloudStatus.syncing -> "Синхронизация базы…"
                    cloudStatus.pendingCount > 0 -> "В очереди на отправку: ${cloudStatus.pendingCount}"
                    else -> "Склад · Стекло · Тэнт"
                },
                onBack = onBack,
                help = ScreenHelp.CELLS,
            ) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, "Ещё", tint = Color.White)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (CellsCloudSync.isConfigured) {
                            DropdownMenuItem(
                                text = { Text("Синхронизировать базу") },
                                onClick = {
                                    menuOpen = false
                                    scope.launch {
                                        val res = CellsCloudSync.syncNow(forcePull = true)
                                        val msg = res.fold(
                                            onSuccess = { "✓ $it" },
                                            onFailure = { it.message ?: "Ошибка синхронизации" },
                                        )
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Печать этикеток (43×25 / 100×70)") },
                            onClick = { menuOpen = false; showLabelsDialog = true },
                        )
                        val whereShowing = overlayState.wherePinned || (WhereOverlayService.canAutoRun(context) && !overlayState.whereDismissedForRun)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when {
                                        !overlayOk -> "Разрешить кнопку «Где?»"
                                        whereShowing -> "Скрыть кнопку «Где?»"
                                        !overlayState.serviceConnected -> "Включить автопоказ «Где?»"
                                        else -> "Показать кнопку «Где?»"
                                    }
                                )
                            },
                            onClick = {
                                menuOpen = false
                                when {
                                    !overlayOk -> context.startActivity(
                                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                    )
                                    whereShowing -> {
                                        PickerState.setWherePinned(false)
                                        PickerState.setWhereDismissedForRun(true)
                                        WhereOverlayService.sync(context)
                                    }
                                    !overlayState.serviceConnected -> context.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    )
                                    else -> {
                                        PickerState.setWhereDismissedForRun(false)
                                        PickerState.setWherePinned(true)
                                        WhereOverlayService.sync(context)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (tab == CellsTab.LIST) {
                ExtendedFloatingActionButton(
                    onClick = {
                        placingProduct = PendingProduct(
                            code = CellCodes.extractProductCode(query).orEmpty(),
                            ean = null,
                            name = "",
                            dialogOpen = true,
                        )
                    },
                    containerColor = Orange,
                    contentColor = Color.White,
                    modifier = Modifier.navigationBarsPadding(),
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("Положить", fontWeight = FontWeight.SemiBold) },
                )
            }
        },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            // Subtle 1-line warning ONLY when overlay/accessibility setup isn't finished yet.
            if (!overlayOk || !overlayState.serviceConnected) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(Color(0xFFFFF3E0))
                        .clickable {
                            val action = if (!overlayOk) {
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            } else {
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            }
                            context.startActivity(action)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (!overlayOk) "Включите «Поверх окон» для кнопки «Где?»"
                        else "Включите Спец. возможности для автопоказа «Где?»",
                        fontSize = 12.sp,
                        color = Color(0xFF8D4E00),
                        modifier = Modifier.weight(1f),
                    )
                    Text("Настроить", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Orange)
                }
            }

            // Crisp 2-tab Material 3 segmented switcher (replaces stacked buttons & banners).
            SingleChoiceSegmentedButtonRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                CellsTab.entries.forEachIndexed { idx, t ->
                    SegmentedButton(
                        selected = tab == t,
                        onClick = { tab = t },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = CellsTab.entries.size),
                        label = { Text(t.label, fontWeight = FontWeight.SemiBold) },
                    )
                }
            }

            when (tab) {
                CellsTab.LIST -> {
                    val shown = remember(placements, query, filter, productMap) {
                        val q = query.trim().lowercase()
                        placements.filter { row ->
                            val okZone = when (filter) {
                                ZoneFilter.ALL -> true
                                ZoneFilter.NO_CODE -> row.productCode.isBlank()
                                ZoneFilter.WAREHOUSE -> !row.notInCell && row.zone == StorageZone.WAREHOUSE.name
                                ZoneFilter.GLASS -> !row.notInCell && row.zone == StorageZone.GLASS.name
                                ZoneFilter.TENT -> !row.notInCell && row.zone == StorageZone.TENT.name
                                ZoneFilter.NOT_IN_CELL -> row.notInCell
                            }
                            val liveName = row.productName.ifBlank { row.ean?.let { productMap[it]?.name }.orEmpty() }
                            val okQuery = q.isEmpty() ||
                                row.productKey.lowercase().contains(q) ||
                                row.productCode.lowercase().contains(q) ||
                                row.ean?.lowercase()?.contains(q) == true ||
                                row.cellCode?.lowercase()?.contains(q) == true ||
                                liveName.lowercase().contains(q) ||
                                row.note.lowercase().contains(q)
                            okZone && okQuery
                        }
                    }

                    // Search field
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Код, название или ячейка") },
                        leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.Gray) },
                        trailingIcon = {
                            if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("×", fontSize = 18.sp) }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Color.White, RoundedCornerShape(14.dp)),
                    )

                    // Filter chips
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ZoneFilter.entries.forEach { z ->
                            val label = if (z == ZoneFilter.NO_CODE && noCodeCount > 0) "${z.label} ($noCodeCount)" else z.label
                            FilterChip(
                                selected = filter == z,
                                onClick = { filter = z },
                                label = { Text(label, maxLines = 1) },
                            )
                        }
                    }

                    // Contextual shelf card when filtering a single cell code (e.g. `S-A1-08`).
                    val searchedCell = query.trim().takeIf { CellCodes.isValidManual(it) }?.let { CellCodes.normalize(it) }
                    if (searchedCell != null) {
                        val cellRows = remember(placements, searchedCell) {
                            placements.filter { !it.notInCell && it.cellCode == searchedCell }
                        }
                        val totalQty = cellRows.filter { it.kind != CellKind.EMPTY_BOX.name }.sumOf { it.qty }
                        val printableCount = cellRows.filter { it.kind != CellKind.EMPTY_BOX.name && it.productCode.length in 6..8 }.sumOf { it.qty }
                        Card(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(searchedCell, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                    Text("В ячейке: $totalQty шт.", fontSize = 13.sp, color = Color.Gray)
                                }
                                OutlinedButton(
                                    onClick = {
                                        activeShelf = searchedCell
                                        scanFeedback = "Полка $searchedCell — сканируйте товары"
                                        scanFeedbackOk = false
                                        scanFeedbackError = false
                                        tab = CellsTab.SCAN
                                    },
                                ) { Text("Забивать", maxLines = 1) }
                                Button(
                                    enabled = !printingBatch && printableCount > 0,
                                    onClick = { printCellStickers(searchedCell) },
                                ) { Text(if (printingBatch) "…" else "Печать ($printableCount)", maxLines = 1) }
                            }
                        }
                    }

                    if (shown.isEmpty()) {
                        EmptyState(
                            if (placements.isEmpty()) "Ячейки пока пусты" else "Ничего не найдено",
                            if (placements.isEmpty()) "Перейдите на вкладку «Забивка», отсканируйте QR полки и товары подряд." else "Попробуйте другой запрос или фильтр.",
                        )
                    } else {
                        LazyColumn(
                            Modifier.weight(1f),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(shown, key = { it.id }) { row ->
                                val prod = row.ean?.let { productMap[it] }
                                PlacementCard(
                                    row = row,
                                    liveName = row.productName.ifBlank { prod?.name.orEmpty() },
                                    lookupStatus = prod?.status,
                                    onClick = { editingPlacement = row },
                                )
                            }
                        }
                    }
                }

                CellsTab.SCAN -> {
                    val shelf = activeShelf
                    val shelfRows = remember(placements, shelf) {
                        if (shelf == null) emptyList()
                        else placements.filter { !it.notInCell && it.cellCode == shelf }
                    }
                    val totalQty = shelfRows.filter { it.kind != CellKind.EMPTY_BOX.name }.sumOf { it.qty }
                    val printableCount = shelfRows.filter { it.kind != CellKind.EMPTY_BOX.name && it.productCode.length in 6..8 }.sumOf { it.qty }
                    val missingOnShelf = shelfRows.count { it.kind != CellKind.EMPTY_BOX.name && it.productCode.isBlank() }

                    // Generous, clean scanner viewfinder with real aiming frame.
                    Box(
                        Modifier.fillMaxWidth().weight(0.50f).padding(horizontal = 16.dp).clip(RoundedCornerShape(20.dp)),
                    ) {
                        ScannerView(
                            modifier = Modifier.fillMaxSize(),
                            paused = showLabelsDialog || editingPlacement != null,
                            torch = torch,
                            repeatMs = 1800L,
                            pick = { codes ->
                                codes.firstOrNull { CellCodes.isCellCode(it.first) }
                                    ?: Codes.pick(codes, waitingForEan = true)
                            },
                            onCode = ::handleScan,
                        )
                        Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                            CameraChip(if (torch) "свет вкл" else "свет", active = torch) { torch = !torch }
                        }
                    }

                    // Single clean hero status card (zero stacked banners!).
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = when {
                                scanFeedbackError -> Color(0xFFFFEBEE)
                                takeAwayMode && shelf != null -> Color(0xFFFFF3E0)
                                scanFeedbackOk -> Color(0xFFE8F5E9)
                                else -> Color.White
                            },
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (movingPlacement != null) {
                                Text(
                                    "Перенос ${movingPlacement!!.productKey}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp,
                                )
                                Text("Наведите рамку на новый QR ячейки", fontSize = 13.sp, color = Color.DarkGray)
                            } else if (shelf == null) {
                                Text("Шаг 1: отсканируйте QR полки", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(
                                    "После этого полка закрепится, и вы сможете подряд сканировать все товары на ней.",
                                    fontSize = 13.sp,
                                    color = Color.DarkGray,
                                )
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(shelf, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(10.dp))
                                    Badge("$totalQty шт.", Color(0xFF2E7D32))
                                    Spacer(Modifier.weight(1f))
                                    TextButton(
                                        onClick = {
                                            activeShelf = null
                                            scanFeedback = "Наведите рамку на QR полки"
                                            scanFeedbackOk = false
                                            scanFeedbackError = false
                                        },
                                    ) { Text("Сменить", color = Orange, fontWeight = FontWeight.SemiBold) }
                                }

                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    SegmentedButton(
                                        selected = !takeAwayMode,
                                        onClick = { takeAwayMode = false; scanFeedback = "Режим: кладём на $shelf" },
                                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                        label = { Text("+ Кладём", fontWeight = FontWeight.SemiBold, maxLines = 1) },
                                    )
                                    SegmentedButton(
                                        selected = takeAwayMode,
                                        onClick = { takeAwayMode = true; scanFeedback = "Режим: забираем (−1) с $shelf" },
                                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                        label = { Text("− Забираем", fontWeight = FontWeight.SemiBold, maxLines = 1) },
                                    )
                                }

                                if (!takeAwayMode) {
                                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                        CellKind.entries.forEachIndexed { idx, k ->
                                            SegmentedButton(
                                                selected = activeKind == k,
                                                onClick = { activeKind = k },
                                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = CellKind.entries.size),
                                                label = { Text(if (k == CellKind.EMPTY_BOX) "Пустая" else k.title, maxLines = 1, fontSize = 12.sp) },
                                            )
                                        }
                                    }
                                }
                            }

                            Text(
                                scanFeedback,
                                fontSize = 13.sp,
                                color = when {
                                    scanFeedbackError -> ProblemRed
                                    scanFeedbackOk -> Color(0xFF1B5E20)
                                    else -> Color.Gray
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Compact live preview of items on the active shelf.
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(0.32f),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(shelfRows, key = { it.id }) { row ->
                            val prod = row.ean?.let { productMap[it] }
                            PlacementCard(
                                row = row,
                                liveName = row.productName.ifBlank { prod?.name.orEmpty() },
                                lookupStatus = prod?.status,
                                onClick = { editingPlacement = row },
                            )
                        }
                    }

                    // Bottom thumb-zone primary actions.
                    if (shelf != null) {
                        Row(
                            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (missingOnShelf > 0) {
                                OutlinedButton(
                                    onClick = {
                                        filter = ZoneFilter.NO_CODE
                                        query = shelf
                                        tab = CellsTab.LIST
                                    },
                                    modifier = Modifier.height(50.dp),
                                ) { Text("Без кода ($missingOnShelf)", maxLines = 1) }
                            }
                            Button(
                                enabled = !printingBatch && printableCount > 0,
                                onClick = { printCellStickers(shelf) },
                                modifier = Modifier.weight(1f).height(50.dp),
                            ) {
                                Text(
                                    if (printingBatch) "Печатаем…" else "Локальники полки ($printableCount шт.)",
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    placingProduct?.takeIf { it.dialogOpen }?.let { pending ->
        PlaceInCellDialog(
            initial = pending,
            onDismiss = { placingProduct = null },
            onSave = { code, name, cellCode, kind, notInCell, note ->
                placingProduct = null
                scope.launch {
                    if (notInCell) {
                        CellsRepo.markNotInCell(code, pending.ean, name, note)
                        Toast.makeText(context, "Отмечено: не хранится в ячейке", Toast.LENGTH_SHORT).show()
                    } else {
                        CellsRepo.placeInCell(code, pending.ean, name, cellCode, kind, note, incrementQty = true)
                        Toast.makeText(context, "Размещено в ${CellCodes.normalize(cellCode)}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onScanCell = { code, name, kind, note ->
                placingProduct = pending.copy(code = code, name = name, kind = kind, note = note, dialogOpen = false)
                activeKind = kind
                tab = CellsTab.SCAN
                okMsg("Сканируйте QR полки для ${code.ifBlank { pending.ean.orEmpty() }}")
            },
        )
    }

    editingPlacement?.let { row ->
        var newCell by remember(row.id) { mutableStateOf(row.cellCode.orEmpty()) }
        var localCode by remember(row.id) { mutableStateOf(row.productCode) }
        var qty by remember(row.id) { mutableStateOf(row.qty.coerceAtLeast(1)) }
        var note by remember(row.id) { mutableStateOf(row.note) }
        var printingLocal by remember(row.id) { mutableStateOf(false) }
        val prefs = App.instance.prefs
        val resolvedName = row.productName.ifBlank { row.ean?.let { productMap[it]?.name }.orEmpty() }
        AlertDialog(
            onDismissRequest = { editingPlacement = null },
            title = { Text(if (localCode.isNotBlank()) "Товар $localCode" else row.productKey) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (resolvedName.isNotBlank()) Text(resolvedName, fontSize = 14.sp, color = Color.DarkGray)
                    Text(
                        if (row.notInCell) "Статус: Не хранится в ячейке"
                        else "${StorageZone.fromName(row.zone).title} · ${row.cellCode} · ${CellKind.fromName(row.kind).title}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    OutlinedTextField(
                        value = localCode,
                        onValueChange = { localCode = it.filter(Char::isDigit).take(8) },
                        label = { Text("Локальник (код товара 7 цифр)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!row.notInCell) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Количество:", fontSize = 14.sp, modifier = Modifier.weight(1f))
                            OutlinedButton(
                                onClick = { if (qty > 1) qty-- },
                                enabled = qty > 1,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) { Text("−", fontSize = 18.sp) }
                            Text("$qty шт.", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            OutlinedButton(
                                onClick = { qty++ },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) { Text("+", fontSize = 18.sp) }
                        }
                        OutlinedTextField(
                            value = newCell,
                            onValueChange = { newCell = it },
                            label = { Text("Переместить в ячейку") },
                            placeholder = { Text("S-A1-02 / G-04 / T-02-01") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("Пометка") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (localCode.isBlank() && !row.ean.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = {
                                App.instance.lookup.request(row.ean!!, force = true)
                                Toast.makeText(context, "Повторный поиск ${row.ean} запущен…", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Найти код по EAN ещё раз") }
                    }
                    if (localCode.length in 6..8) {
                        Button(
                            enabled = !printingLocal && prefs.btPrinterAddress.isNotBlank(),
                            onClick = {
                                printingLocal = true
                                scope.launch {
                                    val res = BtThermalPrinter.printLocalSticker(context, prefs.btPrinterAddress, localCode, resolvedName)
                                    printingLocal = false
                                    val msg = when (res) {
                                        is BtThermalPrinter.PrintResult.Ok -> "✓ Локальник $localCode напечатан"
                                        is BtThermalPrinter.PrintResult.Error -> res.message
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (prefs.btPrinterAddress.isBlank()) "Сначала выберите принтер" else "Печать локальника 43×25")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                movingPlacement = row
                                editingPlacement = null
                                tab = CellsTab.SCAN
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Скан новой", maxLines = 1) }
                        OutlinedButton(
                            onClick = {
                                scope.launch { CellsRepo.removePlacement(row.id) }
                                editingPlacement = null
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Убрать", color = ProblemRed, maxLines = 1) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cleanCode = localCode.trim().ifBlank { row.productKey }
                    scope.launch {
                        if (row.notInCell) {
                            CellsRepo.markNotInCell(cleanCode, row.ean, resolvedName, note)
                        } else if (CellCodes.isValidManual(newCell)) {
                            CellsRepo.placeInCell(
                                productCode = cleanCode,
                                ean = row.ean,
                                productName = resolvedName,
                                cellCode = newCell,
                                kind = CellKind.fromName(row.kind),
                                note = note,
                                qtyOverride = qty,
                            )
                        }
                    }
                    editingPlacement = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editingPlacement = null }) { Text("Закрыть") } },
        )
    }

    if (showLabelsDialog) {
        CellLabelsDialog(onDismiss = { showLabelsDialog = false })
    }
}

private data class PendingProduct(
    val code: String,
    val ean: String?,
    val name: String,
    val kind: CellKind = CellKind.PRODUCT,
    val note: String = "",
    val dialogOpen: Boolean = false,
) {
    fun label(): String = code.ifBlank { ean.orEmpty() }.ifBlank { "товар" }
}

@Composable
private fun PlacementCard(
    row: CellPlacement,
    liveName: String,
    lookupStatus: LookupStatus?,
    onClick: () -> Unit,
) {
    val zone = StorageZone.fromName(row.zone)
    val kind = CellKind.fromName(row.kind)
    val badgeColor = when {
        row.notInCell -> CommentInk
        zone == StorageZone.WAREHOUSE -> Color(0xFF2E7D32)
        zone == StorageZone.GLASS -> Color(0xFF1565C0)
        else -> Color(0xFFEF6C00)
    }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = if (row.productCode.isBlank()) Color(0xFFFFF8E1) else Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (row.notInCell) "Без ячейки" else row.cellCode.orEmpty(),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier.weight(1f),
                )
                if (row.productCode.isBlank()) Badge("БЕЗ КОДА", Color(0xFFF57C00))
                if (!row.notInCell && row.qty > 1) Badge("×${row.qty}", Color(0xFF37474F))
                Badge(if (row.notInCell) "НЕ В ЯЧЕЙКЕ" else zone.shortTitle, badgeColor)
                if (!row.notInCell && kind == CellKind.EMPTY_BOX) Badge("ПУСТАЯ", Color(0xFF546E7A))
                if (!row.notInCell && kind == CellKind.DOP_STOCK) Badge("ДОП", Color(0xFF1565C0))
            }
            Text(
                buildString {
                    append(row.productCode.ifBlank { row.ean ?: row.productKey })
                    if (liveName.isNotBlank()) append(" · $liveName")
                },
                fontSize = 14.sp,
                color = Color.DarkGray,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.productCode.isBlank()) {
                Text(
                    when (lookupStatus) {
                        LookupStatus.NOT_FOUND -> "Не найден на сайте DNS — нажмите, чтобы вписать 7 цифр кода"
                        LookupStatus.ERROR -> "Нет связи с сайтом — повторим позже или впишите вручную"
                        LookupStatus.FOUND -> "Название найдено, код не определился — нажмите для повтора"
                        else -> "Ищем код товара на сайте…"
                    },
                    fontSize = 11.sp,
                    color = Color(0xFF8D6E63),
                )
            }
            if (row.note.isNotBlank()) {
                Text(row.note, fontSize = 12.sp, color = CommentInk)
            }
        }
    }
}

@Composable
private fun PlaceInCellDialog(
    initial: PendingProduct,
    onDismiss: () -> Unit,
    onSave: (code: String, name: String, cellCode: String, kind: CellKind, notInCell: Boolean, note: String) -> Unit,
    onScanCell: (code: String, name: String, kind: CellKind, note: String) -> Unit,
) {
    var code by remember { mutableStateOf(initial.code) }
    var name by remember { mutableStateOf(initial.name) }
    var zone by remember { mutableStateOf(StorageZone.WAREHOUSE) }
    var cell by remember { mutableStateOf("${zone.code}-A1-01") }
    var kind by remember { mutableStateOf(initial.kind) }
    var notInCell by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf(initial.note) }

    val canSave = (code.isNotBlank() || !initial.ean.isNullOrBlank()) && (notInCell || CellCodes.isValidManual(cell))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Разместить товар") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit) },
                    label = { Text("Код товара (6–8 цифр)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !notInCell && kind == CellKind.PRODUCT, onClick = { notInCell = false; kind = CellKind.PRODUCT }, label = { Text("Товар", maxLines = 1) })
                    FilterChip(selected = !notInCell && kind == CellKind.DOP_STOCK, onClick = { notInCell = false; kind = CellKind.DOP_STOCK }, label = { Text("Доп.", maxLines = 1) })
                    FilterChip(selected = !notInCell && kind == CellKind.EMPTY_BOX, onClick = { notInCell = false; kind = CellKind.EMPTY_BOX }, label = { Text("Пустая", maxLines = 1) })
                    FilterChip(selected = notInCell, onClick = { notInCell = true }, label = { Text("Нет яч.", maxLines = 1) })
                }
                if (!notInCell) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StorageZone.entries.forEach { z ->
                            FilterChip(
                                selected = zone == z,
                                onClick = {
                                    zone = z
                                    val tail = cell.substringAfter('-', "A1-01")
                                    cell = "${z.code}-$tail"
                                },
                                label = { Text(z.title) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = cell,
                        onValueChange = { cell = it },
                        label = { Text("Ячейка (напр. S-A1-02)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { onScanCell(code.trim(), name.trim(), kind, note.trim()) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Отсканировать QR ячейки") }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(if (notInCell) "Где стоит (напр. у стены, витрина)" else "Пометка (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = { onSave(code.trim(), name.trim(), cell, kind, notInCell, note.trim()) },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Dialog inside "Ячейки" to preview, print directly via Bluetooth (XP-P323B / TSPL), or export PDF (`43×25` & `100×70` mm). */
@Composable
private fun CellLabelsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = App.instance.prefs
    val scope = rememberCoroutineScope()
    var zone by remember { mutableStateOf(StorageZone.WAREHOUSE) }
    var size by remember { mutableStateOf(LabelSize.SMALL_43x25) }
    var section by remember { mutableStateOf("A1") }
    var fromText by remember { mutableStateOf("1") }
    var toText by remember { mutableStateOf("5") }
    var caption by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var btStatus by remember { mutableStateOf<String?>(null) }
    var btError by remember { mutableStateOf(false) }
    var printerAddr by remember { mutableStateOf(prefs.btPrinterAddress) }
    var printerName by remember { mutableStateOf(prefs.btPrinterName) }
    var showPicker by remember { mutableStateOf(false) }
    var paired by remember { mutableStateOf<List<BtThermalPrinter.PairedPrinter>>(emptyList()) }

    fun refreshPrinters(autoSelect: Boolean = true) {
        val list = BtThermalPrinter.listPaired(context)
        paired = list
        if (autoSelect && printerAddr.isBlank()) {
            val best = list.firstOrNull { it.looksLikePrinter }
            if (best != null) {
                printerAddr = best.address
                printerName = best.name
                prefs.btPrinterAddress = best.address
                prefs.btPrinterName = best.name
            }
        }
    }

    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            refreshPrinters()
            showPicker = true
        } else {
            btStatus = "Разрешение на Bluetooth отклонено"
            btError = true
        }
    }

    LaunchedEffect(Unit) {
        if (BtThermalPrinter.hasConnectPermission(context)) refreshPrinters()
    }

    fun openPrinterPicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !BtThermalPrinter.hasConnectPermission(context)) {
            btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            refreshPrinters()
            showPicker = true
        }
    }

    val from = fromText.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val to = toText.toIntOrNull()?.coerceAtLeast(from)?.coerceAtMost(from + 99) ?: from
    val codes = remember(zone, section, from, to) { CellCodes.buildRange(zone, section, from, to) }
    val previewSpec = remember(codes, zone, caption) {
        CellLabelPdf.LabelSpec(codes.firstOrNull() ?: "${zone.code}-01", zone, caption.trim())
    }
    val previewBmp = remember(previewSpec, size) { CellLabelPdf.renderPreview(previewSpec, size, scale = 4) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Печать этикеток ячеек") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Размер термоэтикетки", fontSize = 13.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelSize.entries.forEach { s ->
                        FilterChip(selected = size == s, onClick = { size = s }, label = { Text(s.title) })
                    }
                }
                Text("Зона", fontSize = 13.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StorageZone.entries.forEach { z ->
                        FilterChip(selected = zone == z, onClick = { zone = z }, label = { Text(z.title) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = section,
                        onValueChange = { section = it.uppercase().take(6) },
                        label = { Text("Секция / ряд") },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f),
                    )
                    OutlinedTextField(
                        value = fromText,
                        onValueChange = { fromText = it.filter(Char::isDigit).take(3) },
                        label = { Text("От") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.9f),
                    )
                    OutlinedTextField(
                        value = toText,
                        onValueChange = { toText = it.filter(Char::isDigit).take(3) },
                        label = { Text("До") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.9f),
                    )
                }
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it.take(28) },
                    label = { Text("Подпись (необязательно)") },
                    placeholder = { Text("Наушники / кабели") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Surfaces.Screen)
                        .clickable { openPrinterPicker() }.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Bluetooth-принтер", fontSize = 11.sp, color = Color.Gray)
                        Text(
                            printerName.ifBlank { "Не выбран — нажмите для выбора" },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (printerName.isBlank()) ProblemRed else Color.Black,
                        )
                    }
                    Text("Выбрать", color = Orange, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    "Будет создано этикеток: ${codes.size} (${codes.first()} … ${codes.last()})" +
                        if (size == LabelSize.LARGE_100x70) "\nДля принтера 72 мм (XP-P323B) повернётся на 90° автоматически." else "",
                    fontSize = 12.sp,
                    color = Color.DarkGray,
                )
                btStatus?.let {
                    Text(it, fontSize = 12.sp, color = if (btError) ProblemRed else OkGreen, fontWeight = FontWeight.Medium)
                }
                Box(
                    Modifier.fillMaxWidth().background(Surfaces.Screen, RoundedCornerShape(8.dp)).padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = previewBmp.asImageBitmap(),
                        contentDescription = "Превью этикетки",
                        filterQuality = FilterQuality.None,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(if (size == LabelSize.SMALL_43x25) 110.dp else 170.dp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !BtThermalPrinter.hasConnectPermission(context)) {
                                btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                return@Button
                            }
                            if (printerAddr.isBlank()) {
                                refreshPrinters()
                                if (printerAddr.isBlank()) {
                                    showPicker = true
                                    return@Button
                                }
                            }
                            busy = true
                            btError = false
                            btStatus = "Отправка на $printerName…"
                            scope.launch {
                                val specs = codes.map { CellLabelPdf.LabelSpec(it, zone, caption.trim()) }
                                CellsRepo.ensureCells(codes, caption.trim())
                                val res = BtThermalPrinter.printLabels(context, printerAddr, specs, size)
                                busy = false
                                when (res) {
                                    is BtThermalPrinter.PrintResult.Ok -> {
                                        btError = false
                                        btStatus = "✓ Отправлено на $printerName (${specs.size} шт.)"
                                    }
                                    is BtThermalPrinter.PrintResult.Error -> {
                                        btError = true
                                        btStatus = res.message
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1.3f),
                    ) { Text("На принтер", maxLines = 1) }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                val specs = codes.map { CellLabelPdf.LabelSpec(it, zone, caption.trim()) }
                                CellsRepo.ensureCells(codes, caption.trim())
                                val pdf = CellLabelPdf.createPdf(context, specs, size)
                                busy = false
                                Export.share(context, pdf, "application/pdf")
                            }
                        },
                        modifier = Modifier.weight(0.7f),
                    ) { Text("PDF", maxLines = 1) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("Выберите Bluetooth-принтер") },
            text = {
                if (paired.isEmpty()) {
                    Text("Сопряжённых устройств не найдено. Включите Bluetooth и убедитесь, что принтер (например, XP-P323B) сопряжён в настройках телефона.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        paired.forEach { dev ->
                            Card(
                                Modifier.fillMaxWidth().clickable {
                                    printerAddr = dev.address
                                    printerName = dev.name
                                    prefs.btPrinterAddress = dev.address
                                    prefs.btPrinterName = dev.name
                                    btStatus = null
                                    showPicker = false
                                },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (dev.address == printerAddr) Color(0xFFFFF3E0) else Color.White,
                                ),
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(dev.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text(
                                        if (dev.looksLikePrinter) "Принтер · ${dev.address}" else dev.address,
                                        fontSize = 12.sp,
                                        color = if (dev.looksLikePrinter) OkGreen else Color.Gray,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { refreshPrinters(autoSelect = false) }) { Text("Обновить") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Отмена") } },
        )
    }
}
