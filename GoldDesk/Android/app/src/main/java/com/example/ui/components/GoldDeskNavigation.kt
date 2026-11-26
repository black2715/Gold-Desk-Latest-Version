package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*

enum class NavTab(val id: String, val title: String, val icon: String) {
    DASHBOARD("dashboard", "Dashboard", "▦"),
    CUSTOMERS("customers", "Customers", "♙"),
    LOANS("loans", "Gold Loans", "▤"),
    INSPECTION("inspection", "Inspection", "◇"),
    SETTLEMENTS("settlements", "Settlement", "⇄"),
    RENEWALS("renewals", "Renewals", "◷"),
    RATES("rates", "Gold Rate Card", "✧"),
    ANALYTICS("analytics", "Analytics & Reports", "▥"),
    SETTINGS("settings", "Settings", "⚙")
}

@Composable
fun DesktopSidebar(
    currentTab: NavTab,
    onTabSelected: (NavTab) -> Unit,
    settlementsDue: Int,
    overdueCount: Int,
    appraiserName: String,
    userEmail: String?,
    isOnline: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.width(260.dp).fillMaxHeight(),
        color = Navy900,
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(Gold400, Gold600))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "GD",
                            fontWeight = FontWeight.Black,
                            fontSize = 15.sp,
                            color = Navy950
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "GoldDesk",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                            color = Color.White
                        )
                        Text(
                            text = "Gold Appraiser Management",
                            fontSize = 10.sp,
                            color = Slate400,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Navy700
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val mainTabs = listOf(
                        NavTab.DASHBOARD,
                        NavTab.CUSTOMERS,
                        NavTab.LOANS,
                        NavTab.INSPECTION,
                        NavTab.SETTLEMENTS,
                        NavTab.RENEWALS,
                        NavTab.RATES
                    )

                    mainTabs.forEach { tab ->
                        SidebarItem(
                            tab = tab,
                            isSelected = currentTab == tab,
                            onClick = { onTabSelected(tab) },
                            badgeText = when (tab) {
                                NavTab.SETTLEMENTS -> if (settlementsDue > 0) "$settlementsDue due" else null
                                NavTab.RENEWALS -> if (overdueCount > 0) "$overdueCount" else null
                                NavTab.RATES -> "22K PNB"
                                else -> null
                            },
                            badgeColor = when (tab) {
                                NavTab.RENEWALS -> if (overdueCount > 0) Rose600 else Slate700
                                NavTab.SETTLEMENTS -> if (settlementsDue > 0) Gold600 else Slate700
                                NavTab.RATES -> Gold400
                                else -> Slate700
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "MANAGE",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate500,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        letterSpacing = 1.sp
                    )

                    SidebarItem(
                        tab = NavTab.ANALYTICS,
                        isSelected = currentTab == NavTab.ANALYTICS,
                        onClick = { onTabSelected(NavTab.ANALYTICS) }
                    )
                    SidebarItem(
                        tab = NavTab.SETTINGS,
                        isSelected = currentTab == NavTab.SETTINGS,
                        onClick = { onTabSelected(NavTab.SETTINGS) }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Navy950)
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Teal500.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = appraiserName.take(1).uppercase(),
                            color = Teal500,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = appraiserName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) Teal500 else Gold500)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isOnline) "Synced · Realtime" else "Offline Storage",
                                color = Slate400,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!userEmail.isNullOrBlank()) {
                            Text(
                                text = userEmail,
                                color = Slate500,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarItem(
    tab: NavTab,
    isSelected: Boolean,
    onClick: () -> Unit,
    badgeText: String? = null,
    badgeColor: Color = Slate700
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("nav_${tab.id}"),
        color = if (isSelected) Navy700 else Color.Transparent,
        contentColor = if (isSelected) Color.White else Slate300
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = tab.icon,
                    fontSize = 14.sp,
                    color = if (isSelected) Gold400 else Slate400
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = tab.title,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 12.sp
                )
            }
            if (badgeText != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(badgeColor)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badgeText,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
fun MobileBottomScrollableNav(
    currentTab: NavTab,
    onTabSelected: (NavTab) -> Unit,
    settlementsDue: Int,
    overdueCount: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Navy900,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavTab.entries.forEach { tab ->
                val isSelected = currentTab == tab
                val badgeText = when (tab) {
                    NavTab.SETTLEMENTS -> if (settlementsDue > 0) "$settlementsDue" else null
                    NavTab.RENEWALS -> if (overdueCount > 0) "$overdueCount" else null
                    NavTab.RATES -> "22K"
                    else -> null
                }

                Surface(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onTabSelected(tab) }
                        .testTag("mobile_nav_${tab.id}"),
                    color = if (isSelected) Navy700 else Navy950.copy(alpha = 0.6f),
                    contentColor = if (isSelected) Color.White else Slate400,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tab.icon,
                            fontSize = 14.sp,
                            color = if (isSelected) Gold400 else Slate400
                        )
                        Text(
                            text = tab.title,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                        if (badgeText != null) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        when (tab) {
                                            NavTab.RENEWALS -> Rose600
                                            NavTab.SETTLEMENTS -> Gold600
                                            NavTab.RATES -> Gold500
                                            else -> Slate700
                                        }
                                    )
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = badgeText,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
