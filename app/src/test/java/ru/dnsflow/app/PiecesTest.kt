package ru.dnsflow.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.dnsflow.app.data.Merge
import ru.dnsflow.app.data.Merge.stamp
import ru.dnsflow.app.data.Piece
import ru.dnsflow.app.data.Pieces
import ru.dnsflow.app.data.Place
import ru.dnsflow.app.ui.separatePieces

/** A box plus items the warehouse sent apart from it under the same cargo-place label. */
class PiecesTest {
    private val box = Place(sessionId = 1, position = 1, raw = "mst161020261701220045718238", format = "QR_CODE", scannedAt = 1, updatedAt = 1)

    @Test fun cardTextForThreeKettlesApart() {
        assertNull(separatePieces(box))
        val p = box.copy(pieces = 4, extraEans = "4600000000017\n4600000000017\n4600000000017")
        assertEquals("Всего 4 шт.: коробка + 3 отдельно — 4600000000017 ×3", separatePieces(p))
        val partly = box.copy(pieces = 4, extraEans = "4600000000017")
        assertEquals("Всего 4 шт.: коробка + 3 отдельно — 4600000000017 (+2 без EAN)", separatePieces(partly))
        assertEquals("Всего 3 шт.: коробка + 2 отдельно", separatePieces(box.copy(pieces = 3)))
    }

    @Test fun piecesAddedOnAnotherPhoneArrive() {
        val remote = box.copy(pieces = 4, extraEans = "4600000000017\n4600000000017", updatedAt = 5)
        val merged = Merge.merge(box, remote, now = 10, localName = "A")!!.place
        assertEquals(4, merged.pieces)
        assertEquals("4600000000017\n4600000000017", merged.extraEans)
    }

    @Test fun splitOnAPhoneWithAStaleCopyKeepsPieces() {
        // Phone A adds two separate pieces while out of reach; phone B, not knowing, splits the 1C check later.
        val onA = box.copy(pieces = 3, extraEans = "4600000000017").stamp(Merge.Group.PIECES, 5)
        val onB = box.copy(part = 2).stamp(Merge.Group.PART, 10)
        val atA = Merge.merge(onA, onB, now = 20, localName = "A")!!.place
        val atB = Merge.merge(onB, onA, now = 20, localName = "B")!!.place
        for (p in listOf(atA, atB)) {
            assertEquals(3, p.pieces)
            assertEquals("4600000000017", p.extraEans)
            assertEquals(2, p.part)
        }
    }

    @Test fun eanFixedElsewhereDoesNotDropPieces() {
        val onA = box.copy(pieces = 2).stamp(Merge.Group.PIECES, 5)
        val onB = box.copy(ean = "4680553317372", eanFormat = "EAN_13").stamp(Merge.Group.EAN, 9)
        val atA = Merge.merge(onA, onB, now = 20, localName = "A")!!.place
        assertEquals(2, atA.pieces)
        assertEquals("4680553317372", atA.ean)
    }

    @Test fun phoneBefore22StillMergesByUpdatedAt() {
        // An old phone sends no group times: its copy counts as edited entirely at updatedAt.
        val local = box.copy(pieces = 2).stamp(Merge.Group.PIECES, 5)
        val old = box.copy(problem = true, problemNote = "Коробка вскрыта", updatedAt = 3)
        val merged = Merge.merge(local, old, now = 20, localName = "A")?.place ?: local
        assertEquals(2, merged.pieces)
    }

    @Test fun everyPieceIsListedOnItsOwn() {
        // Place 101 of the 02.12 acceptance: a Redmond box, one more Redmond and two Aceline apart.
        // The review showed "отдельная часть ×2" and read as 3 items instead of 4.
        val p = box.copy(ean = REDMOND, pieces = 4, extraEans = "$REDMOND\n$ACELINE\n$ACELINE")
        assertEquals(
            listOf(Piece(1, 4, REDMOND), Piece(2, 4, REDMOND), Piece(3, 4, ACELINE), Piece(4, 4, ACELINE)),
            Pieces.of(p),
        )
        assertEquals(true, Pieces.of(p).first().isBox)
    }

    @Test fun unscannedPiecesComeLastAndExtraEansAreCapped() {
        val p = box.copy(pieces = 3, extraEans = REDMOND)
        assertEquals(listOf(null, REDMOND, null), Pieces.of(p).map { it.ean })
        // More EANs than pieces (a piece was removed on another phone): only the pieces count.
        assertEquals(2, Pieces.of(box.copy(pieces = 2, extraEans = "$REDMOND\n$ACELINE")).size)
        assertEquals(listOf(Piece(1, 1, null)), Pieces.of(box))
    }

    private companion object {
        const val REDMOND = "5055323662768"
        const val ACELINE = "4680553347171"
    }
}
