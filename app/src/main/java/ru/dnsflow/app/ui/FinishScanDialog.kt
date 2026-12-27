package ru.dnsflow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import ru.dnsflow.app.App
import ru.dnsflow.app.data.BulkSplit
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Session
import ru.dnsflow.app.sync.SplitPlan
import ru.dnsflow.app.sync.Sync

/**
 * "Готово" while scanning. In a shared acceptance it offers to split the 1C check between all
 * connected phones right away (count and parts editable); an existing split is kept unless changed.
 *
 * @param onFinish called with the split to apply first, or null to keep the current one.
 */
@Composable
fun FinishScanDialog(
    session: Session,
    places: List<Place>,
    products: Map<String, Product> = emptyMap(),
    onFinish: (SplitPlan?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sync by Sync.state.collectAsState()
    val team = if (sync.sessionId == session.id) sync.team else emptyList()
    val alreadySplit = session.splitParts > 1
    var editSplit by remember { mutableStateOf(!alreadySplit) }
    val summary = "Мест: ${places.size}, проблемных: ${places.count { it.problem && !it.problemResolved }}."

    if (team.size > 1 && editSplit) {
        TeamSplitDialog(
            title = "Завершить сканирование",
            team = team,
            meId = sync.me?.id,
            total = places.size,
            kbtTotal = BulkSplit.kbtCount(places, products),
            initial = initialPlan(session, team),
            confirmText = "Завершить и разделить",
            noSplitText = if (alreadySplit) "Завершить, отменив деление" else "Завершить без деления",
            intro = "$summary Коды для 1С можно сразу разделить между телефонами. " +
                "Проверьте, что коллеги закончили сканировать: места, добавленные после деления, останутся без части.",
            onConfirm = { plan, codesFirst, balanceKbt ->
                App.instance.prefs.codesFirst = codesFirst
                App.instance.prefs.balanceKbt = balanceKbt
                onFinish(plan.takeIf { it.isSplit || alreadySplit })
            },
            onDismiss = onDismiss,
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Завершить сканирование?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
                Text("$summary\nДальше коды будут показаны по порядку для сканирования в 1С. Вернуться к сканированию можно из истории.")
                if (alreadySplit) {
                    Text(
                        if (session.myPart > 0) "Коды уже разделены: ваша часть ${session.myPart} из ${session.splitParts}."
                        else "Коды уже разделены на ${partsCount(session.splitParts)}, у этого телефона части нет.",
                        fontSize = TextSizes.Small,
                    )
                    if (team.size > 1) TextButton(onClick = { editSplit = true }) { Text("Изменить деление…") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onFinish(null) }) { Text("Завершить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
