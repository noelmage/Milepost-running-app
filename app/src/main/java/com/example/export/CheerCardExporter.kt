package com.example.export

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.domain.CheerPlan
import com.example.domain.ComputedSpotSchedule
import com.example.domain.FeasibilityRating
import com.example.domain.RaceFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Generates an editorial, printable 1-page PDF Cheering Card for friends and family
 * using Android's built-in PdfDocument API and shares it safely through FileProvider.
 */
object CheerCardExporter {

    private const val SHARED_DIR = "shared_cards"
    private const val PAGE_WIDTH = 612   // US Letter 8.5 in at 72 dpi
    private const val PAGE_HEIGHT = 792  // US Letter 11 in at 72 dpi
    private const val MARGIN = 36f

    suspend fun exportAndSharePdf(
        context: Context,
        plan: CheerPlan,
        schedule: List<ComputedSpotSchedule>
    ): Result<Unit> = runCatching {
        val pdfFile = withContext(Dispatchers.IO) {
            generatePdfFile(context, plan, schedule)
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Milepost Cheering Card: ${plan.raceName}")
            putExtra(
                Intent.EXTRA_TEXT,
                "Attached is the Milepost Race-Day Cheering Card for ${plan.runnerName} at ${plan.raceName} (Crew Code: ${plan.shareCode})."
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Milepost PDF Card").apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    private fun generatePdfFile(
        context: Context,
        plan: CheerPlan,
        schedule: List<ComputedSpotSchedule>
    ): File {
        val dir = File(context.cacheDir, SHARED_DIR).apply { mkdirs() }
        val safeName = plan.raceName
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .take(32)
            .ifBlank { "Race" }
        val outFile = File(dir, "Milepost_${safeName}_Card.pdf")

        val doc = PdfDocument()
        try {
        val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        // Editorial warm palette
        val parchment = Color.rgb(247, 243, 235)
        val cardWhite = Color.rgb(255, 253, 249)
        val terracotta = Color.rgb(200, 75, 49)
        val pine = Color.rgb(45, 90, 67)
        val ochre = Color.rgb(186, 122, 24)
        val crimson = Color.rgb(179, 38, 30)
        val ink = Color.rgb(30, 27, 24)
        val muted = Color.rgb(92, 85, 77)
        val hairline = Color.rgb(213, 203, 185)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }

        // Page background
        fillPaint.color = parchment
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), PAGE_HEIGHT.toFloat(), fillPaint)

        // Top terracotta masthead bar
        fillPaint.color = terracotta
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 10f, fillPaint)

        var y = 38f

        // Kicker
        val kickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = terracotta
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        canvas.drawText("MILEPOST RACE-DAY CHEERING CARD", MARGIN, y, kickerPaint)

        // Crew code badge top-right
        if (plan.shareCode.isNotBlank()) {
            val codeBadge = RectF(PAGE_WIDTH - MARGIN - 132f, 22f, PAGE_WIDTH - MARGIN, 52f)
            fillPaint.color = cardWhite
            canvas.drawRoundRect(codeBadge, 8f, 8f, fillPaint)
            strokePaint.color = terracotta
            canvas.drawRoundRect(codeBadge, 8f, 8f, strokePaint)

            val codeLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted
                textSize = 7.5f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val codeVal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = terracotta
                textSize = 12f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            canvas.drawText("CREW CODE", codeBadge.centerX(), codeBadge.top + 11f, codeLabel)
            canvas.drawText(plan.shareCode, codeBadge.centerX(), codeBadge.top + 25f, codeVal)
        }

        y += 24f
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 21f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.drawText(ellipsize(plan.raceName, titlePaint, PAGE_WIDTH - MARGIN * 2 - 140f), MARGIN, y, titlePaint)

        y += 18f
        val bibPart = if (plan.runnerBib.isNotBlank()) " · Bib #${plan.runnerBib}" else ""
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val runnerLine = "Runner: ${plan.runnerName}$bibPart  |  Wave: ${RaceFormatters.formatDateTime(plan.waveStartEpochMillis)}"
        canvas.drawText(ellipsize(runnerLine, metaPaint, PAGE_WIDTH - MARGIN * 2), MARGIN, y, metaPaint)

        y += 16f
        val paceLine = "Goal Pace: ${RaceFormatters.formatPace(plan.targetPaceSecPerKm, plan.useMiles)}  |  Mode: ${plan.parsedTravelMode().label}  |  Traffic: ${plan.parsedTrafficLevel().label}"
        canvas.drawText(ellipsize(paceLine, metaPaint, PAGE_WIDTH - MARGIN * 2), MARGIN, y, metaPaint)

        y += 14f
        strokePaint.color = hairline
        canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, strokePaint)
        y += 18f

        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pine
            textSize = 10f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.1f
        }
        canvas.drawText("VIEWING STATIONS (${schedule.size})", MARGIN, y, sectionPaint)
        y += 12f

        val spotTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 12.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val etaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = terracotta
            textSize = 13f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pine
            textSize = 9.2f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val badgeNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val maxContentY = PAGE_HEIGHT - 44f
        schedule.forEachIndexed { idx, item ->
            val hasNote = item.spot.crowdNote.isNotBlank()
            val hasTip = item.spot.transitTip.isNotBlank()
            val cardHeight = 52f + (if (hasNote) 14f else 0f) + (if (hasTip) 14f else 0f)
            if (y + cardHeight > maxContentY) return@forEachIndexed

            val cardRect = RectF(MARGIN, y, PAGE_WIDTH - MARGIN, y + cardHeight)
            fillPaint.color = cardWhite
            canvas.drawRoundRect(cardRect, 10f, 10f, fillPaint)
            strokePaint.color = hairline
            canvas.drawRoundRect(cardRect, 10f, 10f, strokePaint)

            // Station medallion
            val badgeColor = when (item.feasibility) {
                FeasibilityRating.COMFORTABLE -> pine
                FeasibilityRating.TIGHT -> ochre
                FeasibilityRating.AT_RISK -> crimson
            }
            val cx = cardRect.left + 22f
            val cy = cardRect.top + 24f
            fillPaint.color = badgeColor
            canvas.drawCircle(cx, cy, 11f, fillPaint)
            val numY = cy - (badgeNumPaint.descent() + badgeNumPaint.ascent()) / 2f
            canvas.drawText((idx + 1).toString(), cx, numY, badgeNumPaint)

            val textX = cardRect.left + 42f
            val rightX = cardRect.right - 14f
            val nameMaxW = (rightX - textX) - 78f

            canvas.drawText(ellipsize(item.spot.name, spotTitlePaint, nameMaxW), textX, cardRect.top + 21f, spotTitlePaint)
            canvas.drawText(RaceFormatters.formatClockTime(item.runnerEtaEpochMillis), rightX, cardRect.top + 21f, etaPaint)

            val distStr = RaceFormatters.formatDistance(item.spot.distanceKm, plan.useMiles)
            val leavePart = item.recommendedLeavePrevEpochMillis?.let { leaveMs ->
                val verb = if (idx == 0) "Arrive by" else "Leave by"
                " · $verb ${RaceFormatters.formatClockTime(leaveMs)}"
            }.orEmpty()
            val transferPart = if (idx > 0) {
                " · ${item.baseTransitMinutes}m move + ${item.congestionDelayMinutes}m crowd (${item.feasibility.label})"
            } else {
                ""
            }
            canvas.drawText(
                ellipsize("$distStr$leavePart$transferPart", subPaint, rightX - textX),
                textX,
                cardRect.top + 37f,
                subPaint
            )

            var detailY = cardRect.top + 52f
            if (hasNote) {
                canvas.drawText(
                    ellipsize(item.spot.crowdNote, subPaint, rightX - textX),
                    textX,
                    detailY,
                    subPaint
                )
                detailY += 14f
            }
            if (hasTip) {
                canvas.drawText(
                    ellipsize("Transit: ${item.spot.transitTip}", tipPaint, rightX - textX),
                    textX,
                    detailY,
                    tipPaint
                )
            }

            y += cardHeight + 10f
        }

        // Footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 8.5f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(
            "Generated by Milepost · Open Milepost & enter crew code ${plan.shareCode} for live splits and map updates",
            PAGE_WIDTH / 2f,
            PAGE_HEIGHT - 20f,
            footerPaint
        )

        doc.finishPage(page)
        FileOutputStream(outFile).use { fos ->
            doc.writeTo(fos)
        }
        return outFile
        } finally {
            doc.close()
        }
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + ellipsis) > maxWidth) {
            end -= 1
        }
        return text.substring(0, end).trimEnd() + ellipsis
    }
}
