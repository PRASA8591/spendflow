package com.example.data.remote

import com.example.data.currency.CurrencyManager
import com.example.data.local.BudgetEntity
import com.example.data.local.CategoryEntity
import com.example.data.local.DebtEntity
import com.example.data.local.DebtPaymentEntity
import com.example.data.local.FinanceProfileEntity
import com.example.data.local.FinancialAccountEntity
import com.example.data.local.NetWorthItemEntity
import com.example.data.local.RecurringTransactionEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.SubscriptionEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.TransferEntity
import com.example.data.model.DEFAULT_ACCOUNT_ID
import com.example.data.model.DEFAULT_PROFILE_ID
import com.example.data.model.LedgerCalculator
import com.example.data.model.SupportedCurrency
import com.example.data.model.TransactionType
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class ExportFilterCriteria(
    val startDateMillis: Long? = null,
    val endDateMillis: Long? = null,
    val accountId: String? = null,
    val typeFilter: String? = null // null = all, "expense", "income", "transfer"
)

data class ParsedCsvRow(
    val rowNumber: Int,
    val dateMillis: Long,
    val type: TransactionType,
    val categoryName: String,
    val amount: Double,
    val currency: String,
    val note: String?,
    val paymentMethod: String,
    val isDuplicate: Boolean,
    val error: String? = null
)

data class FullBackupPayload(
    val schemaVersion: Int,
    val exportedAtMillis: Long,
    val baseCurrency: String,
    val profiles: JSONArray,
    val accounts: JSONArray,
    val transactions: JSONArray,
    val transfers: JSONArray,
    val budgets: JSONArray,
    val goals: JSONArray,
    val categories: JSONArray,
    val recurring: JSONArray,
    val subscriptions: JSONArray,
    val debts: JSONArray,
    val debtPayments: JSONArray,
    val netWorthItems: JSONArray
)

object CsvImportExportManager {

    private val CSV_DATE_FORMATS = listOf(
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US),
        SimpleDateFormat("yyyy-MM-dd", Locale.US),
        SimpleDateFormat("MM/dd/yyyy", Locale.US),
        SimpleDateFormat("dd/MM/yyyy", Locale.US),
        SimpleDateFormat("dd-MM-yyyy", Locale.US)
    ).onEach { it.isLenient = false }

    fun filterTransactions(
        transactions: List<TransactionEntity>,
        criteria: ExportFilterCriteria
    ): List<TransactionEntity> {
        return transactions.filter { tx ->
            if (tx.deleted || !tx.transferId.isNullOrBlank()) return@filter false
            if (criteria.startDateMillis != null && tx.transactionDateMillis < criteria.startDateMillis) return@filter false
            if (criteria.endDateMillis != null && tx.transactionDateMillis > criteria.endDateMillis) return@filter false
            if (!criteria.accountId.isNullOrBlank() && tx.accountId != criteria.accountId) return@filter false
            if (!criteria.typeFilter.isNullOrBlank() &&
                !criteria.typeFilter.equals("all", true) &&
                !tx.type.equals(criteria.typeFilter, true)
            ) return@filter false
            true
        }
    }

    fun filterTransfers(
        transfers: List<TransferEntity>,
        criteria: ExportFilterCriteria
    ): List<TransferEntity> {
        if (!criteria.typeFilter.isNullOrBlank() &&
            !criteria.typeFilter.equals("all", true) &&
            !criteria.typeFilter.equals("transfer", true)
        ) {
            return emptyList()
        }
        return transfers.filter { tr ->
            if (tr.deleted) return@filter false
            if (criteria.startDateMillis != null && tr.transferDateMillis < criteria.startDateMillis) return@filter false
            if (criteria.endDateMillis != null && tr.transferDateMillis > criteria.endDateMillis) return@filter false
            if (!criteria.accountId.isNullOrBlank() &&
                tr.fromAccountId != criteria.accountId &&
                tr.toAccountId != criteria.accountId
            ) return@filter false
            true
        }
    }

    fun buildFilteredCsv(
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        accounts: List<FinancialAccountEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        criteria: ExportFilterCriteria = ExportFilterCriteria()
    ): String {
        return ReportExporter.buildCsvContent(
            transactions = filterTransactions(transactions, criteria),
            baseCurrency = baseCurrency,
            currencyManager = currencyManager,
            accounts = accounts,
            transfers = filterTransfers(transfers, criteria)
        )
    }

    /**
     * Generates an Excel-compatible SpreadsheetML (.xls) XML workbook for reliable
     * opening in Microsoft Excel, Google Sheets, and LibreOffice Calc without heavy POI dependencies.
     */
    fun buildExcelSpreadsheetMl(
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        accounts: List<FinancialAccountEntity>,
        baseCurrency: String,
        currencyManager: CurrencyManager,
        criteria: ExportFilterCriteria = ExportFilterCriteria()
    ): String {
        val filteredTxs = filterTransactions(transactions, criteria)
        val filteredTransfers = filterTransfers(transfers, criteria)
        val accountMap = accounts.associateBy { it.id }
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        fun esc(s: String): String = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        fun textCell(v: String): String = "<Cell><Data ss:Type=\"String\">${esc(v)}</Data></Cell>"
        fun numCell(v: Double): String = "<Cell><Data ss:Type=\"Number\">${"%.2f".format(Locale.US, v)}</Data></Cell>"

        val rows = StringBuilder()
        rows.appendLine(
            "<Row>" +
                textCell("Date") +
                textCell("Type") +
                textCell("Account") +
                textCell("Category") +
                textCell("Amount") +
                textCell("Currency") +
                textCell("Converted ($baseCurrency)") +
                textCell("PaymentMethod") +
                textCell("Note") +
                "</Row>"
        )

        for (tx in filteredTxs) {
            val converted = LedgerCalculator.resolveTransactionInBase(tx, baseCurrency, currencyManager)
            val accName = accountMap[tx.accountId]?.name ?: tx.accountId
            rows.appendLine(
                "<Row>" +
                    textCell(dateFmt.format(Date(tx.transactionDateMillis))) +
                    textCell(tx.type) +
                    textCell(accName) +
                    textCell(tx.categoryName) +
                    numCell(tx.amount) +
                    textCell(tx.currency) +
                    numCell(converted) +
                    textCell(tx.paymentMethod) +
                    textCell(tx.note.orEmpty()) +
                    "</Row>"
            )
        }

        for (tr in filteredTransfers) {
            val converted = currencyManager.convert(tr.amount, tr.fromCurrency, baseCurrency)
            rows.appendLine(
                "<Row>" +
                    textCell(dateFmt.format(Date(tr.transferDateMillis))) +
                    textCell("transfer") +
                    textCell("${tr.fromAccountName} -> ${tr.toAccountName}") +
                    textCell("Internal Transfer") +
                    numCell(tr.amount) +
                    textCell("${tr.fromCurrency}->${tr.toCurrency}") +
                    numCell(converted) +
                    textCell("Account Transfer") +
                    textCell(tr.note.orEmpty()) +
                    "</Row>"
            )
        }

        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <?mso-application progid="Excel.Sheet"?>
            <Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
                      xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
              <Worksheet ss:Name="PrasaTek SpendFlow Ledger">
                <Table>
                  $rows
                </Table>
              </Worksheet>
            </Workbook>
        """.trimIndent()
    }

    fun parseCsvForImport(
        csvContent: String,
        existingTransactions: List<TransactionEntity>,
        fallbackCurrency: String = "LKR"
    ): List<ParsedCsvRow> {
        val lines = csvContent.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()

        val firstCols = splitCsvLine(lines.first()).map { it.lowercase(Locale.US).trim() }
        val hasHeader = firstCols.any {
            it.contains("date") || it.contains("amount") || it.contains("category") || it.contains("type")
        }
        val startIndex = if (hasHeader) 1 else 0
        val dateIdx = firstCols.indexOfFirst { it.contains("date") }.takeIf { it >= 0 && hasHeader } ?: 0
        val typeIdx = firstCols.indexOfFirst { it == "type" }.takeIf { it >= 0 && hasHeader } ?: 1
        val categoryIdx = firstCols.indexOfFirst { it.contains("category") }.takeIf { it >= 0 && hasHeader } ?: 3
        val amountIdx = firstCols.indexOfFirst { it.startsWith("amount") }.takeIf { it >= 0 && hasHeader } ?: 4
        val currencyIdx = firstCols.indexOfFirst { it == "currency" }.takeIf { it >= 0 && hasHeader } ?: 5
        val paymentIdx = firstCols.indexOfFirst { it.contains("payment") }.takeIf { it >= 0 && hasHeader } ?: 8
        val noteIdx = firstCols.indexOfFirst { it.contains("note") || it.contains("description") }
            .takeIf { it >= 0 && hasHeader } ?: 9

        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val activeExisting = existingTransactions.filter { !it.deleted && it.transferId.isNullOrBlank() }

        val parsedRows = mutableListOf<ParsedCsvRow>()
        for (i in startIndex until lines.size) {
            val cols = splitCsvLine(lines[i])
            if (cols.isEmpty()) continue
            val rawType = cols.getOrNull(typeIdx).orEmpty().trim()
            if (rawType.equals("transfer", ignoreCase = true)) {
                continue
            }

            val rawDate = cols.getOrNull(dateIdx).orEmpty().trim()
            val dateMillis = parseCsvDate(rawDate) ?: System.currentTimeMillis()
            val amount = cols.getOrNull(amountIdx)
                ?.replace(Regex("[^0-9.-]"), "")
                ?.toDoubleOrNull()
            if (amount == null || amount == 0.0) {
                parsedRows.add(
                    ParsedCsvRow(
                        rowNumber = i + 1,
                        dateMillis = dateMillis,
                        type = TransactionType.EXPENSE,
                        categoryName = cols.getOrNull(categoryIdx).orEmpty().ifBlank { "Other" },
                        amount = 0.0,
                        currency = fallbackCurrency,
                        note = cols.getOrNull(noteIdx),
                        paymentMethod = "Bank Transfer",
                        isDuplicate = false,
                        error = "Invalid amount"
                    )
                )
                continue
            }

            val txType = when {
                rawType.equals("income", true) || rawType.equals("credit", true) -> TransactionType.INCOME
                rawType.equals("expense", true) || rawType.equals("debit", true) -> TransactionType.EXPENSE
                amount < 0 -> TransactionType.EXPENSE
                else -> TransactionType.EXPENSE
            }
            val cleanAmount = abs(amount)
            val category = cols.getOrNull(categoryIdx)?.trim().orEmpty().ifBlank {
                if (txType == TransactionType.INCOME) "Other Income" else "Other"
            }
            val rawCurrency = cols.getOrNull(currencyIdx)?.trim().orEmpty()
            val currency = if (SupportedCurrency.isSupported(rawCurrency)) {
                rawCurrency.uppercase(Locale.US)
            } else {
                SupportedCurrency.fromCode(fallbackCurrency).code
            }
            val payment = cols.getOrNull(paymentIdx)?.trim().orEmpty().ifBlank { "Bank Transfer" }
            val note = cols.getOrNull(noteIdx)?.trim()?.takeIf { it.isNotBlank() }

            val dayKey = dayFmt.format(Date(dateMillis))
            val isDup = activeExisting.any { ex ->
                ex.type.equals(txType.value, true) &&
                    ex.currency.equals(currency, true) &&
                    abs(ex.amount - cleanAmount) < 0.01 &&
                    dayFmt.format(Date(ex.transactionDateMillis)) == dayKey
            }

            parsedRows.add(
                ParsedCsvRow(
                    rowNumber = i + 1,
                    dateMillis = dateMillis,
                    type = txType,
                    categoryName = category,
                    amount = cleanAmount,
                    currency = currency,
                    note = note,
                    paymentMethod = payment,
                    isDuplicate = isDup
                )
            )
        }
        return parsedRows
    }

    fun splitCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var idx = 0
        while (idx < line.length) {
            val ch = line[idx]
            when {
                ch == '"' -> {
                    if (inQuotes && idx + 1 < line.length && line[idx + 1] == '"') {
                        current.append('"')
                        idx++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
            idx++
        }
        result.add(current.toString())
        return result
    }

    private fun parseCsvDate(raw: String): Long? {
        if (raw.isBlank()) return null
        for (fmt in CSV_DATE_FORMATS) {
            val parsed = runCatching { fmt.parse(raw) }.getOrNull()
            if (parsed != null && parsed.time > 946684800000L) return parsed.time
        }
        return null
    }

    fun buildFullJsonBackup(
        baseCurrency: String,
        profiles: List<FinanceProfileEntity>,
        accounts: List<FinancialAccountEntity>,
        transactions: List<TransactionEntity>,
        transfers: List<TransferEntity>,
        budgets: List<BudgetEntity>,
        goals: List<SavingsGoalEntity>,
        categories: List<CategoryEntity>,
        recurring: List<RecurringTransactionEntity>,
        subscriptions: List<SubscriptionEntity>,
        debts: List<DebtEntity>,
        debtPayments: List<DebtPaymentEntity>,
        netWorthItems: List<NetWorthItemEntity>
    ): String {
        val root = JSONObject().apply {
            put("app", "PrasaTek SpendFlow")
            put("schemaVersion", 4)
            put("exportedAtMillis", System.currentTimeMillis())
            put("baseCurrency", baseCurrency)

            put("profiles", JSONArray().apply {
                profiles.filter { !it.deleted }.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("profileType", p.profileType)
                        put("defaultCurrency", p.defaultCurrency)
                        put("colorHex", p.colorHex)
                        put("clientUpdatedAtMillis", p.clientUpdatedAtMillis)
                    })
                }
            })

            put("accounts", JSONArray().apply {
                accounts.filter { !it.deleted }.forEach { a ->
                    put(JSONObject().apply {
                        put("id", a.id)
                        put("profileId", a.profileId)
                        put("name", a.name)
                        put("type", a.type)
                        put("initialBalance", a.initialBalance)
                        put("currency", a.currency)
                        put("iconKey", a.iconKey)
                        put("colorHex", a.colorHex)
                        put("institutionName", a.institutionName ?: "")
                        put("description", a.description ?: "")
                        put("lowBalanceThreshold", a.lowBalanceThreshold ?: JSONObject.NULL)
                        put("archived", a.archived)
                        put("clientUpdatedAtMillis", a.clientUpdatedAtMillis)
                    })
                }
            })

            put("transactions", JSONArray().apply {
                transactions.filter { !it.deleted && it.transferId.isNullOrBlank() }.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id)
                        put("profileId", t.profileId)
                        put("type", t.type)
                        put("amount", t.amount)
                        put("currency", t.currency)
                        put("categoryId", t.categoryId)
                        put("categoryName", t.categoryName)
                        put("note", t.note ?: "")
                        put("paymentMethod", t.paymentMethod)
                        put("transactionDateMillis", t.transactionDateMillis)
                        put("accountId", t.accountId)
                        put("clientUpdatedAtMillis", t.clientUpdatedAtMillis)
                    })
                }
            })

            put("transfers", JSONArray().apply {
                transfers.filter { !it.deleted }.forEach { tr ->
                    put(JSONObject().apply {
                        put("id", tr.id)
                        put("profileId", tr.profileId)
                        put("fromAccountId", tr.fromAccountId)
                        put("toAccountId", tr.toAccountId)
                        put("fromAccountName", tr.fromAccountName)
                        put("toAccountName", tr.toAccountName)
                        put("amount", tr.amount)
                        put("fromCurrency", tr.fromCurrency)
                        put("toCurrency", tr.toCurrency)
                        put("exchangeRate", tr.exchangeRate)
                        put("convertedAmount", tr.convertedAmount)
                        put("note", tr.note ?: "")
                        put("transferDateMillis", tr.transferDateMillis)
                        put("clientUpdatedAtMillis", tr.clientUpdatedAtMillis)
                    })
                }
            })

            put("budgets", JSONArray().apply {
                budgets.filter { !it.deleted }.forEach { b ->
                    put(JSONObject().apply {
                        put("id", b.id)
                        put("profileId", b.profileId)
                        put("name", b.name)
                        put("categoryId", b.categoryId)
                        put("categoryName", b.categoryName)
                        put("amount", b.amount)
                        put("currency", b.currency)
                        put("period", b.period)
                        put("alertThresholdPercent", b.alertThresholdPercent)
                        put("startDateMillis", b.startDateMillis)
                        put("endDateMillis", b.endDateMillis)
                    })
                }
            })

            put("goals", JSONArray().apply {
                goals.filter { !it.deleted }.forEach { g ->
                    put(JSONObject().apply {
                        put("id", g.id)
                        put("profileId", g.profileId)
                        put("name", g.name)
                        put("targetAmount", g.targetAmount)
                        put("currentAmount", g.currentAmount)
                        put("currency", g.currency)
                        put("deadlineMillis", g.deadlineMillis)
                    })
                }
            })

            put("categories", JSONArray().apply {
                categories.filter { !it.deleted && it.custom }.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("name", c.name)
                        put("type", c.type)
                        put("iconKey", c.iconKey)
                        put("colorHex", c.colorHex)
                    })
                }
            })

            put("recurring", JSONArray().apply {
                recurring.filter { !it.deleted }.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("profileId", r.profileId)
                        put("type", r.type)
                        put("amount", r.amount)
                        put("currency", r.currency)
                        put("categoryId", r.categoryId)
                        put("categoryName", r.categoryName)
                        put("accountId", r.accountId)
                        put("note", r.note ?: "")
                        put("frequency", r.frequency)
                        put("intervalDays", r.intervalDays)
                        put("nextDueDateMillis", r.nextDueDateMillis)
                        put("active", r.active)
                    })
                }
            })

            put("subscriptions", JSONArray().apply {
                subscriptions.filter { !it.deleted }.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("profileId", s.profileId)
                        put("name", s.name)
                        put("provider", s.provider ?: "")
                        put("amount", s.amount)
                        put("currency", s.currency)
                        put("accountId", s.accountId)
                        put("categoryId", s.categoryId)
                        put("categoryName", s.categoryName)
                        put("billingFrequency", s.billingFrequency)
                        put("intervalDays", s.intervalDays)
                        put("nextRenewalMillis", s.nextRenewalMillis)
                        put("reminderDaysBefore", s.reminderDaysBefore)
                        put("status", s.status)
                        put("autoLogTransaction", s.autoLogTransaction)
                        put("note", s.note ?: "")
                    })
                }
            })

            put("debts", JSONArray().apply {
                debts.filter { !it.deleted }.forEach { d ->
                    put(JSONObject().apply {
                        put("id", d.id)
                        put("profileId", d.profileId)
                        put("personName", d.personName)
                        put("direction", d.direction)
                        put("principalAmount", d.principalAmount)
                        put("paidAmount", d.paidAmount)
                        put("currency", d.currency)
                        put("accountId", d.accountId ?: "")
                        put("createdDateMillis", d.createdDateMillis)
                        put("dueDateMillis", d.dueDateMillis)
                        put("status", d.status)
                        put("note", d.note ?: "")
                    })
                }
            })

            put("debtPayments", JSONArray().apply {
                debtPayments.filter { !it.deleted }.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("profileId", p.profileId)
                        put("debtId", p.debtId)
                        put("amount", p.amount)
                        put("currency", p.currency)
                        put("paymentDateMillis", p.paymentDateMillis)
                        put("accountId", p.accountId ?: "")
                        put("note", p.note ?: "")
                    })
                }
            })

            put("netWorthItems", JSONArray().apply {
                netWorthItems.filter { !it.deleted }.forEach { n ->
                    put(JSONObject().apply {
                        put("id", n.id)
                        put("profileId", n.profileId)
                        put("name", n.name)
                        put("itemType", n.itemType)
                        put("category", n.category)
                        put("amount", n.amount)
                        put("currency", n.currency)
                        put("note", n.note ?: "")
                    })
                }
            })
        }
        return root.toString(2)
    }

    fun parseAndValidateJsonBackup(rawJson: String): Result<FullBackupPayload> = runCatching {
        val obj = JSONObject(rawJson)
        val appTag = obj.optString("app")
        require(appTag == "PrasaTek SpendFlow" || appTag == "SpendWise") {
            "Not a valid PrasaTek SpendFlow JSON backup file."
        }
        val schemaVersion = obj.optInt("schemaVersion", 0)
        require(schemaVersion in 1..10) { "Unsupported PrasaTek SpendFlow backup version: $schemaVersion" }
        FullBackupPayload(
            schemaVersion = schemaVersion,
            exportedAtMillis = obj.optLong("exportedAtMillis", System.currentTimeMillis()),
            baseCurrency = SupportedCurrency.fromCode(obj.optString("baseCurrency", "LKR")).code,
            profiles = obj.optJSONArray("profiles") ?: JSONArray(),
            accounts = obj.optJSONArray("accounts") ?: JSONArray(),
            transactions = obj.optJSONArray("transactions") ?: JSONArray(),
            transfers = obj.optJSONArray("transfers") ?: JSONArray(),
            budgets = obj.optJSONArray("budgets") ?: JSONArray(),
            goals = obj.optJSONArray("goals") ?: JSONArray(),
            categories = obj.optJSONArray("categories") ?: JSONArray(),
            recurring = obj.optJSONArray("recurring") ?: JSONArray(),
            subscriptions = obj.optJSONArray("subscriptions") ?: JSONArray(),
            debts = obj.optJSONArray("debts") ?: JSONArray(),
            debtPayments = obj.optJSONArray("debtPayments") ?: JSONArray(),
            netWorthItems = obj.optJSONArray("netWorthItems") ?: JSONArray()
        )
    }
}
