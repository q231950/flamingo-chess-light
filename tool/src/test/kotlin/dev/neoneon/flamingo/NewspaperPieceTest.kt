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

    private fun drawableId(name: String): Int = R.drawable::class.java.getField(name).getInt(null)

    private fun pieceName(color: Piece.Color, kind: Piece.Kind) = "piece_${color.rawValue}${letters.getValue(kind)}"

    private val drawables: File =
        listOf(File("src/main/res/drawable"), File("tool/src/main/res/drawable")).first { it.isDirectory }

    @Test
    fun everyPieceIsDrawnFromTheDrawableNamedAfterIt() {
        for (color in Piece.Color.entries) {
            for (kind in Piece.Kind.entries) {
                assertEquals(drawableId(pieceName(color, kind)), pieceDrawable(color, kind), "$color $kind")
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
        for (kind in Piece.Kind.entries) {
            assertEquals(drawableId("piece_halo_${letters.getValue(kind)}"), pieceHaloDrawable(kind), "$kind")
        }
    }

    @Test
    fun theDrawablesAreGeneratedAndDrawnOnlyInTheBoardsInkAndPaper() {
        val board = setOf(NEWSPRINT_INK, NEWSPRINT_PAPER).map { "#%06X".format(it.toArgb() and 0xFFFFFF) }.toSet()
        val names = Piece.Color.entries.flatMap { color -> Piece.Kind.entries.map { pieceName(color, it) } } +
            Piece.Kind.entries.map { "piece_halo_${letters.getValue(it)}" }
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
