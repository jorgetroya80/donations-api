package com.example.donations.expense

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.math.BigDecimal
import java.time.LocalDate

data class ExpenseCategoryTotal(val category: ExpenseCategory, val total: BigDecimal)

interface ExpenseRepository : JpaRepository<Expense, Long> {

    fun findByExpenseDateBetween(
        from: LocalDate,
        to: LocalDate,
        pageable: Pageable,
    ): Page<Expense>

    @Query(
        "SELECT new com.example.donations.expense.ExpenseCategoryTotal(e.category, SUM(e.amount)) " +
            "FROM Expense e WHERE e.expenseDate BETWEEN :from AND :to GROUP BY e.category"
    )
    fun sumByCategoryAndDateBetween(from: LocalDate, to: LocalDate): List<ExpenseCategoryTotal>

    @Query(
        "SELECT SUM(e.amount) FROM Expense e " +
            "WHERE e.expenseDate BETWEEN :from AND :to"
    )
    fun sumAmountByDateBetween(from: LocalDate, to: LocalDate): BigDecimal?
}
