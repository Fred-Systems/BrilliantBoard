package com.fredsystems.brilliantboard.util

import android.annotation.SuppressLint
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import com.fredsystems.brilliantboard.domain.model.GameRecord
import com.fredsystems.brilliantboard.domain.model.GameReviewReport
import com.fredsystems.brilliantboard.domain.scouting.GameplanCard

/** Generates simple HTML reports and sends them to Android's system print / PDF dialog. */
object ReportPrinter {
    private var heldView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun print(context: Context, title: String, html: String) {
        val view = WebView(context.applicationContext)
        heldView = view
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(webView: WebView?, url: String?) {
                val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
                val adapter = webView?.createPrintDocumentAdapter(title) ?: return
                runCatching { manager.print(title, adapter, PrintAttributes.Builder().build()) }
            }
        }
        view.loadDataWithBaseURL(null, page(title, html), "text/html", "UTF-8", null)
    }

    fun page(title: String, body: String): String = """
        <!DOCTYPE html><html><head><meta charset="utf-8"><title>${escape(title)}</title>
        <style>
          body{font-family:sans-serif;color:#111;margin:32px;line-height:1.45}
          h1{color:#0b6b63;border-bottom:2px solid #0b6b63;padding-bottom:6px}
          h2{margin-top:24px;color:#333;font-size:16px}
          table{border-collapse:collapse;width:100%;margin:10px 0 18px}
          th,td{border:1px solid #ccc;padding:6px 8px;text-align:left;font-size:13px}
          th{background:#eef5f4}
          li{margin:4px 0}
        </style></head><body><h1>${escape(title)}</h1>$body</body></html>
    """.trimIndent()

    fun escape(value: String): String = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    fun cardHtml(card: GameplanCard): String = buildString {
        append("<p>Platform: ${escape(card.platform.label)} · Games analysed: ${card.gamesAnalyzed}</p>")
        append("<h2>Recommendations</h2><ul>")
        card.recommendations.forEach { append("<li>${escape(it)}</li>") }
        append("</ul><h2>Opening weaknesses</h2>")
        append("<table><tr><th>Side</th><th>Opening</th><th>Score</th><th>Games</th></tr>")
        (card.worstAsWhite + card.worstAsBlack).forEach {
            append("<tr><td>${it.side.label}</td><td>${escape(it.openingName.ifBlank { it.eco })}</td>" +
                "<td>${it.wdl.scorePercent.toInt()}%</td><td>${it.games}</td></tr>")
        }
        append("</table><h2>Repertoire & psychology</h2><table>")
        card.topFirstMoves.forEach {
            append("<tr><td>${escape(it.move)}</td><td>${it.count} games (${it.percentage.toInt()}%)</td></tr>")
        }
        append("</table><p>Aggression ${card.style.aggressionScore.toInt()}% · " +
            "Trade happiness ${card.style.tradeHappiness.toInt()}% · " +
            "Tilt susceptibility ${card.style.tiltSusceptibility.toInt()}%</p>")
        append("<p>Head-to-head: ${card.headToHead.games} games · " +
            "${card.headToHead.wdl.scorePercent.toInt()}% score</p>")
    }

    fun reviewHtml(title: String, report: GameReviewReport): String = buildString {
        append("<p>White accuracy ${report.whiteAccuracy.toInt()}% · Black accuracy ${report.blackAccuracy.toInt()}%</p>")
        append("<table><tr><th>Metric</th><th>White</th><th>Black</th></tr>" +
            "<tr><td>Performance Elo</td><td>${report.whitePerformanceElo}</td><td>${report.blackPerformanceElo}</td></tr>" +
            "<tr><td>Blunders</td><td>${report.blunders}</td><td>—</td></tr>" +
            "<tr><td>Mistakes</td><td>${report.mistakes}</td><td>—</td></tr>" +
            "<tr><td>Brilliant moves</td><td>${report.brilliancies}</td><td>—</td></tr></table>")
        append("<h2>Critical moves</h2><table><tr><th>Ply</th><th>Move</th><th>Badge</th><th>Win% lost</th></tr>")
        report.reviews.filter { it.isCritical }.forEach {
            append("<tr><td>${it.ply}</td><td>${escape(it.san)}</td><td>${escape(it.badge.description)}</td>" +
                "<td>${it.winLoss.toInt()}%</td></tr>")
        }
        append("</table>")
        if (report.phaseAccuracy.isNotEmpty()) {
            append("<h2>Phase accuracy</h2><table><tr><th>Phase</th><th>Accuracy</th></tr>")
            report.phaseAccuracy.forEach {
                append("<tr><td>${escape(it.label)}</td><td>${it.accuracy.toInt()}%</td></tr>")
            }
            append("</table>")
        }
        append("<p>Title: ${escape(title)}</p>")
    }

    fun multiGamePgn(games: List<GameRecord>): String = buildString {
        games.forEach { game ->
            if (isNotEmpty()) append("\n\n")
            append(game.pgn ?: "[Event \"${escape(game.opening?.name.orEmpty())}\"]\n" +
                "[White \"${escape(game.white)}\"]\n[Black \"${escape(game.black)}\"]\n" +
                "[Result \"${when (game.whiteResult) {
                    com.fredsystems.brilliantboard.domain.model.GameResult.WIN -> "1-0"
                    com.fredsystems.brilliantboard.domain.model.GameResult.LOSS -> "0-1"
                    else -> "1/2-1/2"
                }}\"]\n\n${game.moves.joinToString(" ") { it.san }}")
        }
    }

    fun simpleHtml(title: String, lines: List<String>): String = buildString {
        append("<h2>${escape(title)}</h2><table>")
        lines.forEach { append("<tr><td>${escape(it)}</td></tr>") }
        append("</table>")
    }
}
