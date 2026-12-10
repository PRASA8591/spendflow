package com.example.data.model

import androidx.compose.runtime.Immutable

@Immutable
data class CategoryItem(
    val id: String,
    val name: String,
    val type: TransactionType,
    val iconKey: String,
    val colorHex: String,
    val custom: Boolean = false
)

object DefaultCategories {
    val incomeCategories = listOf(
        CategoryItem("inc_salary", "Salary", TransactionType.INCOME, "payments", "#10B981"),
        CategoryItem("inc_business", "Business Income", TransactionType.INCOME, "storefront", "#059669"),
        CategoryItem("inc_freelance", "Freelance Income", TransactionType.INCOME, "laptop", "#14B8A6"),
        CategoryItem("inc_investment", "Investment Income", TransactionType.INCOME, "trending_up", "#F59E0B"),
        CategoryItem("inc_other", "Other Income", TransactionType.INCOME, "attach_money", "#34D399")
    )

    val expenseCategories = listOf(
        CategoryItem("exp_food", "Food", TransactionType.EXPENSE, "restaurant", "#F59E0B"),
        CategoryItem("exp_transport", "Transport", TransactionType.EXPENSE, "directions_car", "#3B82F6"),
        CategoryItem("exp_shopping", "Shopping", TransactionType.EXPENSE, "shopping_bag", "#EC4899"),
        CategoryItem("exp_housing", "Housing", TransactionType.EXPENSE, "home", "#8B5CF6"),
        CategoryItem("exp_health", "Health", TransactionType.EXPENSE, "medical_services", "#EF4444"),
        CategoryItem("exp_education", "Education", TransactionType.EXPENSE, "school", "#06B6D4"),
        CategoryItem("exp_entertainment", "Entertainment", TransactionType.EXPENSE, "movie", "#F97316"),
        CategoryItem("exp_utilities", "Utilities", TransactionType.EXPENSE, "bolt", "#EAB308"),
        CategoryItem("exp_travel", "Travel", TransactionType.EXPENSE, "flight", "#6366F1"),
        CategoryItem("exp_subscriptions", "Subscriptions", TransactionType.EXPENSE, "autorenew", "#14B8A6"),
        CategoryItem("exp_other", "Other", TransactionType.EXPENSE, "category", "#64748B")
    )

    val allDefaults = incomeCategories + expenseCategories

    val paymentMethods = listOf(
        "Card",
        "Cash",
        "Bank Transfer",
        "Digital Wallet",
        "Check"
    )
}
