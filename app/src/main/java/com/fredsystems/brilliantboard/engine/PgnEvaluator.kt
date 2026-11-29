package com.fredsystems.brilliantboard.engine

import com.fredsystems.brilliantboard.domain.chess.Position
import com.fredsystems.brilliantboard.domain.model.EngineLine
import com.fredsystems.brilliantboard.domain.model.GameRecord

/**
 * Offline fallback evaluator that reuses cloud evaluations embedded in a PGN
 * (`[%eval ...]`, as provided by the Chess.com and Lichess exports). It replays the
 * supplied UCI history so material estimates and suggested moves match the real position.
 */
class PgnEvaluator(private val game: GameRecord) : PositionEvaluator {
    override suspend fun evaluate(
        fen: String,
        moves: List<String>,
        depth: Int,
        multiPv: Int,
    ): List<EngineLine> {
        var position = runCatching { Position.fromFen(fen) }.getOrDefault(Position.START)
        moves.forEach { uci ->
            val move = position.parseUci(uci)?.takeIf { position.isLegal(it) }
                ?: position.parseSan(uci)?.takeIf { position.isLegal(it) }
            if (move != null) position = position.apply(move)
        }
        val played = moves.size.coerceAtMost(game.moves.size)
        val evaluatedMove = game.moves.getOrNull(played - 1)
        val nextGameMove = game.moves.getOrNull(played)
        val whiteToMove = evaluatedMove?.side?.let { it == com.fredsystems.brilliantboard.domain.model.Side.BLACK }
            ?: position.whiteToMove
        val cp = evaluatedMove?.evalCp?.let { if (whiteToMove) it else -it }
            ?: MaterialEvaluator.estimate(position.fen())
        val mate = evaluatedMove?.mate?.let { if (whiteToMove) it else -it }
        val bestMove = position.legalMoves()
            .minByOrNull { MaterialEvaluator.estimate(position.apply(it).fen()) }
            ?.uci ?: nextGameMove?.uci
        return listOf(EngineLine(moves = listOfNotNull(bestMove), cp = cp, mate = mate, depth = 0))
    }
}
