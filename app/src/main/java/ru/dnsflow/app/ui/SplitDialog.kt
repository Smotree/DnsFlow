package ru.dnsflow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.dnsflow.app.App
import ru.dnsflow.app.data.BulkSplit
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product
import ru.dnsflow.app.data.Repo
import ru.dnsflow.app.data.Session
import ru.dnsflow.app.sync.Member
import ru.dnsflow.app.sync.SplitPlan
import ru.dnsflow.app.sync.Sync

/** Part counts offered when splitting by hand, without a link between the phones. */
private val MANUAL_PART_CHOICES = 2..5
private const val MANUAL_DEFAULT_PARTS = 2

/**
 * Splitting the 1C check of [session]: between the phones of the shared acceptance when it is
 * shared, otherwise by hand (each phone with the same list picks the same count and its part).
 */
@Composable
fun SplitDialog(
    session: Session,
    total: Int,
    places: List<Place> = emptyList(),
    products: Map<String, Product> = emptyMap(),
    onDismiss: () -> Unit,
) {
    val sync by Sync.state.collectAsState()
    val team = sync.team
    if (sync.sessionId == session.id && team.size > 1) {
        TeamSplitDialog(
            title = "Разделить коды для 1С",
            team = team,
            meId = sync.me?.id,
            total = total,
            kbtTotal = BulkSplit.kbtCount(places, products),
            initial = initialPlan(session, team),
            confirmText = "Разделить",
            noSplitText = if (session.splitParts > 1) "Отменить деление" else "Не делить",
            intro = "Каждый телефон покажет в 1С только свою часть кодов. Делите, когда все места уже отсканированы.",
            onConfirm = { plan, codesFirst, balanceKbt ->
                App.instance.prefs.codesFirst = codesFirst
                App.instance.prefs.balanceKbt = balanceKbt
                App.instance.scope.launch { Sync.applySplit(plan, codesFirst, balanceKbt) }
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    } else {
        ManualSplitDialog(session, total, places, products, onDismiss)
    }
}

/** The plan a team dialog starts with: the current number of parts, or one per phone. */
fun initialPlan(session: Session, team: List<Member>): SplitPlan =
    SplitPlan.even(team, session.splitParts.takeIf { it > 1 } ?: team.size)

/** Split without a link between the phones: the same choice is made on every phone. */
@Composable
private fun ManualSplitDialog(
    session: Session,
    total: Int,
    places: List<Place>,
    products: Map<String, Product>,
    onDismiss: () -> Unit,
) {
    val prefs = App.instance.prefs
    var parts by remember { mutableStateOf(session.splitParts.takeIf { it > 1 } ?: MANUAL_DEFAULT_PARTS) }
    var mine by remember { mutableStateOf(session.myPart.takeIf { it in 1..parts } ?: 1) }
    var codesFirst by remember { mutableStateOf(prefs.codesFirst) }
    var balanceKbt by remember { mutableStateOf(prefs.balanceKbt) }
    val kbtTotal = remember(places, products) { BulkSplit.kbtCount(places, products) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Разделить коды для 1С") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("На сколько телефонов:")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MANUAL_PART_CHOICES.forEach { n ->
                        ChoiceButton(n == parts, Modifier.weight(1f), { parts = n; if (mine > n) mine = 1 }) { Text("$n") }
                    }
                }
                Text("Моя часть:")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..parts).forEach { k ->
                        val range = SplitPlan.range(k, parts, total)
                        val label = if (balanceKbt && kbtTotal > 0) "$k\n~${range.count()} м." else "$k\n${range.first}–${range.last}"
                        ChoiceButton(k == mine, Modifier.weight(1f), { mine = k }) {
                            Text(label, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
                SplitOptionRow("Сначала с маркировкой / EAN", codesFirst) { codesFirst = it }
                SplitOptionRow(
                    if (kbtTotal > 0) "Делить КБТ поровну (найдено: $kbtTotal)" else "Делить КБТ поровну",
                    balanceKbt,
                ) { balanceKbt = it }
                Text(
                    "Всего ${placesCount(total)}, примерно по ${(total + parts - 1) / parts} на телефон. Делите, когда все места уже отсканированы: " +
                        "на каждом телефоне выберите одинаковые настройки и свою часть.",
                    fontSize = 12.sp, color = Color.Gray,
                )
                if (session.splitParts > 1) {
                    TextButton(onClick = {
                        App.instance.scope.launch { Repo.split(session.id, 1, codesFirst, balanceKbt); Repo.setMyPart(session.id, 0, 0) }
                        onDismiss()
                    }) { Text("Отменить деление", color = ProblemRed) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.codesFirst = codesFirst
                prefs.balanceKbt = balanceKbt
                App.instance.scope.launch {
                    Repo.split(session.id, parts, codesFirst, balanceKbt)
                    Repo.setMyPart(session.id, parts, mine)
                }
                onDismiss()
            }) { Text("Разделить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun SplitOptionRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = TextSizes.Small, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceButton(selected: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        colors = if (selected) ButtonDefaults.outlinedButtonColors(containerColor = Orange, contentColor = Color.White)
        else ButtonDefaults.outlinedButtonColors(),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier,
    ) { content() }
}
