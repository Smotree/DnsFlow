package ru.dnsflow.app.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Pieces
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product

/** One scanned place in a list: number, badges, problem, comment, product and separate pieces. */
@Composable
fun PlaceCard(
    p: Place,
    product: Product?,
    highlighted: Boolean = false,
    /** The product needs a "Честный знак" code (seen on other boxes): flag a box without one. */
    needsMark: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val info = remember(p.raw) { Codes.parsePlace(p.raw) }
    val time = remember(p.scannedAt) { formatScanTime(p.scannedAt).takeLast(8) }
    Card(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).combinedClickable(onLongClick = onLongClick, onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = when {
                highlighted -> Color(0xFFE3F2FD)
                p.problem && !p.problemResolved -> Color(0xFFFFEBEE)
                else -> Color.White
            }
        ),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${p.position}.", color = Color.Gray, modifier = Modifier.width(40.dp))
                Text(info.number, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                val photoCount = p.photos.lines().count { it.isNotBlank() }
                if (p.pieces > 1) { Badge("частей ${p.pieces}", PieceViolet); Spacer(Modifier.width(4.dp)) }
                if (photoCount > 0) { Badge("фото $photoCount", Color(0xFF455A64)); Spacer(Modifier.width(4.dp)) }
                if (p.markCode != null) { Badge("маркировка", MarkBlue); Spacer(Modifier.width(4.dp)) }
                else if (needsMark) { Badge("нет маркировки", ProblemRed); Spacer(Modifier.width(4.dp)) }
                if (p.verified) { Badge("✓ 1С", OkGreen); Spacer(Modifier.width(4.dp)) }
                if (p.problem) Badge(if (p.problemResolved) "решено" else "проблема", if (p.problemResolved) OkGreen else ProblemRed)
            }
            if (p.problem && p.problemNote.isNotBlank()) Text(p.problemNote, color = ProblemRed, fontSize = 13.sp)
            if (p.comment.isNotBlank()) Text("Комментарий: ${p.comment}", color = CommentInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (p.ean != null) ProductLine(p.ean, product)
            p.markCode?.let(Marking::parse)?.let { Text("Маркировка: серийный ${it.serial}", fontSize = 12.sp, color = MarkBlue) }
            separatePieces(p)?.let { Text(it, fontSize = 13.sp, color = PieceViolet) }
            Text(
                listOfNotNull("скан $time", p.scannedBy.takeIf { it.isNotBlank() }).joinToString("  ·  "),
                fontSize = 12.sp, color = Color.Gray,
            )
        }
    }
}

/** "Всего 4 шт.: коробка + 3 отдельно — 4600…, 4680… ×2" for a place with items apart from its box, or null. */
fun separatePieces(p: Place): String? {
    if (p.pieces <= 1) return null
    val separate = Pieces.of(p).filterNot { it.isBox }
    val eans = separate.mapNotNull { it.ean }.groupingBy { it }.eachCount()
    val listed = eans.entries.joinToString(", ") { (e, n) -> if (n > 1) "$e ×$n" else e }
    val unscanned = separate.count { it.ean == null }
    return "Всего ${p.pieces} шт.: коробка + ${separate.size} отдельно" +
        (if (listed.isNotEmpty()) " — $listed" else "") +
        (if (unscanned > 0 && listed.isNotEmpty()) " (+$unscanned без EAN)" else "")
}
