package com.fredsystems.brilliantboard.engine

import com.fredsystems.brilliantboard.domain.chess.Position
import com.fredsystems.brilliantboard.domain.model.EngineLine
import com.fredsystems.brilliantboard.domain.model.GameRecord
import com.fredsystems.brilliantboard.domain.model.Side

/**
 * Offline fallback evaluator that reuses cloud evaluations embedded in a PGN
 * (`[%eval ...]`, as provided by the Chess.com and Lichess exports). A cloud eval is
 * attached to the move that produced the position, so the eval for a position reached
 * after N moves is the eval stored on move N-1.
 */
class PgnEvaluator(private val game: GameRecord) : PositionEvaluator {
    override suspend fun evaluate(
        fen: String,
        moves: List<String>,
        depth: Int,
        multiPv: Int,
    ): List<EngineLine> {
        val played = moves.size.coerceAtMost(game.moves.size)
        val evaluatedMove = game.moves.getOrNull(played - 1)
        val nextGameMove = game.moves.getOrNull(played)
        val whiteToMove = evaluatedMove?.side?.let { it == Side.BLACK }
            ?: runCatching { Position.fromFen(fen).whiteToMove }.getOrDefault(true)
        val cp = evaluatedMove?.evalCp?.let { if (whiteToMove) it else -it }
            ?: MaterialEvaluator.estimate(fen)
        val mate = evaluatedMove?.mate?.let { if (whiteToMove) it else -it }
        return listOf(
            EngineLine(
                moves = listOfNotNull(nextGameMove?.uci),
                cp = cp,
                mate = mate,
                depth = 0,
            )
        )
    }
}
