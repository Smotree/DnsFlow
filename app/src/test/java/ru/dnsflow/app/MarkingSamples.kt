package ru.dnsflow.app

import ru.dnsflow.app.data.Marking

/** Two real "Честный знак" codes read from two boxes of the same product: same GTIN, different units. */
object MarkingSamples {
    private val GS = Marking.GS
    const val GTIN = "04680553280744"
    const val EAN = "4680553280744"
    const val FIRST_SERIAL = "5LNRb<)Symhe6YR<jpIc"
    const val SECOND_SERIAL = "58PWJFAN?FECfaSj\"OFh"

    /** As the scanner returns them: with the leading GS. */
    val FIRST = "${GS}01${GTIN}21$FIRST_SERIAL${GS}91EE11${GS}92K6sEQYMCTKIp4MpCWUkvPMVA6VTEq/KoP5cneibecRg="
    val SECOND = "${GS}01${GTIN}21$SECOND_SERIAL${GS}91EE11${GS}92z0OnIt9xKPdiHqMCyMWj0PoZp4uAkEkedbTtmaJkUMM="
}
