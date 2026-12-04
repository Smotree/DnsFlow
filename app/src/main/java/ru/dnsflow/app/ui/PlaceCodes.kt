package ru.dnsflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.dnsflow.app.data.CodeEncoding
import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Marking
import ru.dnsflow.app.data.Piece
import ru.dnsflow.app.data.Pieces
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.data.Product

/** EAN format assumed for a piece whose format was not stored. */
private const val DEFAULT_EAN_FORMAT = "EAN_13"

/**
 * One cargo place on the review screen: its QR on top and below it the product's code for 1C —
 * the "Честный знак" marking code when the product has one (then the EAN barcode is not shown,
 * only its digits), otherwise the EAN barcode if bound. A place with items sent apart from the
 * box shows one piece at a time ([piece], 0 = the box), numbered "часть k из N"; "Далее" on the
 * review screen steps through them, and the numbers under the QR jump to any of them.
 *
 * @param missingMark the product needs a marking code (seen on other boxes) but this box has none.
 */
@Composable
fun PlaceCodes(
    place: Place,
    showEan: Boolean,
    missingMark: Boolean,
    products: Map<String, Product>,
    modifier: Modifier,
    onProblem: () -> Unit,
    onComment: () -> Unit,
    piece: Int = 0,
    onPiece: (Int) -> Unit = {},
) {
    val info = Codes.parsePlace(place.raw)
    val is2d = CodeEncoding.is2d(place.format)
    val mark = place.markCode
    val withEan = showEan && place.ean != null && mark == null
    val twoCodes = withEan || mark != null
    val pieces = Pieces.of(place)
    val box = pieces.first().takeIf { pieces.size > 1 }
    // A separate piece (not the box) is on screen: its own EAN instead of the box's codes.
    val apart = pieces.getOrNull(piece)?.takeIf { showEan && !it.isBox }
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Место №${place.position}  ", fontSize = 15.sp, color = Color.Gray)
            Text(info.number, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
        CodeImage(
            place.raw, place.format,
            Modifier
                .fillMaxWidth(if (is2d) (if (twoCodes) Dimens.TWO_CODES_2D_FRACTION else Dimens.PLACE_2D_FRACTION) else 1f)
                .aspectRatio(if (is2d) 1f else Dimens.PLACE_1D_ASPECT),
        )
        info.printedAt?.let { Text("Этикетка от $it", color = Color.Gray, fontSize = 12.sp) }
        Text(
            "Скан с телефона: ${formatScanTime(place.scannedAt)}" + if (place.scannedBy.isNotBlank()) " · ${place.scannedBy}" else "",
            color = Color.DarkGray, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        )

        Spacer(Modifier.height(6.dp))
        if (place.comment.isNotBlank()) CommentBox(place.comment, onComment)
        if (place.problem && place.problemNote.isNotBlank()) {
            Text("Проблема: ${place.problemNote}", color = ProblemRed, fontSize = 13.sp)
        }
        // Problem, comment and photos share one row to leave room for the gap before the EAN.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (place.problem) {
                Button(onClick = onProblem, colors = ButtonDefaults.buttonColors(containerColor = ProblemRed)) { Text("Проблема…") }
            } else {
                OutlinedButton(onClick = onProblem) { Text("Проблема…", color = ProblemRed) }
            }
            if (place.comment.isBlank()) OutlinedButton(onClick = onComment) { Text("Коммент…", color = CommentInk) }
            PhotoStrip(place, Modifier.weight(1f))
        }

        if (box != null) {
            Text(
                "В месте ${box.total} шт.: коробка + ${box.total - 1} отдельно — покажите в 1С каждую",
                color = PieceViolet, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
            if (showEan) PieceSwitch(total = box.total, current = piece, onPiece = onPiece)
        }
        if (missingMark) {
            Text("Код маркировки не отсканирован — у этого товара он есть", color = ProblemRed, fontSize = TextSizes.Small, fontWeight = FontWeight.Bold)
        }
        if (apart != null) {
            Spacer(Modifier.height(Dimens.CodeGap))
            CodeCaption(apart, "отдельно от коробки")
            if (apart.ean != null) {
                EanImage(apart.ean, null)
                Spacer(Modifier.height(6.dp))
                ProductLine(apart.ean, products[apart.ean], Modifier.fillMaxWidth(), large = true)
            } else {
                Text("EAN этой части не сканировали — товар смотрите на самой части", color = Color.Gray, fontSize = TextSizes.Body)
            }
        } else if (mark != null) {
            // A wide empty band between the codes so the 1C scanner reads only the one it is aimed at.
            Spacer(Modifier.height(Dimens.CodeGap))
            CodeCaption(box, "код маркировки «Честный знак»")
            CodeImage(mark, Marking.FORMAT, Modifier.fillMaxWidth(Dimens.TWO_CODES_2D_FRACTION).aspectRatio(1f))
            Marking.parse(mark)?.let { Text("Серийный номер ${it.serial}", color = Color.Gray, fontSize = TextSizes.Caption) }
        } else if (withEan) {
            Spacer(Modifier.height(Dimens.CodeGap))
            CodeCaption(box, "штрихкод товара (EAN)")
            EanImage(place.ean!!, place.eanFormat)
        }
        if (apart == null) {
            Spacer(Modifier.height(6.dp))
            ProductLine(place.ean, place.ean?.let(products::get), Modifier.fillMaxWidth(), large = true)
        }
    }
}

/** "Части: [1] 2 3 4" — which piece is on screen; tap a number to show that one. */
@Composable
private fun PieceSwitch(total: Int, current: Int, onPiece: (Int) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SmallGap),
        modifier = Modifier.padding(top = Dimens.SmallGap),
    ) {
        Text("Части:", color = PieceViolet, fontSize = TextSizes.Body)
        for (i in 0 until total) {
            val on = i == current
            Text(
                "${i + 1}",
                color = if (on) Color.White else PieceViolet,
                fontSize = TextSizes.Title,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(Dimens.CommentCorner))
                    .background(if (on) PieceViolet else Color.Transparent)
                    .border(1.dp, PieceViolet, RoundedCornerShape(Dimens.CommentCorner))
                    .clickable { onPiece(i) }
                    .size(Dimens.PieceButton)
                    .wrapContentHeight(),
            )
        }
    }
}

/** "▼ часть 2 из 4 · отдельно от коробки ▼" above a code; just "▼ what ▼" for a place of one piece. */
@Composable
private fun CodeCaption(piece: Piece?, what: String) {
    val label = listOfNotNull(piece?.let { "часть ${it.number} из ${it.total}" }, what).joinToString(" · ")
    Text(
        "▼ $label ▼",
        color = if (piece != null) PieceViolet else Color.Gray,
        fontSize = TextSizes.Caption,
        fontWeight = if (piece != null) FontWeight.Bold else FontWeight.Normal,
    )
}

@Composable
private fun EanImage(ean: String, format: String?) {
    CodeImage(ean, format ?: DEFAULT_EAN_FORMAT, Modifier.fillMaxWidth(Dimens.EAN_WIDTH_FRACTION).aspectRatio(Dimens.EAN_ASPECT))
}

/** The place's comment, well visible; tap to edit. */
@Composable
private fun CommentBox(comment: String, onClick: () -> Unit) {
    Text(
        "Комментарий: $comment",
        color = CommentInk,
        fontSize = TextSizes.Body,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dimens.CommentCorner))
            .background(Surfaces.Comment)
            .clickable(onClick = onClick)
            .padding(Dimens.CommentPadding),
    )
}
