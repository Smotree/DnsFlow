package ru.dnsflow.app.ui

import ru.dnsflow.app.data.Codes
import ru.dnsflow.app.data.Repo

/** A line for the scanning screen; [error] lines are red and buzz. */
data class ScanMessage(val text: String, val error: Boolean)

/** What to tell after a marking code was scanned for the place with cargo number [number]. */
fun markMessage(result: Repo.MarkResult, number: String): ScanMessage = when (result) {
    is Repo.MarkResult.Attached -> ScanMessage(
        "✓ Код маркировки привязан к месту $number" + (result.eanFromMark?.let { ", EAN $it взят из него" } ?: ""),
        error = false,
    )
    is Repo.MarkResult.TakenBy -> ScanMessage(
        "Этот код маркировки уже у места №${result.place.position} (${Codes.parsePlace(result.place.raw).number}) — это та же единица товара",
        error = true,
    )
    is Repo.MarkResult.OtherProduct -> ScanMessage(
        "Код маркировки от другого товара: в коде EAN ${result.markEan}, у места $number — ${result.placeEan}",
        error = true,
    )
    Repo.MarkResult.NotMarking -> ScanMessage("Не похоже на код маркировки «Честный знак»", error = true)
}
