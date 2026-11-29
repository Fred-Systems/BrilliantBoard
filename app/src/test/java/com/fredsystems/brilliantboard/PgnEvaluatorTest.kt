package com.fredsystems.brilliantboard

import com.fredsystems.brilliantboard.domain.chess.Position
import com.fredsystems.brilliantboard.domain.model.MoveRecord
import com.fredsystems.brilliantboard.domain.model.Side
import com.fredsystems.brilliantboard.engine.PgnEvaluator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PgnEvaluatorTest {
    @Test
    fun usesTheEvalAttachedToTheMoveThatCreatedThePosition() = runBlocking {
        val firstFen = Position.START.apply(Position.START.parseUci("e2e4")!!).fen()
        val secondFen = Position.fromFen(firstFen).apply(Position.fromFen(firstFen).parseUci("e7e5")!!).fen()
        val game = testGame(
            moves = listOf(
                MoveRecord(1, "e4", "e2e4", firstFen, evalCp = 30, side = Side.WHITE),
                MoveRecord(2, "e5", "e7e5", secondFen, evalCp = -10, side = Side.BLACK),
            ),
        )
        val evaluator = PgnEvaluator(game)

        val beforeSecond = evaluator.evaluate(Position.START.fen(), listOf("e2e4"), 12, 3)
        assertEquals(-30, beforeSecond.first().cp)
        assertTrue(beforeSecond.first().moves.isNotEmpty())

        val afterSecond = evaluator.evaluate(Position.START.fen(), listOf("e2e4", "e7e5"), 12, 3)
        assertEquals(-10, afterSecond.first().cp)
    }
}
