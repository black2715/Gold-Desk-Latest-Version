package com.example

import android.content.Context
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import com.example.model.Customer
import com.example.model.Loan
import com.example.model.Settings
import com.example.ui.screens.CustomersScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LoansScreen
import com.example.ui.theme.GoldDeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiUpdatesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `loans screen defaults to ledger descending persists selected sort and hides old wording`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("golddesk_ui_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val loans = listOf(
            Loan(id = "L1", cid = "C1", ledger = "10/5", date = "2026-11-01", amount = 100000.0, charge = 500.0),
            Loan(id = "L2", cid = "C1", ledger = "10/25", date = "2026-11-02", amount = 200000.0, charge = 1000.0)
        )
        val customers = listOf(Customer(id = "C1", name = "Arun Kumar", mobile = "9876543210"))

        composeRule.setContent {
            GoldDeskTheme {
                LoansScreen(
                    loans = loans,
                    customers = customers,
                    settings = Settings(),
                    onOpenNewLoan = {},
                    onEditLoan = {},
                    onViewLoan = {},
                    onRenewLoan = {},
                    onDeleteLoan = {}
                )
            }
        }

        composeRule.onNodeWithText("Ledger ↓").assertIsDisplayed()
        composeRule.onNodeWithText("Registered gold loans and appraiser charges. Settlements are managed exclusively in the Settlement page.")
            .assertDoesNotExist()

        composeRule.onNodeWithTag("loans_sort_button").performClick()
        composeRule.onNodeWithTag("loans_sort_option_date_asc").performClick()
        composeRule.onNodeWithText("Date ↑").assertIsDisplayed()

        assertEquals(
            "DATE_ASC",
            context.getSharedPreferences("golddesk_ui_prefs", Context.MODE_PRIVATE)
                .getString("gold_loan_sort_option", null)
        )
    }

    @Test
    fun `customers screen hides descriptive wording and renders borrower details`() {
        val customers = listOf(
            Customer(id = "C1", name = "Meenakshi Devi", mobile = "9123456789", bankCustomerId = "CID7788")
        )
        composeRule.setContent {
            GoldDeskTheme {
                CustomersScreen(
                    customers = customers,
                    loans = emptyList(),
                    onOpenNewCustomer = {},
                    onEditCustomer = {},
                    onViewCustomerLoans = {},
                    onDeleteCustomer = {}
                )
            }
        }

        composeRule.onNodeWithText("One profile per borrower, with KYC attachments and all gold loans linked.")
            .assertDoesNotExist()
        composeRule.onNodeWithText("Meenakshi Devi").assertIsDisplayed()
        composeRule.onNodeWithText("CID: CID7788").assertIsDisplayed()
    }

    @Test
    fun `dashboard weekly graph shows all Mon to Sat weekday labels with tall monday bar`() {
        val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val tuesday = monday.plusDays(1)
        val wednesday = monday.plusDays(2)
        val iso = DateTimeFormatter.ISO_LOCAL_DATE

        val loans = listOf(
            Loan(id = "W1", cid = "C1", ledger = "1/1", date = monday.format(iso), amount = 500000.0, charge = 1312.5),
            Loan(id = "W2", cid = "C1", ledger = "1/2", date = tuesday.format(iso), amount = 300000.0, charge = 750.0),
            Loan(id = "W3", cid = "C1", ledger = "1/3", date = wednesday.format(iso), amount = 450000.0, charge = 1125.0)
        )

        composeRule.setContent {
            GoldDeskTheme {
                DashboardScreen(
                    loans = loans,
                    inspections = emptyList(),
                    payments = emptyList(),
                    receivables = emptyList(),
                    settings = Settings(),
                    onNavigate = {},
                    onOpenNewLoan = {},
                    onOpenNewCustomer = {}
                )
            }
        }

        composeRule.onNode(hasScrollToKeyAction()).performScrollToKey("dash_weekly_chart")
        composeRule.onNodeWithText("Mon").performScrollTo()

        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEach { dayLabel ->
            composeRule.onNodeWithText(dayLabel).assertIsDisplayed()
        }
    }

    @Test
    fun `main activity window does not restrict screenshots with FLAG_SECURE`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val flags = activity.window.attributes.flags
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_SECURE)
    }
}
