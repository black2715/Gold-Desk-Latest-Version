package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.ExternalInspection
import com.example.model.Inspection
import com.example.model.Settings
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.components.SearchInput
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
private data class InspectionRowModel(
    val inspection: Inspection,
    val branchLabel: String,
    val dateText: String,
    val packetsRateText: String,
    val netText: String,
    val chargeText: String,
    val bankShareText: String,
    val statusLabel: String,
    val statusBg: Color,
    val statusBorder: Color,
    val statusFg: Color,
    val isReceived: Boolean,
    val pendingDue: Double,
    val dueOrReceivedText: String?
)

@Immutable
private data class ExternalInspectionRowModel(
    val ext: ExternalInspection,
    val appraiserLabel: String,
    val managerText: String?,
    val packetsBadgeText: String,
    val formattedDates: List<String>
)

@Immutable
private data class InspectionUiState(
    val inspectionRows: List<InspectionRowModel> = emptyList(),
    val externalRows: List<ExternalInspectionRowModel> = emptyList(),
    val totalPackets: Int = 0,
    val totalChargesText: String = BusinessLogic.formatInr(0.0),
    val totalExtPackets: Int = 0
)

private val InspectionCardShape = RoundedCornerShape(14.dp)
private val InspectionKpiShape = RoundedCornerShape(12.dp)
private val InspectionBadgeShape = RoundedCornerShape(8.dp)
private val InspectionChipShape = RoundedCornerShape(6.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InspectionScreen(
    inspections: List<Inspection>,
    settings: Settings,
    onOpenNewInspection: () -> Unit,
    onEditInspection: (Inspection) -> Unit,
    onDeleteInspection: (String) -> Unit,
    onToggleInspectionStatus: (Inspection) -> Unit = {},
    externalInspections: List<ExternalInspection> = emptyList(),
    onOpenNewExternalInspection: () -> Unit = {},
    onEditExternalInspection: (ExternalInspection) -> Unit = {},
    onDeleteExternalInspection: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeSubTab by rememberSaveable { mutableStateOf("packet") } // "packet" or "external"
    var searchQuery by remember { mutableStateOf("") }
    var inspectionToDelete by remember { mutableStateOf<Inspection?>(null) }
    var externalToDelete by remember { mutableStateOf<ExternalInspection?>(null) }
    val packetListState = rememberLazyListState()
    val externalListState = rememberLazyListState()

    val uiState by produceState(
        initialValue = InspectionUiState(),
        inspections,
        externalInspections,
        settings,
        searchQuery
    ) {
        value = withContext(Dispatchers.Default) {
            val q = searchQuery.trim().lowercase()
            val filteredInsp = (if (q.isBlank()) inspections else {
                inspections.filter {
                    it.branch.lowercase().contains(q) || it.date.contains(q)
                }
            }).sortedByDescending { it.date }

            val filteredExt = (if (q.isBlank()) externalInspections else {
                externalInspections.filter { ext ->
                    listOf(ext.appraiserName, ext.managerName, ext.notes, ext.packets.toString())
                        .any { it.lowercase().contains(q) } ||
                        ext.dates.any { it.contains(q) || BusinessLogic.formatDateDisplay(it).lowercase().contains(q) }
                }
            }).sortedByDescending { ext -> ext.dates.maxOrNull() ?: ext.updatedAt }

            val inspRows = filteredInsp.map { inspection ->
                val net = BusinessLogic.calculateInspectionNet(inspection, settings)
                val bankShare = BusinessLogic.calculateBankShare(inspection, settings)
                val pendingDue = BusinessLogic.getPendingDue(inspection.charge, inspection.received)
                val isReceived = pendingDue <= 0.0 && inspection.charge > 0.0
                val isPartial = pendingDue > 0.0 && inspection.received > 0.0
                InspectionRowModel(
                    inspection = inspection,
                    branchLabel = inspection.branch.ifEmpty { "Branch Inspection" },
                    dateText = BusinessLogic.formatDateDisplay(inspection.date),
                    packetsRateText = "${inspection.packets} packets @ ${BusinessLogic.formatInr(inspection.rate)}",
                    netText = BusinessLogic.formatInr(net),
                    chargeText = "Total Charge: ${BusinessLogic.formatInr(inspection.charge)}",
                    bankShareText = "Bank Share: ${BusinessLogic.formatInr(bankShare)}",
                    statusLabel = when {
                        isReceived -> "Received"
                        isPartial -> "Partial"
                        else -> "Receivable"
                    },
                    statusBg = when {
                        isReceived -> Emerald50
                        isPartial -> Amber50
                        else -> Rose50
                    },
                    statusBorder = when {
                        isReceived -> Emerald500.copy(alpha = 0.35f)
                        isPartial -> Gold400.copy(alpha = 0.5f)
                        else -> Rose500.copy(alpha = 0.35f)
                    },
                    statusFg = when {
                        isReceived -> Emerald600
                        isPartial -> Gold700
                        else -> Rose600
                    },
                    isReceived = isReceived,
                    pendingDue = pendingDue,
                    dueOrReceivedText = when {
                        pendingDue > 0 -> "Receivable (Pending): ${BusinessLogic.formatInr(pendingDue)}"
                        inspection.charge > 0.0 -> "Received: ${BusinessLogic.formatInr(inspection.received)}"
                        else -> null
                    }
                )
            }

            val extRows = filteredExt.map { ext ->
                ExternalInspectionRowModel(
                    ext = ext,
                    appraiserLabel = ext.appraiserName.ifBlank { "External Appraiser" },
                    managerText = ext.managerName.takeIf { it.isNotBlank() }?.let { "Accompanying Manager: $it" },
                    packetsBadgeText = "${ext.packets} pkts",
                    formattedDates = ext.dates.map { BusinessLogic.formatDateDisplay(it) }
                )
            }

            InspectionUiState(
                inspectionRows = inspRows,
                externalRows = extRows,
                totalPackets = filteredInsp.sumOf { it.packets },
                totalChargesText = BusinessLogic.formatInr(filteredInsp.sumOf { it.charge }),
                totalExtPackets = filteredExt.sumOf { it.packets }
            )
        }
    }

    val packetRateLabel = remember(settings.packetRate) { "${BusinessLogic.formatInr(settings.packetRate)}/packet" }

    if (inspectionToDelete != null) {
        GoldDeskAlertDialog(
            onDismissRequest = { inspectionToDelete = null },
            title = { Text("Delete Inspection") },
            text = {
                Text(
                    "Delete inspection record for branch \"${inspectionToDelete?.branch}\" on ${BusinessLogic.formatDateDisplay(inspectionToDelete?.date ?: "")}?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        inspectionToDelete?.id?.let { onDeleteInspection(it) }
                        inspectionToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Rose600)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { inspectionToDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (externalToDelete != null) {
        GoldDeskAlertDialog(
            onDismissRequest = { externalToDelete = null },
            title = { Text("Delete External Inspection") },
            text = {
                Text(
                    "Delete external bank inspection log for appraiser \"${externalToDelete?.appraiserName}\"?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        externalToDelete?.id?.let { onDeleteExternalInspection(it) }
                        externalToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Rose600)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { externalToDelete = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("BRANCH AUDITS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Teal600, letterSpacing = 1.sp)
                Text(
                    if (activeSubTab == "packet") "Gold Packet Inspections" else "External Bank Inspections",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Navy800
                )
                Text(
                    if (activeSubTab == "packet") {
                        "Audit logs for gold packet branch inspections. Appraiser charge computed per packet rate."
                    } else {
                        "Reference logs for inspections performed by other bank appraisers (no financial impact)."
                    },
                    fontSize = 10.sp,
                    color = MutedText
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = {
                    if (activeSubTab == "packet") onOpenNewInspection() else onOpenNewExternalInspection()
                },
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag(if (activeSubTab == "packet") "add_inspection_button" else "add_external_inspection_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (activeSubTab == "packet") "Add Inspection" else "Add External", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = activeSubTab == "packet",
                onClick = { activeSubTab = "packet" },
                label = { Text("Paid Packet Inspections (${inspections.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Navy900, selectedLabelColor = Color.White),
                modifier = Modifier.weight(1f).testTag("inspection_subtab_packet")
            )
            FilterChip(
                selected = activeSubTab == "external",
                onClick = { activeSubTab = "external" },
                label = { Text("External Appraisers (${externalInspections.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Teal600, selectedLabelColor = Color.White),
                modifier = Modifier.weight(1f).testTag("inspection_subtab_external")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (activeSubTab == "packet") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InspectionKpiCard("Total Packets Inspected", "${uiState.totalPackets}", Navy800, Modifier.weight(1f))
                InspectionKpiCard("Total Inspection Charges", uiState.totalChargesText, Emerald600, Modifier.weight(1f))
                InspectionKpiCard("Inspection Rate", packetRateLabel, Teal600, Modifier.weight(1f))
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InspectionKpiCard("External Visits", "${uiState.externalRows.size}", Navy800, Modifier.weight(1f))
                InspectionKpiCard("Total Packets Evaluated", "${uiState.totalExtPackets}", Teal600, Modifier.weight(1f))
                InspectionKpiCard("Financial Impact", "None (Log Only)", Slate500, Modifier.weight(1f))
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        SearchInput(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = if (activeSubTab == "packet") {
                "Search branch name, date..."
            } else {
                "Search external appraiser, manager, date, notes..."
            }
        )

        Spacer(modifier = Modifier.height(10.dp))

        if (activeSubTab == "packet") {
            if (uiState.inspectionRows.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (searchQuery.isBlank()) "No inspection records yet." else "No inspections matching query.",
                        color = Slate400,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    state = packetListState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(uiState.inspectionRows, key = { it.inspection.id }, contentType = { "inspection_card" }) { row ->
                        val inspection = row.inspection
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.White, InspectionCardShape)
                                .border(1.dp, CardBorder, InspectionCardShape)
                                .padding(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    row.branchLabel,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = Navy800,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .background(row.statusBg, InspectionBadgeShape)
                                            .border(1.dp, row.statusBorder, InspectionBadgeShape)
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                            .testTag("inspection_status_badge_${inspection.id}")
                                    ) {
                                        Text(
                                            text = row.statusLabel,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = row.statusFg
                                        )
                                    }
                                    Text(row.dateText, fontSize = 11.sp, color = Slate500)
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Packets", fontSize = 10.sp, color = Slate400)
                                    Text(row.packetsRateText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Navy900)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Net Appraiser Income", fontSize = 10.sp, color = Slate400)
                                    Text(row.netText, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Emerald600)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(row.chargeText, fontSize = 10.sp, color = Slate500)
                                Text(row.bankShareText, fontSize = 10.sp, color = Slate500)
                            }
                            if (row.dueOrReceivedText != null) {
                                Text(
                                    row.dueOrReceivedText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (row.pendingDue > 0) Rose600 else Emerald600
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = Slate100)
                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { onToggleInspectionStatus(inspection) },
                                    shape = InspectionBadgeShape,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, if (row.isReceived) Gold400.copy(alpha = 0.6f) else Emerald500.copy(alpha = 0.5f)),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (row.isReceived) Amber50 else Emerald50,
                                        contentColor = if (row.isReceived) Gold700 else Emerald600
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .testTag("toggle_inspection_status_${inspection.id}")
                                ) {
                                    Icon(
                                        imageVector = if (row.isReceived) Icons.Default.Schedule else Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (row.isReceived) "Mark Receivable" else "Mark Received",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Row {
                                    IconButton(onClick = { onEditInspection(inspection) }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit", tint = Slate500, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { inspectionToDelete = inspection }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Rose500, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    item(key = "inspection_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(60.dp)) }
                }
            }
        } else {
            if (uiState.externalRows.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (searchQuery.isBlank()) "No external bank inspection logs yet." else "No external logs matching query.",
                        color = Slate400,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    state = externalListState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(uiState.externalRows, key = { it.ext.id }, contentType = { "external_inspection_card" }) { row ->
                        val ext = row.ext
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.White, InspectionCardShape)
                                .border(1.dp, CardBorder, InspectionCardShape)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        row.appraiserLabel,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = Navy800
                                    )
                                    if (row.managerText != null) {
                                        Text(
                                            row.managerText,
                                            fontSize = 11.sp,
                                            color = Slate600
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .background(Teal50, InspectionBadgeShape)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        row.packetsBadgeText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Teal600
                                    )
                                }
                            }

                            if (row.formattedDates.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    row.formattedDates.forEach { d ->
                                        Box(
                                            modifier = Modifier
                                                .background(Slate50, InspectionChipShape)
                                                .border(1.dp, CardBorder, InspectionChipShape)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(d, fontSize = 10.sp, color = Navy800)
                                        }
                                    }
                                }
                            }

                            if (ext.notes.isNotBlank()) {
                                Text(ext.notes, fontSize = 11.sp, color = Slate500)
                            }

                            HorizontalDivider(color = Slate100)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Log only · ₹0 income impact", fontSize = 10.sp, color = Slate400)
                                Row {
                                    IconButton(onClick = { onEditExternalInspection(ext) }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit external log", tint = Slate500, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { externalToDelete = ext }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete external log", tint = Rose500, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                    item(key = "external_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(60.dp)) }
                }
            }
        }
    }
}

@Composable
private fun InspectionKpiCard(title: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color.White, InspectionKpiShape)
            .border(1.dp, CardBorder, InspectionKpiShape)
            .padding(10.dp)
    ) {
        Text(title, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1)
        Spacer(modifier = Modifier.height(4.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Black, color = valueColor, maxLines = 1)
    }
}
