package dev.neoneon.flamingo

import androidx.compose.ui.graphics.toArgb
import dev.neoneon.chesskit.Piece
import dev.neoneon.chesskit.Square
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The board draws iOS's newspaper pieces from res/drawable/piece_*.xml, which flamingo's
 * scripts/generate_chess_pieces.py writes. These tests hold the mapping to the file names the script
 * uses, and the files to the board's two colors.
 */
class NewspaperPieceTest {

    private val letters = mapOf(
        Piece.Kind.pawn to "p",
        Piece.Kind.knight to "n",
        Piece.Kind.bishop to "b",
        Piece.Kind.rook to "r",
        Piece.Kind.queen to "q",
        Piece.Kind.king to "k",
    )

    // Spelled out rather than looked up by name: the Light SDK's build plugin bans reflection, test
    // sources included. Naming each constant also proves at compile time that every file exists.
    private val pieceIds = mapOf(
        "piece_wp" to R.drawable.piece_wp,
        "piece_wn" to R.drawable.piece_wn,
        "piece_wb" to R.drawable.piece_wb,
        "piece_wr" to R.drawable.piece_wr,
        "piece_wq" to R.drawable.piece_wq,
        "piece_wk" to R.drawable.piece_wk,
        "piece_bp" to R.drawable.piece_bp,
        "piece_bn" to R.drawable.piece_bn,
        "piece_bb" to R.drawable.piece_bb,
        "piece_br" to R.drawable.piece_br,
        "piece_bq" to R.drawable.piece_bq,
        "piece_bk" to R.drawable.piece_bk,
    )

    private val haloIds = mapOf(
        "piece_halo_p" to R.drawable.piece_halo_p,
        "piece_halo_n" to R.drawable.piece_halo_n,
        "piece_halo_b" to R.drawable.piece_halo_b,
        "piece_halo_r" to R.drawable.piece_halo_r,
        "piece_halo_q" to R.drawable.piece_halo_q,
        "piece_halo_k" to R.drawable.piece_halo_k,
    )

    private fun pieceName(color: Piece.Color, kind: Piece.Kind) = "piece_${color.rawValue}${letters.getValue(kind)}"

    private fun haloName(kind: Piece.Kind) = "piece_halo_${letters.getValue(kind)}"

    private val drawables: File =
        listOf(File("src/main/res/drawable"), File("tool/src/main/res/drawable")).first { it.isDirectory }

    @Test
    fun everyPieceIsDrawnFromTheDrawableNamedAfterIt() {
        val names = Piece.Color.entries.flatMap { color -> Piece.Kind.entries.map { pieceName(color, it) } }
        assertEquals(pieceIds.keys, names.toSet())
        for (color in Piece.Color.entries) {
            for (kind in Piece.Kind.entries) {
                assertEquals(pieceIds.getValue(pieceName(color, kind)), pieceDrawable(color, kind), "$color $kind")
            }
        }
    }

    @Test
    fun noTwoPiecesShareADrawable() {
        val ids = Piece.Color.entries.flatMap { color -> Piece.Kind.entries.map { pieceDrawable(color, it) } }
        assertEquals(12, ids.toSet().size)
    }

    @Test
    fun everyKindHasTheHaloNamedAfterIt() {
        assertEquals(haloIds.keys, Piece.Kind.entries.map { haloName(it) }.toSet())
        for (kind in Piece.Kind.entries) {
            assertEquals(haloIds.getValue(haloName(kind)), pieceHaloDrawable(kind), "$kind")
        }
    }

    @Test
    fun theDrawablesAreGeneratedAndDrawnOnlyInTheBoardsInkAndPaper() {
        val board = setOf(NEWSPRINT_INK, NEWSPRINT_PAPER).map { "#%06X".format(it.toArgb() and 0xFFFFFF) }.toSet()
        val names = Piece.Color.entries.flatMap { color -> Piece.Kind.entries.map { pieceName(color, it) } } +
            Piece.Kind.entries.map { haloName(it) }
        for (name in names) {
            val xml = File(drawables, "$name.xml").readText()
            assertTrue("generate_chess_pieces.py" in xml, "$name.xml doesn't say it's generated")
            val colors = Regex("""android:(?:fill|stroke)Color="(#[0-9A-Fa-f]{6})"""")
                .findAll(xml).map { it.groupValues[1].uppercase() }.toSet()
            assertTrue(colors.isNotEmpty(), "$name.xml draws nothing")
            assertTrue(board.containsAll(colors), "$name.xml draws in $colors, the board in $board")
        }
    }

    @Test
    fun aPieceIsReadOutByColorAndKind() {
        assertEquals("White knight", pieceDescription(Piece(Piece.Kind.knight, Piece.Color.white, Square("g1"))))
        assertEquals("Black pawn", pieceDescription(Piece(Piece.Kind.pawn, Piece.Color.black, Square("e7"))))
    }
}
