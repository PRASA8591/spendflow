package com.example.data.remote

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.currency.CurrencyManager
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.LedgerCalculator
import com.example.data.model.TransactionType
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReportExporter {
    fun buildCsvContent(
        transactions: List<TransactionEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        accounts: List<FinancialAccountEntity> = emptyList(),
        transfers: List<TransferEntity> = emptyList()
    ): String {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val accountMap = accounts.associateBy { it.id }
        val sb = StringBuilder()
        sb.appendLine("Date,Type,Account,Category,Amount,Currency,ExchangeRate,Converted($baseCurrency),PaymentMethod,Note")
        for (tx in transactions.filter { !it.deleted && it.transferId.isNullOrBlank() }) {
            val converted = LedgerCalculator.resolveTransactionInBase(tx, baseCurrency, currencyManager)
            val safeNote = (tx.note ?: "").replace("\"", "\"\"")
            val safeCategory = tx.categoryName.replace("\"", "\"\"")
            val accountName = (accountMap[tx.accountId]?.name ?: tx.accountId).replace("\"", "\"\"")
            val rateUsed = if (tx.baseCurrency.equals(baseCurrency, ignoreCase = true) && tx.exchangeRate > 0.0) {
                tx.exchangeRate
            } else {
                currencyManager.getExchangeRate(tx.currency, baseCurrency).rate
            }
            sb.appendLine(
                "\"${dateFmt.format(Date(tx.transactionDateMillis))}\"," +
                    "\"${tx.type}\"," +
                    "\"$accountName\"," +
                    "\"$safeCategory\"," +
                    "${"%.2f".format(Locale.US, tx.amount)}," +
                    "\"${tx.currency}\"," +
                    "${"%.4f".format(Locale.US, rateUsed)}," +
                    "${"%.2f".format(Locale.US, converted)}," +
                    "\"${tx.paymentMethod}\"," +
                    "\"$safeNote\""
            )
        }
        for (tr in transfers.filter { !it.deleted }) {
            val convertedToBase = currencyManager.convert(tr.amount, tr.fromCurrency, baseCurrency)
            val safeNote = (tr.note ?: "").replace("\"", "\"\"")
            val pairLabel = "${tr.fromAccountName} -> ${tr.toAccountName}".replace("\"", "\"\"")
            sb.appendLine(
                "\"${dateFmt.format(Date(tr.transferDateMillis))}\"," +
                    "\"transfer\"," +
                    "\"$pairLabel\"," +
                    "\"Internal Transfer\"," +
                    "${"%.2f".format(Locale.US, tr.amount)}," +
                    "\"${tr.fromCurrency}->${tr.toCurrency}\"," +
                    "${"%.4f".format(Locale.US, tr.exchangeRate)}," +
                    "${"%.2f".format(Locale.US, convertedToBase)}," +
                    "\"Account Transfer\"," +
                    "\"$safeNote\""
            )
        }
        return sb.toString()
    }

    fun exportTransactionsCsv(
        context: Context,
        transactions: List<TransactionEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        accounts: List<FinancialAccountEntity> = emptyList(),
        transfers: List<TransferEntity> = emptyList()
    ): Intent {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "spendflow_report_${System.currentTimeMillis()}.csv")
        file.writeText(buildCsvContent(transactions, baseCurrency, currencyManager, accounts, transfers))

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "PrasaTek SpendFlow Financial Report (CSV)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun exportTransactionsPdf(
        context: Context,
        transactions: List<TransactionEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        accounts: List<FinancialAccountEntity> = emptyList(),
        transfers: List<TransferEntity> = emptyList()
    ): Intent {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "spendflow_report_${System.currentTimeMillis()}.pdf")
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val accountMap = accounts.associateBy { it.id }

        val nonTransferTxs = transactions.filter { !it.deleted && it.transferId.isNullOrBlank() }
        val totalIncome = nonTransferTxs
            .filter { TransactionType.fromRaw(it.type) == TransactionType.INCOME }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }
        val totalExpense = nonTransferTxs
            .filter { TransactionType.fromRaw(it.type) == TransactionType.EXPENSE }
            .sumOf { LedgerCalculator.resolveTransactionInBase(it, baseCurrency, currencyManager) }

        val pdf = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            val page = pdf.startPage(pageInfo)
            val canvas = page.canvas

            val titlePaint = Paint().apply {
                textSize = 20f
                isFakeBoldText = true
                color = android.graphics.Color.parseColor("#091F1D")
            }
            val subtitlePaint = Paint().apply {
                textSize = 12f
                color = android.graphics.Color.DKGRAY
            }
            val bodyPaint = Paint().apply {
                textSize = 10f
                color = android.graphics.Color.BLACK
            }
            val headerPaint = Paint().apply {
                textSize = 11f
                isFakeBoldText = true
                color = android.graphics.Color.parseColor("#047857")
            }

            var y = 48f
            canvas.drawText("PrasaTek SpendFlow Financial Report", 40f, y, titlePaint)
            y += 22f
            canvas.drawText("Generated ${dateFmt.format(Date())} • Base Currency: $baseCurrency", 40f, y, subtitlePaint)
            y += 28f

            canvas.drawText(
                "Income: ${currencyManager.format(totalIncome, baseCurrency)}  |  " +
                    "Expenses: ${currencyManager.format(totalExpense, baseCurrency)}  |  " +
                    "Net: ${currencyManager.format(totalIncome - totalExpense, baseCurrency)}",
                40f,
                y,
                headerPaint
            )
            y += 24f

            canvas.drawText("Date", 40f, y, headerPaint)
            canvas.drawText("Account", 110f, y, headerPaint)
            canvas.drawText("Category", 210f, y, headerPaint)
            canvas.drawText("Original", 330f, y, headerPaint)
            canvas.drawText("Base ($baseCurrency)", 445f, y, headerPaint)
            y += 16f

            for (tx in nonTransferTxs.take(36)) {
                val converted = LedgerCalculator.resolveTransactionInBase(tx, baseCurrency, currencyManager)
                val accName = accountMap[tx.accountId]?.name ?: "Wallet"
                canvas.drawText(dateFmt.format(Date(tx.transactionDateMillis)), 40f, y, bodyPaint)
                canvas.drawText(accName.take(14), 110f, y, bodyPaint)
                canvas.drawText(tx.categoryName.take(16), 210f, y, bodyPaint)
                canvas.drawText(currencyManager.format(tx.amount, tx.currency).take(16), 330f, y, bodyPaint)
                canvas.drawText(currencyManager.format(converted, baseCurrency).take(16), 445f, y, bodyPaint)
                y += 16f
                if (y > 760f) break
            }

            if (transfers.isNotEmpty() && y <= 760f) {
                y += 10f
                canvas.drawText("Internal Transfers (excluded from Income/Expense totals):", 40f, y, headerPaint)
                y += 16f
                for (tr in transfers.take(6)) {
                    canvas.drawText(
                        "${dateFmt.format(Date(tr.transferDateMillis))} | ${tr.fromAccountName} -> ${tr.toAccountName} | " +
                            "${currencyManager.format(tr.amount, tr.fromCurrency)} -> ${currencyManager.format(tr.convertedAmount, tr.toCurrency)}",
                        40f,
                        y,
                        bodyPaint
                    )
                    y += 15f
                    if (y > 810f) break
                }
            }

            pdf.finishPage(page)
            FileOutputStream(file).use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "PrasaTek SpendFlow Financial Report (PDF)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
