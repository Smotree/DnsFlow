package ru.dnsflow.app.ui

import android.app.Activity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.dnsflow.app.App
import ru.dnsflow.app.data.CodeEncoding
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.ListImportParser
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.ToolsRepo
import ru.dnsflow.app.data.TransitItem
import ru.dnsflow.app.export.Export
import ru.dnsflow.app.scan.Feedback
import ru.dnsflow.app.scan.ScannerView
import ru.dnsflow.app.ui.help.ScreenHelp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** List of saved unclosed-transit reconciliation lists. */
@Composable
fun TransitListsScreen(onBack: () -> Unit, openList: (Long) -> Unit) {
    val dao = App.instance.dao
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lists by remember { dao.transitLists() }.collectAsState(initial = emptyList())
    val allItems by remember { dao.allTransitItems() }.collectAsState(initial = emptyList())
    val byList = remember(allItems) { allItems.groupBy { it.listId } }
    var creating by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar("Незакрытые транзиты", subtitle = "Поиск на складе и сращивание EAN", onBack = onBack, help = ScreenHelp.TRANSITS) {
            IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, "Новый список", tint = Color.White) }
        }
        Column(Modifier.padding(12.dp)) {
            Button(
                onClick = { creating = true },
                modifier = Modifier.fillMaxWidth().height(Dimens.MainButtonHeight),
            ) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text("Новый список транзитов (фото / текст)", fontSize = TextSizes.Body)
            }
        }
        if (lists.isEmpty()) {
            EmptyState(
                "Списков пока нет",
                "Вставьте номера ГМ (полные или последние 4–6 цифр) или выберите фото экрана 1С — дальше идите на склад и сканируйте, без лишних фото.",
            )
        } else {
            LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = PaddingValues(8.dp)) {
                items(lists, key = { it.id }) { list ->
                    val items = byList[list.id].orEmpty()
                    val matched = items.count { it.ean != null || it.markCode != null }
                    val found = items.count { it.found }
                    Card(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable { openList(list.id) },
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(list.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(
                                "Мест: ${items.size} · найдено: $found · с EAN: $matched · ${formatTime(list.createdAt)}",
                                fontSize = 13.sp, color = Color.Gray,
                            )
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        TextOrPhotoImportDialog(
            title = "Новый список транзитов",
            hint = "Впишите номера ГМ — сколько цифр с конца укажете, по стольким и найдёт (от 3 до 10, напр. последние 6 или 10). Рядом можно указать локальник / код товара.",
            titleLabel = "Название (напр. КБТ склад)",
            placeholder = "0000581000 5400137\n581042 Холодильник\nmst121020261810460000581099",
            confirmLabel = "Создать",
            onDismiss = { creating = false },
            onConfirm = { title, _, text ->
                creating = false
                val parsed = ListImportParser.parseTransitItems(text)
                scope.launch {
                    val id = ToolsRepo.createTransitList(title, parsed)
                    if (parsed.isEmpty()) Toast.makeText(context, "Список пуст — номера можно добавить внутри", Toast.LENGTH_SHORT).show()
                    openList(id)
                }
            },
        )
    }
}

private enum class TransitFilter(val label: String) { ALL("Все"), LEFT("Осталось"), MATCHED("Сращено"), MISSING("Нет") }

/** One unclosed-transit list: live scanner (place → EAN/marking), local acceptance match, 1C code review, CSV export. */
@Composable
fun TransitDetailScreen(listId: Long, onBack: () -> Unit) {
    val dao = App.instance.dao
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by remember { dao.transitListFlow(listId) }.collectAsState(initial = null)
    val items by remember { dao.transitItems(listId) }.collectAsState(initial = emptyList())
    val products by remember { dao.products() }.collectAsState(initial = emptyList())
    val productMap = remember(products) { products.associateBy { it.ean } }
    val allPlaces by remember { dao.allPlacesFlow() }.collectAsState(initial = emptyList())

    var scannerOpen by rememberSaveable { mutableStateOf(true) }
    var torch by rememberSaveable { mutableStateOf(false) }
    var waitingEanForId by rememberSaveable { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("Сканируйте ГМ из списка (совпадёт по последним N цифрам, до 10)") }
    var statusError by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(TransitFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TransitItem?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var reviewMode by rememberSaveable { mutableStateOf(false) }
    var reviewIdx by rememberSaveable { mutableStateOf(0) }

    val reviewItems = remember(items) { items.filter { it.matchedRaw != null || it.ean != null || it.markCode != null } }
    if (reviewMode && reviewItems.isNotEmpty()) {
        TransitReviewScreen(
            title = list?.title ?: "Транзиты",
            items = reviewItems,
            index = reviewIdx.coerceIn(0, reviewItems.lastIndex),
            products = productMap,
            onIndex = { reviewIdx = it },
            onExit = { reviewMode = false },
        )
        return
    }

    fun ok(msg: String) { status = msg; statusError = false; Feedback.ok(context) }
    fun err(msg: String) { status = msg; statusError = true; Feedback.error(context) }

    fun handleCode(raw: String, format: String) {
        if (Marking.isMarking(raw, format)) {
            val targetId = waitingEanForId ?: run { err("Сначала отсканируйте ГМ для кода маркировки"); return }
            val item = items.firstOrNull { it.id == targetId } ?: return
            val marking = Marking.parse(raw) ?: return
            val normalized = Marking.normalize(raw)
            scope.launch {
                ToolsRepo.updateTransitItem(
                    item.copy(
                        markCode = normalized,
                        ean = item.ean ?: marking.ean,
                        eanFormat = item.eanFormat ?: marking.eanFormat,
                        found = true,
                        missing = false,
                    )
                )
            }
            waitingEanForId = null
            ok("✓ Маркировка и EAN ${marking.ean} привязаны к ГМ ${item.placeNumber}")
            return
        }
        val localQrCode = if (format == "QR_CODE") ru.dnsflow.app.data.DnsLocalCode.parseQr(raw) else null
        if (localQrCode != null || Codes.isProduct(format)) {
            val targetId = waitingEanForId ?: run { err("Это локальник/EAN. Сначала отсканируйте ГМ из списка"); return }
            val item = items.firstOrNull { it.id == targetId } ?: return
            val effectiveRaw = if (localQrCode != null) {
                ru.dnsflow.app.data.DnsLocalCode.toEan8(localQrCode) ?: localQrCode
            } else raw
            val effectiveFmt = if (localQrCode != null && effectiveRaw.length == 8) "EAN_8" else format
            val scannedLocal = localQrCode ?: if (effectiveFmt == "EAN_8") ListImportParser.localCodeOf(effectiveRaw) else null
            val expectedCode = item.productCode.trim().takeIf { it.isNotEmpty() }
            val knownProd = productMap[effectiveRaw]
            val actualCode = scannedLocal ?: knownProd?.code
            scope.launch {
                ToolsRepo.updateTransitItem(item.copy(ean = effectiveRaw, eanFormat = effectiveFmt, found = true, missing = false))
            }
            waitingEanForId = null
            when {
                expectedCode != null && actualCode != null && expectedCode != actualCode ->
                    err("⚠ ГМ ${item.placeNumber}: код не совпал! Ожидался $expectedCode, отсканирован $actualCode")
                scannedLocal != null ->
                    ok("✓ Локальник $scannedLocal привязан к ГМ ${item.placeNumber}")
                else ->
                    ok("✓ EAN $effectiveRaw привязан к ГМ ${item.placeNumber}")
            }
            return
        }
        if (Codes.isPlaceCode(raw, format)) {
            // Prefer exact / longest matching suffix first (e.g. 10-digit over 6-digit).
            val matched = items
                .filter { ListImportParser.matchPlaceNumber(raw, it.placeNumber) }
                .maxByOrNull { it.placeNumber.filter(Char::isDigit).length }
            val number = Codes.parsePlace(raw).number
            if (matched != null) {
                scope.launch {
                    ToolsRepo.updateTransitItem(
                        matched.copy(matchedRaw = raw, matchedFormat = format, found = true, missing = false)
                    )
                }
                waitingEanForId = matched.id
                val nDigits = matched.placeNumber.filter(Char::isDigit).length.coerceAtMost(10)
                ok("✓ Найдено ГМ $number (совпало по $nDigits посл. цифрам). Сканируйте локальник / EAN")
            } else {
                err("ГМ $number нет в списке транзитов")
            }
            return
        }
        err("Не похоже на ГМ, локальник/EAN или маркировку")
    }

    val shown = remember(items, filter, query, productMap) {
        val q = query.trim().lowercase()
        items.filter { item ->
            val okFilter = when (filter) {
                TransitFilter.ALL -> true
                TransitFilter.LEFT -> !item.found && !item.missing
                TransitFilter.MATCHED -> item.ean != null || item.markCode != null
                TransitFilter.MISSING -> item.missing
            }
            val prod = item.ean?.let(productMap::get)
            okFilter && (q.isEmpty() ||
                item.placeNumber.contains(q) ||
                item.productCode.contains(q) ||
                item.ean?.contains(q) == true ||
                item.name.lowercase().contains(q) ||
                prod?.name?.lowercase()?.contains(q) == true)
        }
    }

    Column(Modifier.fillMaxSize().background(Surfaces.Screen)) {
        TopBar(
            list?.title ?: "Транзиты",
            subtitle = "Найдено ${items.count { it.found }}/${items.size} · с EAN ${items.count { it.ean != null || it.markCode != null }}",
            onBack = onBack,
            help = ScreenHelp.TRANSITS,
        ) {
            IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, "Добавить", tint = Color.White) }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Удалить", tint = Color.White) }
        }
        if (scannerOpen) {
            Box(Modifier.fillMaxWidth().height(210.dp)) {
                ScannerView(
                    modifier = Modifier.fillMaxSize(),
                    paused = editing != null || adding || confirmDelete,
                    torch = torch,
                    pick = { codes -> Codes.pick(codes, waitingForEan = waitingEanForId != null) },
                    onCode = ::handleCode,
                )
                Box(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                    CameraChip("скрыть камеру", active = false) { scannerOpen = false }
                }
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    CameraChip(if (torch) "свет вкл" else "свет", active = torch) { torch = !torch }
                }
            }
            val waitItem = items.firstOrNull { it.id == waitingEanForId }
            Column(
                Modifier.fillMaxWidth().background(if (waitItem != null) Color(0xFF1565C0) else Color(0xFF263238)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    if (waitItem != null) "Жду EAN / маркировку для ${waitItem.placeNumber}" else "Сканируйте ГМ из списка",
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                Text(status, color = if (statusError) Color(0xFFFFCDD2) else Color(0xFFB0BEC5), fontSize = 13.sp)
                if (waitItem != null) {
                    TextButton(onClick = { waitingEanForId = null; status = "Сканируйте следующее ГМ"; statusError = false }) {
                        Text("Пропустить EAN", color = Color.White)
                    }
                }
            }
        }
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!scannerOpen) {
                OutlinedButton(onClick = { scannerOpen = true }, modifier = Modifier.weight(1f)) { Text("Камера") }
            }
            Button(
                onClick = { reviewIdx = 0; reviewMode = true },
                enabled = reviewItems.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("Коды для 1С (${reviewItems.size})", maxLines = 1) }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val file = withContext(Dispatchers.IO) {
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                            val sb = StringBuilder("\uFEFF№;ГМ из списка;Найденный код;EAN;Маркировка;Товар;Найдено;Нет;Комментарий\n")
                            for (it in items) {
                                val pname = it.ean?.let(productMap::get)?.name ?: it.name
                                val mark = it.markCode?.replace(Marking.GS.toString(), "<GS>").orEmpty()
                                sb.appendLine(
                                    listOf(
                                        it.position.toString(), it.placeNumber, it.matchedRaw.orEmpty(),
                                        it.ean.orEmpty(), mark, pname,
                                        if (it.found) "да" else "", if (it.missing) "да" else "", it.comment,
                                    ).joinToString(";") { v ->
                                        if (v.any { c -> c == ';' || c == '"' || c == '\n' }) "\"${v.replace("\"", "\"\"")}\"" else v
                                    }
                                )
                            }
                            Export.exportFile(context, "transits_${listId}_$stamp.csv").apply { writeText(sb.toString()) }
                        }
                        Export.share(context, file, "text/csv")
                    }
                },
                enabled = items.isNotEmpty(),
            ) { Text("Excel") }
        }
        Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlaceSearchField(query, { query = it }, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TransitFilter.entries.forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label, maxLines = 1) })
                }
            }
        }
        if (shown.isEmpty()) {
            EmptyState(if (items.isEmpty()) "Список пуст" else "Ничего не найдено", "Нажмите «+», чтобы добавить номера ГМ.")
        } else {
            LazyColumn(Modifier.weight(1f).navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                items(shown, key = { it.id }) { item ->
                    val prod = item.ean?.let(productMap::get)
                    val fromAcceptance = remember(allPlaces, item.placeNumber, item.ean) {
                        if (item.ean != null) null
                        else allPlaces.lastOrNull { it.ean != null && ListImportParser.matchPlaceNumber(it.raw, item.placeNumber) }
                    }
                    Card(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable { editing = item },
                        colors = CardDefaults.cardColors(
                            containerColor = when {
                                item.id == waitingEanForId -> Color(0xFFE3F2FD)
                                item.ean != null || item.markCode != null -> Color(0xFFE8F5E9)
                                item.missing -> Color(0xFFFFEBEE)
                                else -> Color.White
                            },
                        ),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${item.position}.", color = Color.Gray, modifier = Modifier.width(34.dp))
                                Text(item.placeNumber, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                                if (item.markCode != null) { Badge("марк.", MarkBlue); Spacer(Modifier.width(4.dp)) }
                                if (item.ean != null) { Badge("EAN", OkGreen); Spacer(Modifier.width(4.dp)) }
                                else if (item.found) { Badge("найдено", Orange); Spacer(Modifier.width(4.dp)) }
                                if (item.missing) Badge("нет", ProblemRed)
                            }
                            if (item.matchedRaw != null) {
                                Text("Скан: ${Codes.parsePlace(item.matchedRaw).number}", fontSize = 12.sp, color = Color.DarkGray)
                            }
                            if (item.ean != null) {
                                val scannedLocal = if (item.eanFormat == "EAN_8") ListImportParser.localCodeOf(item.ean) else null
                                val expectedCode = item.productCode.trim().takeIf { it.isNotEmpty() }
                                val actualCode = scannedLocal ?: prod?.code
                                if (expectedCode != null && actualCode != null) {
                                    Text(
                                        if (expectedCode == actualCode) "✓ Код совпал ($actualCode)" else "⚠ Ожидался $expectedCode, скан $actualCode",
                                        fontSize = 12.sp,
                                        color = if (expectedCode == actualCode) OkGreen else ProblemRed,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                ProductLine(item.ean, prod)
                            }
                            else if (item.name.isNotBlank() || item.productCode.isNotBlank()) {
                                Text(listOfNotNull(item.productCode.takeIf { it.isNotBlank() }?.let { "Локальник: $it" }, item.name.takeIf { it.isNotBlank() }).joinToString(" · "), fontSize = 13.sp, color = Color.DarkGray)
                            }
                            if (fromAcceptance != null) {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            ToolsRepo.updateTransitItem(
                                                item.copy(
                                                    matchedRaw = item.matchedRaw ?: fromAcceptance.raw,
                                                    matchedFormat = item.matchedFormat ?: fromAcceptance.format,
                                                    ean = fromAcceptance.ean,
                                                    eanFormat = fromAcceptance.eanFormat,
                                                    markCode = item.markCode ?: fromAcceptance.markCode,
                                                    found = true,
                                                    missing = false,
                                                )
                                            )
                                        }
                                        ok("✓ Подтянут EAN ${fromAcceptance.ean} из приёмки")
                                    },
                                    contentPadding = PaddingValues(0.dp),
                                ) { Text("Есть в приёмке — подтянуть EAN ${fromAcceptance.ean}", fontSize = 12.sp, color = OkGreen) }
                            }
                            if (item.comment.isNotBlank()) Text(item.comment, fontSize = 12.sp, color = CommentInk)
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        TextOrPhotoImportDialog(
            title = "Добавить места в список",
            hint = "Вставьте номера ГМ (полные или последние 4–6 цифр) или выберите фото списка из 1С.",
            showTitleField = false,
            placeholder = "581000\n000581042\n581099 Холодильник",
            onDismiss = { adding = false },
            onConfirm = { _, _, text ->
                adding = false
                val parsed = ListImportParser.parseTransitItems(text)
                if (parsed.isEmpty()) Toast.makeText(context, "Не нашёл номеров ГМ (от 4 цифр)", Toast.LENGTH_SHORT).show()
                else scope.launch { ToolsRepo.addTransitItems(listId, parsed) }
            },
        )
    }

    editing?.let { item ->
        var ean by remember(item.id) { mutableStateOf(item.ean.orEmpty()) }
        var expectedCode by remember(item.id) { mutableStateOf(item.productCode) }
        var comment by remember(item.id) { mutableStateOf(item.comment) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("ГМ ${item.placeNumber}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = expectedCode, onValueChange = { expectedCode = it.filter(Char::isDigit) }, label = { Text("Ожидаемый локальник / код") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = ean, onValueChange = { ean = it.filter(Char::isDigit) }, label = { Text("Отсканированный EAN / локальник (EAN-8)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = comment, onValueChange = { comment = it }, label = { Text("Комментарий") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = {
                            waitingEanForId = item.id
                            scannerOpen = true
                            editing = null
                        }, modifier = Modifier.weight(1f)) { Text("Скан локальник") }
                        OutlinedButton(onClick = {
                            scope.launch { ToolsRepo.updateTransitItem(item.copy(productCode = expectedCode.trim(), ean = ean.ifBlank { null }, comment = comment.trim(), found = false, missing = true)) }
                            editing = null
                        }, modifier = Modifier.weight(1f)) { Text("Нет", color = ProblemRed) }
                    }
                    TextButton(onClick = {
                        scope.launch { ToolsRepo.deleteTransitItem(item) }
                        editing = null
                    }) { Text("Удалить из списка", color = ProblemRed) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cleanEan = ean.ifBlank { null }
                    scope.launch {
                        ToolsRepo.updateTransitItem(
                            item.copy(
                                productCode = expectedCode.trim(),
                                ean = cleanEan,
                                eanFormat = if (cleanEan != null) (if (cleanEan.length == 8) "EAN_8" else "EAN_13") else null,
                                comment = comment.trim(),
                                found = item.found || cleanEan != null,
                                missing = false,
                            )
                        )
                    }
                    editing = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Закрыть") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить список транзитов?") },
            text = { Text("Будут удалены все места (${items.size}).") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { ToolsRepo.deleteTransitList(listId); onBack() }
                }) { Text("Удалить", color = ProblemRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
        )
    }
}

private enum class TransitShowMode(val label: String) { BOTH("Оба кода"), PLACE("Только ГМ"), LOCAL("Только локальник/EAN") }

/** Shows matched transit codes (QR of place + local code / EAN / marking) on bright screen for 1C. */
@Composable
private fun TransitReviewScreen(
    title: String,
    items: List<TransitItem>,
    index: Int,
    products: Map<String, ru.dnsflow.app.data.Product>,
    onIndex: (Int) -> Unit,
    onExit: () -> Unit,
) {
    val activity = LocalContext.current as? Activity
    DisposableEffect(Unit) {
        val window = activity?.window
        val before = window?.attributes?.screenBrightness
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window?.attributes = window?.attributes?.apply { screenBrightness = 1f }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (before != null) window?.attributes = window.attributes.apply { screenBrightness = before }
        }
    }
    var mode by rememberSaveable { mutableStateOf(TransitShowMode.BOTH) }
    val item = items[index]
    val showPlace = mode == TransitShowMode.BOTH || mode == TransitShowMode.PLACE
    val showLocal = mode == TransitShowMode.BOTH || mode == TransitShowMode.LOCAL
    val localCode = if (item.eanFormat == "EAN_8") ListImportParser.localCodeOf(item.ean) else item.productCode.takeIf { it.isNotBlank() }
    Column(Modifier.fillMaxSize().background(Color.White)) {
        TopBar("$title · ${index + 1}/${items.size}", onBack = onExit)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TransitShowMode.entries.forEach { m ->
                FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label, maxLines = 1, fontSize = 12.sp) })
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                item.matchedRaw?.let { Codes.parsePlace(it).number } ?: item.placeNumber,
                fontSize = 30.sp, fontWeight = FontWeight.Bold,
            )
            if (showPlace && item.matchedRaw != null) {
                val fmt = item.matchedFormat ?: "QR_CODE"
                val is2d = CodeEncoding.is2d(fmt)
                CodeImage(
                    item.matchedRaw, fmt,
                    Modifier.fillMaxWidth(if (is2d) (if (showLocal) Dimens.TWO_CODES_2D_FRACTION else Dimens.PLACE_2D_FRACTION) else 1f)
                        .aspectRatio(if (is2d) 1f else Dimens.PLACE_1D_ASPECT),
                )
            }
            if (showLocal) {
                if (showPlace && item.matchedRaw != null) Spacer(Modifier.height(Dimens.CodeGap / 2))
                when {
                    item.markCode != null -> {
                        Text("Код маркировки «Честный знак»", fontSize = 12.sp, color = Color.Gray)
                        CodeImage(item.markCode, Marking.FORMAT, Modifier.fillMaxWidth(Dimens.TWO_CODES_2D_FRACTION).aspectRatio(1f))
                    }
                    item.ean != null -> {
                        Text(
                            if (item.eanFormat == "EAN_8") "Локальник ${localCode.orEmpty()} (EAN-8)" else "EAN товара",
                            fontSize = 12.sp, color = Color.Gray,
                        )
                        CodeImage(item.ean, item.eanFormat ?: "EAN_13", Modifier.fillMaxWidth(Dimens.EAN_WIDTH_FRACTION).aspectRatio(Dimens.EAN_ASPECT))
                    }
                    localCode != null -> {
                        Text("Локальник (код товара) $localCode", fontSize = 12.sp, color = Color.Gray)
                        CodeImage(localCode, "CODE_128", Modifier.fillMaxWidth(Dimens.EAN_WIDTH_FRACTION).aspectRatio(Dimens.EAN_ASPECT))
                    }
                }
            }
            ProductLine(item.ean, item.ean?.let(products::get), Modifier.fillMaxWidth(), large = true)
        }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = { if (index > 0) onIndex(index - 1) },
                enabled = index > 0,
                modifier = Modifier.weight(1f).height(Dimens.StepButtonHeight),
            ) { Text("Назад") }
            Button(
                onClick = { if (index < items.lastIndex) onIndex(index + 1) else onExit() },
                modifier = Modifier.weight(2f).height(Dimens.StepButtonHeight),
            ) { Text(if (index == items.lastIndex) "Готово" else "Далее", fontSize = 18.sp) }
        }
    }
}
