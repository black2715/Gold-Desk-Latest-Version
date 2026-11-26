package com.example.model

import androidx.compose.runtime.Immutable
import com.squareup.moshi.JsonClass

object GoldDeskDefaults {
    const val DEFAULT_REMINDER_NOTICE =
        "வணக்கம்,\n\n" +
        "தங்களது நகைக் கடனுக்கான காலக்கெடு (Due Date) விரைவில் முடிவடைய உள்ளது. எனவே, காலக்கெடு முடிவடைவதற்கு முன்பாக நிலுவைத் தொகையைச் செலுத்தி அடமான நகையை மீட்டுக்கொள்ளுமாறு கேட்டுக்கொள்கிறோம்.\n\n" +
        "கடனைப் புதுப்பித்துக் கொள்ள (Renewal) விரும்பினால், வங்கிக் கிளையை அணுகுங்கள். வங்கிக்கு வரும்போது ஆதார் அட்டை மற்றும் பான் கார்டின் நகலை தவறாமல் கொண்டு வாருங்கள். நன்றி!"

    val PRESET_NOMINEE_RELATIONS = listOf(
        "Spouse",
        "Daughter",
        "Son",
        "Father",
        "Mother"
    )

    val NOMINEE_RELATIONS = PRESET_NOMINEE_RELATIONS + "Other"

    fun isPresetNomineeRelation(relation: String): Boolean {
        val trimmed = relation.trim()
        return trimmed.isNotEmpty() && PRESET_NOMINEE_RELATIONS.any { it.equals(trimmed, ignoreCase = true) }
    }
}

@Immutable
@JsonClass(generateAdapter = true)
data class CustomerLink(
    val targetId: String = "",
    val reason: String = "",
    val createdAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class Customer(
    val id: String = "",
    val userId: String = "local",
    val name: String = "",
    val mobile: String = "",
    val altMobile: String = "",
    val address: String = "",
    val aadhaar: String = "",
    val otherId: String = "",
    val account: String = "",
    val ifsc: String = "",
    val bankCustomerId: String = "",
    val nominee: String = "",
    val nomineeRelation: String = "",
    val nomineeAge: String = "",
    val photoId: String = "",
    val kycPhotoIds: List<String> = emptyList(),
    val links: List<CustomerLink> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class FeeAllocation(
    val charge: Double = 0.0,
    val a1: Double = 0.0,
    val a2: Double = 0.0,
    val helper: Double = 0.0,
    val payA1: Double = 0.0,
    val payA2: Double = 0.0
)

@Immutable
@JsonClass(generateAdapter = true)
data class RenewalHistoryEntry(
    val date: String = "",
    val previousDate: String? = null,
    val action: String = "",
    val note: String? = null
)

@Immutable
@JsonClass(generateAdapter = true)
data class Loan(
    val id: String = "",
    val userId: String = "local",
    val cid: String = "",
    val ledger: String = "",
    val loanAccountNumber: String = "",
    val loanType: String = "", // "PA", "PF", or "" for legacy records
    val bankCustomerId: String = "",
    val altMobile: String = "",
    val nominee: String = "",
    val nomineeRelation: String = "",
    val nomineeAge: String = "",
    val amount: Double = 0.0,
    val charge: Double = 0.0,
    val received: Double = 0.0,
    val isBankStaff: Boolean = false,
    val date: String = "",
    val renewal: String = "",
    val renewalStatus: String = "Active", // "Active", "Renewed", "Closed Loan", "Sent off / completed"
    val renewedFrom: String = "",
    val renewedTo: String = "",
    val imageIds: List<String> = emptyList(),
    val previousImageIds: List<String> = emptyList(),
    val notes: String = "",
    val alloc: FeeAllocation = FeeAllocation(),
    val renewalHistory: List<RenewalHistoryEntry> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class LoanPhoto(
    val id: String = "",
    val userId: String = "local",
    val loanId: String = "",
    val customerId: String = "",
    val ledger: String = "",
    val type: String = "gold", // "gold", "application", "customer_photo", "customer_kyc", "imported"
    val mimeType: String = "image/jpeg",
    val dataUrl: String = "",
    val storageProvider: String = "local", // "local", "firestore", "gdrive"
    val cloudUrl: String = "",
    val filename: String = "",
    val createdAt: String = ""
)

@Immutable
data class CustomerDeleteImpact(
    val customer: Customer,
    val linkedLoans: List<Loan>,
    val customerPhotos: List<LoanPhoto>,
    val exclusiveLoanPhotos: List<LoanPhoto>,
    val a2AccruedReduction: Double,
    val helperA1AccruedReduction: Double,
    val currentA2Paid: Double,
    val remainingA2AccruedAfterCascade: Double,
    val currentHelperA1Paid: Double,
    val remainingHelperA1AccruedAfterCascade: Double
)

@Immutable
data class LoanDeleteImpact(
    val loan: Loan,
    val customer: Customer?,
    val exclusivePhotos: List<LoanPhoto>,
    val sharedPhotoCount: Int,
    val predecessorLoan: Loan?,
    val successorLoan: Loan?,
    val a2AccruedReduction: Double,
    val helperA1AccruedReduction: Double,
    val currentA2Paid: Double,
    val remainingA2AccruedAfterDelete: Double,
    val currentHelperA1Paid: Double,
    val remainingHelperA1AccruedAfterDelete: Double
)

@Immutable
@JsonClass(generateAdapter = true)
data class Inspection(
    val id: String = "",
    val userId: String = "local",
    val date: String = "",
    val branch: String = "",
    val packets: Int = 1,
    val rate: Double = 100.0,
    val charge: Double = 0.0,
    val received: Double = 0.0,
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class ExternalInspection(
    val id: String = "",
    val userId: String = "local",
    val appraiserName: String = "",
    val managerName: String = "",
    val packets: Int = 0,
    val dates: List<String> = emptyList(),
    val notes: String = "",
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class PaymentChangeSnapshot(
    val amount: Double = 0.0,
    val date: String = "",
    val note: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class PaymentHistoryEntry(
    val at: String = "",
    val action: String = "",
    val amount: Double? = null,
    val date: String? = null,
    val from: PaymentChangeSnapshot? = null,
    val to: PaymentChangeSnapshot? = null
)

@Immutable
@JsonClass(generateAdapter = true)
data class Payment(
    val id: String = "",
    val userId: String = "local",
    val acct: String = "a2", // "a2", "hA1", "hA2"
    val date: String = "",
    val amount: Double = 0.0,
    val note: String = "",
    val status: String = "active", // "active", "reversed"
    val createdAt: String = "",
    val updatedAt: String = "",
    val history: List<PaymentHistoryEntry> = emptyList()
)

@Immutable
@JsonClass(generateAdapter = true)
data class ReceivableReceipt(
    val id: String = "",
    val amount: Double = 0.0,
    val date: String = "",
    val reference: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class Receivable(
    val id: String = "",
    val userId: String = "local",
    val sourceDate: String = "",
    val amount: Double = 0.0,
    val description: String = "",
    val paid: Double = 0.0,
    val payments: List<ReceivableReceipt> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class Holiday(
    val id: String = "",
    val userId: String = "local",
    val date: String = "",
    val name: String = "",
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class ReminderSettings(
    val gross: Boolean = false,
    val nett: Boolean = false,
    val items: Boolean = false,
    val due: Boolean = true,
    val fontScale: Float = 1f,
    val notice: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class CloudStorageSettings(
    val googleDriveEnabled: Boolean = false,
    val googleDriveAccessToken: String = "",
    val googleDriveAccountName: String = "",
    val googleDriveAccountEmail: String = "",
    val googleDriveFolderId: String = "",
    val oneDriveEnabled: Boolean = false,
    val oneDriveAccessToken: String = "",
    val dropboxEnabled: Boolean = false,
    val dropboxAccessToken: String = ""
)

sealed interface DriveAuthResult {
    data class Connected(val displayName: String, val email: String) : DriveAuthResult
    data class NeedsConsent(val pendingIntent: android.app.PendingIntent) : DriveAuthResult
    data class Error(val message: String) : DriveAuthResult
}

sealed interface SyncStatus {
    data object LocalOnly : SyncStatus
    data class Syncing(val message: String = "Syncing with cloud...") : SyncStatus
    data class Synced(val lastSyncedAt: String, val pendingCount: Int = 0) : SyncStatus
    data class Error(val message: String, val pendingCount: Int = 0) : SyncStatus
}

enum class SettingsSyncState {
    LOCAL_ONLY,
    SYNCING,
    SYNCED,
    RESTORED_FROM_CLOUD,
    PENDING_UPLOAD,
    CONFLICT_RESOLVED,
    ERROR
}

@Immutable
data class SettingsSyncInfo(
    val state: SettingsSyncState = SettingsSyncState.LOCAL_ONLY,
    val accountEmail: String = "",
    val lastSyncedAt: String = "",
    val lastSettingsUpdatedAt: String = "",
    val statusMessage: String = "Not signed in — preferences stored on this device only.",
    val conflictNote: String = ""
)

@Immutable
@JsonClass(generateAdapter = true)
data class Settings(
    val appraiser1Name: String = "Aravindhan",
    val appraiser2Name: String = "Appraiser 2",
    val helperName: String = "Vengatesan",
    val split1: Double = 37.5,
    val split2: Double = 37.5,
    val splitHelper: Double = 25.0,
    val bankMode: String = "percent", // "percent" or "fixed"
    val bankShareValue: Double = 50.0,
    val feeMode: String = "fixed", // "fixed" or "percent"
    val feeStandard: Double = 500.0,
    val feeHigh: Double = 1000.0,
    val feeThreshold: Double = 500000.0,
    val feePercent: Double = 0.2,
    val feeMin: Double = 0.0,
    val feeMax: Double = 0.0,
    val packetRate: Double = 100.0,
    val reminderDays: Int = 10,
    val rateWhatsapp: String = "",
    val rateProxy: String = "",
    val rateFetchedAt: String = "",
    val rateVia: String = "",
    val agriPercent: Double = 85.0,
    val nonAgriPercent: Double = 68.0,
    val nonAgriAbove5lPercent: Double = 65.0,
    val rate: Double = 0.0,
    val rateSavedFor: String = "",
    val rateRounding: String = "nearest", // "nearest", "up", "down", "truncate"
    val branchName: String = "CUDDALORE",
    val branchCode: String = "010400",
    val reminder: ReminderSettings = ReminderSettings(),
    val cloudStorage: CloudStorageSettings = CloudStorageSettings(),
    val userId: String = "local",
    val updatedAt: String = ""
)

@Immutable
data class GoldRateResult(
    val ok: Boolean,
    val rate: Double,
    val rate24: Double,
    val agriPercent: Double = 85.0,
    val nonAgriPercent: Double = 68.0,
    val nonAgriAbove5lPercent: Double = 65.0,
    val sourceUrl: String = "",
    val fetchedAt: String = "",
    val error: String? = null,
    val isFallbackLastKnown: Boolean = false
)

@Immutable
data class BackupValidationResult(
    val ok: Boolean,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val customerCount: Int = 0,
    val loanCount: Int = 0,
    val inspectionCount: Int = 0,
    val externalInspectionCount: Int = 0,
    val paymentCount: Int = 0,
    val receivableCount: Int = 0,
    val holidayCount: Int = 0,
    val photoCount: Int = 0,
    val customers: List<Customer> = emptyList(),
    val loans: List<Loan> = emptyList(),
    val inspections: List<Inspection> = emptyList(),
    val externalInspections: List<ExternalInspection> = emptyList(),
    val payments: List<Payment> = emptyList(),
    val receivables: List<Receivable> = emptyList(),
    val holidays: List<Holiday> = emptyList(),
    val photos: List<LoanPhoto> = emptyList(),
    val settings: Settings = Settings(),
    val images: Map<String, String> = emptyMap()
)
