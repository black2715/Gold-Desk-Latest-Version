package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BusinessLogic
import com.example.model.Inspection
import com.example.model.Settings
import com.example.ui.components.GoldDeskAlertDialog
import com.example.ui.components.SearchInput
import com.example.ui.theme.*

@Composable
fun InspectionScreen(
    inspections: List<Inspection>,
    settings: Settings,
    onOpenNewInspection: () -> Unit,
    onEditInspection: (Inspection) -> Unit,
    onDeleteInspection: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var inspectionToDelete by remember { mutableStateOf<Inspection?>(null) }

    val filteredInspections = remember(inspections, searchQuery) {
        val q = searchQuery.trim().lowercase()
        val list = if (q.isBlank()) inspections else {
            inspections.filter {
                it.branch.lowercase().contains(q) || it.date.contains(q)
            }
        }
        list.sortedByDescending { it.date }
    }

    val totalPackets = remember(filteredInspections) { filteredInspections.sumOf { it.packets } }
    val totalCharges = remember(filteredInspections) { filteredInspections.sumOf { it.charge } }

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
                Text("Gold Packet Inspections", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy800)
                Text("Audit logs for gold packet branch inspections. Appraiser charge computed per packet rate.", fontSize = 10.sp, color = MutedText)
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(
                onClick = onOpenNewInspection,
                colors = ButtonDefaults.buttonColors(containerColor = Navy900),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("add_inspection_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add", modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add Inspection", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3 KPI Summary Cards matching JS jD
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InspectionKpiCard("Total Packets Inspected", "$totalPackets", Navy800, Modifier.weight(1f))
            InspectionKpiCard("Total Inspection Charges", BusinessLogic.formatInr(totalCharges), Emerald600, Modifier.weight(1f))
            InspectionKpiCard("Inspection Rate", "${BusinessLogic.formatInr(settings.packetRate)}/packet", Teal600, Modifier.weight(1f))
        }

        Spacer(modifier = Modifier.height(10.dp))

        SearchInput(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = "Search branch name, date..."
        )

        Spacer(modifier = Modifier.height(10.dp))

        if (filteredInspections.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = if (searchQuery.isBlank()) "No inspection records yet." else "No inspections matching query.",
                    color = Slate400,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredInspections, key = { it.id }) { inspection ->
                    val net = BusinessLogic.calculateInspectionNet(inspection, settings)
                    val bankShare = BusinessLogic.calculateBankShare(inspection, settings)
                    val pendingDue = BusinessLogic.getPendingDue(inspection.charge, inspection.received)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, CardBorder, RoundedCornerShape(14.dp)),
                        color = Color.White
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(inspection.branch.ifEmpty { "Branch Inspection" }, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Navy800)
                                Text(BusinessLogic.formatDateDisplay(inspection.date), fontSize = 11.sp, color = Slate500)
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Packets", fontSize = 10.sp, color = Slate400)
                                    Text("${inspection.packets} packets @ ${BusinessLogic.formatInr(inspection.rate)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Navy900)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Net Appraiser Income", fontSize = 10.sp, color = Slate400)
                                    Text(BusinessLogic.formatInr(net), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Emerald600)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Total Charge: ${BusinessLogic.formatInr(inspection.charge)}", fontSize = 10.sp, color = Slate500)
                                Text("Bank Share: ${BusinessLogic.formatInr(bankShare)}", fontSize = 10.sp, color = Slate500)
                            }
                            if (pendingDue > 0) {
                                Text("Pending Receipt: ${BusinessLogic.formatInr(pendingDue)}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Rose600)
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = Slate100)
                            Spacer(modifier = Modifier.height(6.dp))

                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                IconButton(onClick = { onEditInspection(inspection) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit", tint = Slate500, modifier = Modifier.size(16.dp))
                                }
                                IconButton(onClick = { inspectionToDelete = inspection }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Rose500, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(60.dp)) }
            }
        }
    }
}

@Composable
private fun InspectionKpiCard(title: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp)),
        color = Color.White
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MutedText, maxLines = 1)
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Black, color = valueColor, maxLines = 1)
        }
    }
}
