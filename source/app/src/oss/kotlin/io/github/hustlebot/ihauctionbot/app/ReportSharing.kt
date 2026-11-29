package io.github.hustlebot.ihauctionbot.app

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.hustlebot.ihauctionbot.core.report.ReportNames
import io.github.hustlebot.ihauctionbot.core.report.FlightRecorderNames
import java.io.File
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Share the newest saved report with Android's share sheet. The report is packed into one ZIP file in
 * the app's cache (folder [FOLDER], the only folder the FileProvider serves, see res/xml/share_reports.xml); the
 * app that the player chooses only gets read access to exactly this file. Nothing is sent by this app itself.
 * Review round 3 (Nov 23): "Share log only" ([shareLog]) shares just the log as a text file the same way.
 */
object ReportSharing {

    /**
     * Folder in the cache with the ZIP to share – emptied before every share (only ever one file), and deleted the next
     * time the app is opened (see ReportSender.deleteOld).
     */
    private const val FOLDER = ReportSender.SHARED_FOLDER

    private val worker = Executors.newSingleThreadExecutor()

    fun share(act: Activity) {
        Toast.makeText(act, "Preparing the report …", Toast.LENGTH_SHORT).show()
        worker.execute {
            val report = ReportSender.newestReport(act)
            if (report == null) {
                act.runOnUiThread { Toast.makeText(act, "No report saved yet – tap \"Save report\" first.", Toast.LENGTH_LONG).show() }
                return@execute
            }
            val zip = try {
                pack(act, report)
            } catch (e: Exception) {
                act.runOnUiThread { Toast.makeText(act, "Could not pack the report (${e.javaClass.simpleName}).", Toast.LENGTH_LONG).show() }
                return@execute
            }
            val uri = FileProvider.getUriForFile(act, act.packageName + ".reports", zip)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "IH Auction Bot report ${report.name}")
                clipData = ClipData.newRawUri(report.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.runOnUiThread {
                if (!act.isDestroyed) act.startActivity(Intent.createChooser(sendIntent, "Share report"))
            }
        }
    }

    /**
     * Review round 3 (Nov 23): "Share log only" – the log (at most the last 14 days) as ONE text file, without any
     * screenshot, through the same safe path as a report (cache/shared/, read-only for the app the player picks).
     * Never the secondary password (it is never logged).
     */
    fun shareLog(act: Activity) {
        Toast.makeText(act, "Preparing the log …", Toast.LENGTH_SHORT).show()
        worker.execute {
            val file = try {
                writeLog(act)
            } catch (e: Exception) {
                act.runOnUiThread { Toast.makeText(act, "Could not prepare the log (${e.javaClass.simpleName}).", Toast.LENGTH_LONG).show() }
                return@execute
            }
            val uri = FileProvider.getUriForFile(act, act.packageName + ".reports", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "IH Auction Bot log")
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.runOnUiThread {
                if (!act.isDestroyed) act.startActivity(Intent.createChooser(sendIntent, "Share log (privately)"))
            }
        }
    }

    /** Writes the log into the only folder the FileProvider serves (emptied first – only ever one file). */
    private fun writeLog(ctx: Context): File {
        val folder = File(ctx.cacheDir, FOLDER).apply {
            deleteRecursively()
            mkdirs()
        }
        val current = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)
        val file = File(folder, "IH-Auction-Bot-log-" + current.toString().replace(':', '-') + ".txt")
        val header = "IH Auction Bot log – version ${AppInfo.version(ctx)}, ${Build.MANUFACTURER} ${Build.MODEL}, " +
            "Android ${Build.VERSION.RELEASE ?: "?"}, shared $current\n" +
            "Only the log: no screenshots, no secondary password.\n\n"
        file.writeText(header + BotState.logWhole())
        return file
    }

    /** Packs only the files of the report (same rules as everywhere: no other file of the app can end up in it). */
    private fun pack(ctx: Context, report: File): File {
        val folder = File(ctx.cacheDir, FOLDER).apply {
            deleteRecursively()
            mkdirs()
        }
        val zip = File(folder, report.name + ".zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            report.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { f ->
                val name = f.relativeTo(report).invariantSeparatorsPath
                val allowed = ReportNames.belongsToReport(name) || FlightRecorderNames.belongsTo(name) ||
                    (name.startsWith(ReportSender.FLIGHT_SUBFOLDER + "/") && FlightRecorderNames.isImageFile(name.substringAfter('/')))
                if (!allowed) return@forEach
                z.putNextEntry(ZipEntry(report.name + "/" + name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return zip
    }
}
