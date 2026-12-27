package ru.dnsflow.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import ru.dnsflow.app.App
import ru.dnsflow.app.sync.Member
import ru.dnsflow.app.sync.SplitPlan

/**
 * Splitting the 1C check between the phones of a shared acceptance. Starts with one part per
 * connected phone; the number of parts (people) and each phone's part can be changed.
 *
 * @param intro what happens on confirm, shown above the editor (e.g. the finish summary).
 * @param confirmText label of the confirm button for a split plan; [noSplitText] for one part.
 */
@Composable
fun TeamSplitDialog(
    title: String,
    team: List<Member>,
    meId: String?,
    total: Int,
    initial: SplitPlan,
    confirmText: String,
    noSplitText: String,
    onConfirm: (SplitPlan, codesFirst: Boolean, balanceKbt: Boolean) -> Unit,
    onDismiss: () -> Unit,
    intro: String? = null,
    kbtTotal: Int = 0,
) {
    val prefs = App.instance.prefs
    var plan by remember(team) { mutableStateOf(initial.withParts(initial.parts, team)) }
    var codesFirst by remember { mutableStateOf(prefs.codesFirst) }
    var balanceKbt by remember { mutableStateOf(prefs.balanceKbt) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.heightIn(max = Dimens.HelpMaxHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.Gap),
            ) {
                intro?.let { Text(it, fontSize = TextSizes.Small) }
                Text("В приёмке телефонов: ${team.size}  ·  мест: $total", fontWeight = FontWeight.Bold, fontSize = TextSizes.Body)
                PartsStepper(plan.parts) { plan = plan.withParts(it, team) }
                if (plan.isSplit) {
                    SplitOptionRow("Сначала с маркировкой / EAN", codesFirst) { codesFirst = it }
                    SplitOptionRow(
                        if (kbtTotal > 0) "Делить КБТ поровну (найдено: $kbtTotal)" else "Делить КБТ поровну",
                        balanceKbt,
                    ) { balanceKbt = it }
                }
                PlanSummary(plan, team, total)
                HorizontalDivider()
                team.forEach { member ->
                    MemberPart(member, isMe = member.id == meId, plan, total, balanceKbt && kbtTotal > 0) {
                        plan = plan.assign(member.id, it)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(plan, codesFirst, balanceKbt) }) { Text(if (plan.isSplit) confirmText else noSplitText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Number of parts: one per person checking the codes in 1C. */
@Composable
private fun PartsStepper(parts: Int, onParts: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.Gap)) {
        Text("Частей (человек):", modifier = Modifier.weight(1f), fontSize = TextSizes.Body)
        OutlinedButton(onClick = { onParts(parts - 1) }, enabled = parts > 1) { Text("−") }
        Text("$parts", fontWeight = FontWeight.Bold, fontSize = TextSizes.Title, textAlign = TextAlign.Center, modifier = Modifier.width(Dimens.StepperValueWidth))
        OutlinedButton(onClick = { onParts(parts + 1) }, enabled = parts < SplitPlan.MAX_PARTS) { Text("+") }
    }
}

@Composable
private fun PlanSummary(plan: SplitPlan, team: List<Member>, total: Int) {
    if (!plan.isSplit) {
        Text("Без деления: каждый телефон покажет в 1С все коды.", fontSize = TextSizes.Small, color = Color.Gray)
        return
    }
    val perPart = (total + plan.parts - 1) / plan.parts
    val free = (1..plan.parts).filter { k -> team.none { plan.partOf(it.id) == k } }
    Text("Примерно по $perPart мест на часть.", fontSize = TextSizes.Small, color = Color.Gray)
    if (free.isNotEmpty()) {
        Text(
            "Части без телефона: ${free.joinToString()} — их возьмёт тот, кто освободится (кнопка «Разделить» в приёмке).",
            fontSize = TextSizes.Small, color = ProblemRed,
        )
    }
}

/** One phone of the team and the part it will show; tap a number to change it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberPart(member: Member, isMe: Boolean, plan: SplitPlan, total: Int, kbtBalanced: Boolean, onPart: (Int) -> Unit) {
    val part = plan.partOf(member.id)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SmallGap)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                member.name.ifBlank { "Телефон" } + if (isMe) " (это вы)" else "",
                fontWeight = if (isMe) FontWeight.Bold else FontWeight.Medium,
                fontSize = TextSizes.Body, modifier = Modifier.weight(1f),
            )
            if (part > 0) {
                val range = SplitPlan.range(part, plan.parts, total)
                Text(
                    when {
                        range.isEmpty() -> "нет мест"
                        kbtBalanced -> "~${range.count()} мест"
                        else -> "места ${range.first}–${range.last}"
                    },
                    fontSize = TextSizes.Caption, color = Color.Gray,
                )
            }
        }
        if (plan.isSplit) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.ChipGap), modifier = Modifier.fillMaxWidth().padding(start = Dimens.SmallGap)) {
                (1..plan.parts).forEach { k ->
                    FilterChip(
                        selected = k == part,
                        onClick = { onPart(k) },
                        label = { Text("$k") },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Orange, selectedLabelColor = Color.White),
                    )
                }
            }
        }
    }
}
