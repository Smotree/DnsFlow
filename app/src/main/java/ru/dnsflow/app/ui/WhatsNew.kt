package ru.dnsflow.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.dnsflow.app.App
import ru.dnsflow.app.BuildConfig

/**
 * "Что нового" after an update: only what a worker has to know to keep working (a button moved,
 * a new step while scanning), not the fixes. Shown once per update on the first start; a fresh
 * install shows nothing. Add an [WhatsNew.Entry] with every release that changes how the app is used.
 */
object WhatsNew {
    /** One change: a short headline and, if needed, one line on what to do. */
    data class Item(val title: String, val detail: String? = null)
    data class Entry(val versionCode: Int, val version: String, val items: List<Item>)

    /** Newest first. */
    val ENTRIES = listOf(
        Entry(
            26, "2.15",
            listOf(
                Item("Наборщик: исправлен автофокус по «Дальше»", "После нажатия на крестик очистки приложение заново находит поле поиска, фокусирует его (тапом в левую часть мимо крестика) и гарантированно вставляет новый код."),
            ),
        ),
        Entry(
            25, "2.14",
            listOf(
                Item("Наборщик: «Позже» и автоудаление из Веб-базы", "Кнопка «Позже (нет на остатке)» откладывает товар и не теряет его при повторном сборе. Кнопка «Удалить набранные» сама свайпает и подтверждает удаление только набранных позиций в Веб-базе."),
                Item("Наборщик: быстрый сбор и автоочистка поиска", "Сбор показывает точный прогресс (например, 12/19) и листает быстрее. По «Дальше» сам нажимает на поле поиска, очищает старый код, вставляет новый и запускает поиск."),
                Item("Кнопка «Где?» не мешает внутри «Приёмки»", "Исправлено залипание кнопки поверх «Кодов для 1С» — теперь строго только поверх Веб-базы."),
                Item("Порядок в «Кодах для 1С»", "Повреждённые/ручные ГМ («QR не восстановлен») и EAN с несколькими кодами товара теперь уходят в конец списка."),
            ),
        ),
        Entry(
            24, "2.13",
            listOf(
                Item("Кнопка «Где?» только поверх Веб-базы", "Автоматически появляется при открытии Веб-базы и сама скрывается на рабочем столе и в других приложениях (включая саму «Приёмку»)."),
                Item("Исправлен ввод кода для «БЕЗ КОДА»", "При ручном вводе 7-значного кода старая запись «не найден» удаляется без дубля, код сохраняется в кэше и подтягивается на другие ячейки с тем же EAN."),
            ),
        ),
        Entry(
            23, "2.12",
            listOf(
                Item("Списание в 1 тап («−1» / «Взял»)", "Прямо в панели «Где?» поверх Веб-базы — с мгновенной кнопкой «Отменить» (4,5 сек). На iPhone — то же самое на вкладке «Где?»."),
                Item("Режим «− Забираем» в «Забивке»", "Переключатель «+ Кладём | − Забираем» внутри «Забивки» (Android и iPhone): сканирование товара списывает 1 шт. с полки."),
                Item("Проверка остатков и свежести", "Предупреждение в «Где?», если в обычных ячейках больше штук, чем в карточке (доп. склад и коробки не считаются). Для записей старше 3 дней показан возраст."),
            ),
        ),
        Entry(
            22, "2.11",
            listOf(
                Item("Ячейки и кнопка «Где?»", "Три зоны (Склад / Стекло / Тэнт), быстрая «Забивка», печать этикеток 43×25 / 100×70 и локальников, плавающая кнопка «Где?» поверх Веб-базы (включается сама при открытии приложения)."),
                Item("Общая база (Android + iPhone)", "Ячейки и приёмки автоматически синхронизируются с Google Таблицей. На iPhone работает веб-версия: smotree.github.io/DnsFlow."),
                Item("Встроенный «Наборщик»", "Плавающая панель для Веб-базы переехала прямо в «Приёмку»."),
                Item("Участники и зависающие карточки", "В истории и приёмке видно, кто и сколько человек участвовало. На главном экране исправлено зависание карточек и добавлены кнопки «Завершить» / «Готово»."),
                Item("Сначала с EAN, КБТ поровну и транзиты", "ГМ без маркировки/EAN идут в конце списка, КБТ делится поровну, а в «Транзитах» улучшено сращивание и локальники."),
            ),
        ),
        Entry(
            21, "2.10",
            listOf(
                Item("Новое окно места", "Нажмите на место в списке — окно выезжает снизу. Проблема — кнопкой «Отметить проблему»."),
                Item("Части — по одной", "На экране кодов для 1С кнопка «Далее: часть 2 из 4» показывает следующую часть."),
            ),
        ),
        Entry(
            20, "2.9",
            listOf(
                Item("Маркировка «Честный знак»", "После EAN наведите камеру на квадратный код маркировки — он привяжется к месту. Для 1С покажется вместо EAN."),
                Item("Комментарий к месту", "Нажмите на место в списке. Отдельно от проблемы, например «локальный код 1234567»."),
                Item("Копирование", "Нажмите на код товара или EAN — он скопируется."),
            ),
        ),
    )

    /** Entries newer than what this phone has seen; empty on a fresh install. */
    fun unseen(context: Context): List<Entry> {
        val prefs = App.instance.prefs
        val current = BuildConfig.VERSION_CODE
        val seen = prefs.whatsNewSeen
        if (seen >= current) return emptyList()
        if (seen == 0) {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            // Installed just now, not updated: nothing is "new" yet.
            if (info.firstInstallTime == info.lastUpdateTime) {
                prefs.whatsNewSeen = current
                return emptyList()
            }
        }
        return ENTRIES.filter { it.versionCode in (seen + 1)..current }.take(MAX_SHOWN)
    }

    /** Older versions than this many are not worth reading after a long pause. */
    private const val MAX_SHOWN = 2
}

/** Shows [WhatsNew] once after an update; "Понятно" or closing marks it read. */
@Composable
fun WhatsNewOnUpdate() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(WhatsNew.unseen(context)) }
    if (entries.isEmpty()) return
    WhatsNewSheet(entries) {
        App.instance.prefs.whatsNewSeen = BuildConfig.VERSION_CODE
        entries = emptyList()
    }
}

/** Full-width panel from the bottom: the version big, each change as a headline and one line. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewSheet(entries: List<WhatsNew.Entry>, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = SheetSide)
                .padding(bottom = SheetSide),
            verticalArrangement = Arrangement.spacedBy(Dimens.Gap),
        ) {
            Text("Обновление ${entries.first().version}", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("Что изменилось в работе", fontSize = TextSizes.Body, color = Color.Gray)
            // One list: a worker skipping versions needs what changed, not which version did it.
            // Oldest first, so a bigger feature (marking) is not buried under small ones.
            entries.reversed().flatMap { it.items }.forEach { NewsItem(it) }
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(top = Dimens.Gap).height(Dimens.MainButtonHeight),
            ) { Text("Понятно", fontSize = TextSizes.Title) }
        }
    }
}

@Composable
private fun NewsItem(item: WhatsNew.Item) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Surfaces.Hint, RoundedCornerShape(Dimens.CommentCorner))
            .padding(Dimens.CardPadding),
        horizontalArrangement = Arrangement.spacedBy(Dimens.CardPadding),
    ) {
        Box(Modifier.padding(top = 6.dp).size(10.dp).background(Orange, CircleShape))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title, fontSize = TextSizes.Title, fontWeight = FontWeight.Bold)
            item.detail?.let { Text(it, fontSize = TextSizes.Body, color = Color.DarkGray) }
        }
    }
}

private val SheetSide = 16.dp
