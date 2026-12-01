package com.fredsystems.brilliantboard.domain.review

import com.fredsystems.brilliantboard.domain.chess.ChessMove
import com.fredsystems.brilliantboard.domain.chess.Position
import com.fredsystems.brilliantboard.domain.model.EngineLine
import com.fredsystems.brilliantboard.domain.model.EvalPoint
import com.fredsystems.brilliantboard.domain.model.GameRecord
import com.fredsystems.brilliantboard.domain.model.GameReviewReport
import com.fredsystems.brilliantboard.domain.model.MoveBadge
import com.fredsystems.brilliantboard.domain.model.MoveReview
import com.fredsystems.brilliantboard.domain.model.PhaseAccuracy
import com.fredsystems.brilliantboard.domain.model.Side
import com.fredsystems.brilliantboard.domain.model.startPosition
import com.fredsystems.brilliantboard.engine.PositionEvaluator

/** Produces a Chess.com style review from a sequence of engine evaluations. */
object GameReviewEngine {

    suspend fun analyse(
        game: GameRecord,
        evaluator: PositionEvaluator,
        depth: Int = 18,
        multiPv: Int = 3,
        maxPlies: Int = Int.MAX_VALUE,
        onProgress: (Float) -> Unit = {},
    ): GameReviewReport {
        val initialFen = initialFen(game)
        val moves = game.moves.take(maxPlies)
        val uciHistory = mutableListOf<String>()
        val evaluations = mutableListOf<List<EngineLine>>()
        val positionsBefore = mutableListOf<Position>()
        val positionsAfter = mutableListOf<Position>()

        evaluations += evaluator.evaluate(initialFen, emptyList(), depth, multiPv)
        onProgress(0.02f)

        var replay = runCatching { Position.fromFen(initialFen) }.getOrDefault(Position.START)
        moves.forEachIndexed { index, move ->
            positionsBefore += replay
            val parsed = move.uci?.let { raw ->
                replay.parseUci(raw)?.takeIf { replay.isLegal(it) }
            } ?: replay.parseSan(move.san)
            val uci = parsed?.uci ?: move.uci ?: move.san
            uciHistory += uci
            replay = parsed?.let { replay.apply(it) }
                ?: runCatching { Position.fromFen(move.fen) }.getOrDefault(replay)
            positionsAfter += replay
            evaluations += evaluator.evaluate(initialFen, uciHistory, depth, multiPv)
            onProgress((index + 1).toFloat() / moves.size.coerceAtLeast(1) * 0.96f)
        }

        val bookSans = game.opening?.moves?.split(Regex("\\s+"))?.filter { it.isNotBlank() }.orEmpty()
        val reviews = mutableListOf<MoveReview>()
        val graph = mutableListOf<EvalPoint>()
        val whiteLosses = mutableListOf<Float>()
        val blackLosses = mutableListOf<Float>()
        val whiteByPhase = linkedMapOf("Opening" to mutableListOf<Float>(), "Middlegame" to mutableListOf<Float>(), "Endgame" to mutableListOf<Float>())
        val blackByPhase = linkedMapOf("Opening" to mutableListOf<Float>(), "Middlegame" to mutableListOf<Float>(), "Endgame" to mutableListOf<Float>())

        val initialScore = evaluations.firstOrNull()?.firstOrNull()
            ?.let { WinProbability.from(it.cp, it.mate) } ?: 50f
        val initialWhiteWin = if (positionsBefore.firstOrNull()?.whiteToMove != false) {
            initialScore
        } else 100f - initialScore
        graph += EvalPoint(
            ply = 0,
            winPercent = initialWhiteWin,
            cp = evaluations.firstOrNull()?.firstOrNull()?.cp,
            mate = evaluations.firstOrNull()?.firstOrNull()?.mate,
        )

        moves.forEachIndexed { index, move ->
            val beforeLines = evaluations[index]
            val afterLines = evaluations[index + 1]
            val positionBefore = positionsBefore[index]
            val positionAfter = positionsAfter[index]
            val moverIsWhite = move.side == Side.WHITE
            val bestBefore = beforeLines.firstOrNull()
            val bestAfter = afterLines.firstOrNull()
            val secondBest = beforeLines.getOrNull(1)

            val scoreBefore = bestBefore?.let { WinProbability.from(it.cp, it.mate) } ?: 50f
            val afterCp = bestAfter?.cp ?: move.evalCp
            val afterMate = bestAfter?.mate ?: move.mate
            val scoreAfterSideToMove = WinProbability.from(afterCp, afterMate) ?: (100f - scoreBefore)
            val scoreAfterForMover = 100f - scoreAfterSideToMove
            val secondBestWin = secondBest?.let { WinProbability.from(it.cp, it.mate) } ?: scoreAfterForMover

            val winBefore = scoreBefore
            val winAfter = scoreAfterForMover
            val loss = (winBefore - winAfter).coerceAtLeast(0f)
            val cpLoss = if (loss > 0f) {
                (WinProbability.centipawnsFor(winBefore) - WinProbability.centipawnsFor(winAfter))
                    .coerceIn(0, 10_000)
            } else 0

            val fallbackBest = positionBefore.legalMoves().firstOrNull()?.uci
            val bestMove = bestBefore?.moves?.firstOrNull()?.takeIf { raw ->
                positionBefore.parseUci(raw)?.let { positionBefore.isLegal(it) } == true
            } ?: fallbackBest
            val bestLine = buildList {
                bestMove?.let { add(it) }
                (bestBefore?.moves ?: emptyList()).drop(1).forEach { add(it) }
            }
            val missedMate = bestBefore?.mate != null && bestBefore.mate > 0 &&
                bestAfter?.mate == null && !positionAfter.isCheckmate()
            val badge = MoveClassifier.classify(
                ClassificationInput(
                    winBefore = winBefore,
                    winAfter = winAfter,
                    secondBestWinAfter = secondBestWin,
                    isInBook = index < bookSans.size && bookSans[index] == move.san,
                    isOnlyLegalMove = positionBefore.legalMoves().size <= 1,
                    isSacrifice = move.isSacrifice,
                    isEngineTopMove = bestMove?.equals(move.uci, true) == true,
                    missedForcedMate = missedMate,
                    isPromotion = move.san.contains('='),
                    cpLoss = cpLoss,
                )
            )

            if (moverIsWhite) {
                whiteLosses += loss
                whiteByPhase.getValue(phaseOf(move.ply)) += loss
            } else {
                blackLosses += loss
                blackByPhase.getValue(phaseOf(move.ply)) += loss
            }

            val whiteWinAfter = if (positionAfter.whiteToMove) scoreAfterSideToMove else scoreAfterForMover
            graph += EvalPoint(
                ply = move.ply,
                winPercent = whiteWinAfter,
                cp = afterCp,
                mate = afterMate,
            )

            reviews += MoveReview(
                ply = move.ply,
                san = move.san,
                badge = badge,
                winBefore = winBefore,
                winAfter = winAfter,
                winLoss = loss,
                bestMoveUci = bestMove,
                bestLine = bestLine,
                evaluationCp = afterCp,
                mate = afterMate,
                comment = MoveClassifier.comment(badge),
                cpLoss = cpLoss,
            )
        }

        onProgress(1f)
        val whiteAccuracy = AccuracyCalculator.gameAccuracy(whiteLosses)
        val blackAccuracy = AccuracyCalculator.gameAccuracy(blackLosses)
        val phaseAccuracy = listOf("Opening", "Middlegame", "Endgame").mapNotNull { phase ->
            val white = whiteByPhase.getValue(phase)
            val black = blackByPhase.getValue(phase)
            if (white.isEmpty() && black.isEmpty()) null else {
                val combined = white + black
                PhaseAccuracy(phase, AccuracyCalculator.gameAccuracy(combined))
            }
        }
        val whiteScore = if (game.userSide == Side.WHITE) game.result.score else 1f - game.result.score
        return GameReviewReport(
            gameId = game.id,
            whiteAccuracy = whiteAccuracy,
            blackAccuracy = blackAccuracy,
            whitePerformanceElo = AccuracyCalculator.performanceRating(
                score = whiteScore,
                accuracy = whiteAccuracy,
                opponentRating = game.blackElo,
            ),
            blackPerformanceElo = AccuracyCalculator.performanceRating(
                score = 1f - whiteScore,
                accuracy = blackAccuracy,
                opponentRating = game.whiteElo,
            ),
            reviews = reviews,
            evalGraph = graph,
            phaseAccuracy = phaseAccuracy,
        )
    }

    private fun phaseOf(ply: Int): String = when {
        ply <= 20 -> "Opening"
        ply <= 60 -> "Middlegame"
        else -> "Endgame"
    }

    private fun initialFen(game: GameRecord): String = game.startPosition().fen()

    fun badgeFor(winLoss: Float): MoveBadge = MoveClassifier.classify(
        ClassificationInput(winBefore = 50f, winAfter = 50f - winLoss, secondBestWinAfter = 50f - winLoss)
    )
}
