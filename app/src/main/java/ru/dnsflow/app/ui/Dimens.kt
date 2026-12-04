package ru.dnsflow.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Spacing and sizes shared by the screens, so every offset lives in one place. */
object Dimens {
    /** Around the content of a screen. */
    val ScreenPadding = 12.dp
    /** Around a list and between its cards. */
    val ListPadding = 8.dp
    val CardGap = 4.dp
    val CardPadding = 12.dp
    /** Between neighbouring controls in a row or column. */
    val Gap = 8.dp
    val SmallGap = 4.dp
    val ChipGap = 6.dp
    /** Indent of the small caption under a search field. */
    val CaptionIndent = 12.dp

    val MainButtonHeight = 52.dp
    val IconSize = 20.dp
    /** Tallest a help dialog gets before it scrolls. */
    val HelpMaxHeight = 480.dp
    /** Empty band between two codes on the review screen, so the 1C scanner reads only the one aimed at. */
    val CodeGap = 120.dp
    /** Width share of a 2D code (place QR, marking) when a second code is shown below it. */
    const val TWO_CODES_2D_FRACTION = 0.55f

    /** "Предыдущее" / "Далее" under the codes: "Далее" is the one pressed all the time. */
    val StepButtonHeight = 64.dp
    const val PREV_BUTTON_WEIGHT = 1.2f
    const val NEXT_BUTTON_WEIGHT = 2f

    /** Width share and shape of the codes on the review screen. */
    const val PLACE_2D_FRACTION = 0.85f
    const val EAN_WIDTH_FRACTION = 0.8f
    const val EAN_ASPECT = 3.4f
    const val PLACE_1D_ASPECT = 2.6f

    /** Rounded box around a comment. */
    val CommentPadding = 10.dp
    val CommentCorner = 8.dp

    /** "Jump by dragging" bar under the review top bar: thin at rest, thicker under the finger. */
    val ScrubTouchHeight = 28.dp
    val ScrubTrackHeight = 4.dp
    val ScrubTrackActiveHeight = 10.dp
    val ScrubThumbRadius = 7.dp
    val ScrubThumbActiveRadius = 11.dp
    /** Where the place preview floats while dragging, below the bar. */
    val ScrubPreviewOffset = 12.dp
    val ScrubPreviewPadding = 14.dp

    /** A piece number under the QR on the review screen ("Части: 1 2 3"). */
    val PieceButton = 40.dp
    /** Number between the − and + buttons of a stepper. */
    val StepperValueWidth = 32.dp
    /** Rows of the "jump to place" list. */
    val JumpRowPadding = 10.dp
    val JumpPositionWidth = 44.dp
    /** Share of the screen height the "jump to place" list may take. */
    const val JUMP_LIST_HEIGHT_FRACTION = 0.6f
}

/** Text sizes shared by the screens. */
object TextSizes {
    val Caption = 12.sp
    val Small = 13.sp
    val Body = 15.sp
    val Title = 17.sp
}

/** Backgrounds shared by the screens. */
object Surfaces {
    val Screen = Color(0xFFF4F4F4)
    val Card = Color.White
    val Problem = Color(0xFFFFEBEE)
    val Hint = Color(0xFFFFF8E1)
    val HintAccent = Color(0xFFF9A825)
    val GroupHeader = Color(0xFF616161)
    /** Scanning step "marking code". */
    val MarkStep = Color(0xFF4527A0)
    val PhotoButton = Color(0xFF455A64)
    val CommentButton = Color(0xFF37474F)
    /** Behind a place's comment. */
    val Comment = Color(0xFFECEFF1)
    /** Unfilled part of the review progress / jump bar. */
    val ScrubTrack = Color(0xFFE0E0E0)
    val ScrubPreview = Color(0xE6212121)
    val ScrubThumb = Color(0xFF424242)
}
