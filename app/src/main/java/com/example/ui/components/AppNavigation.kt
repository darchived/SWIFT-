package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.DividerDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.CloudSyncStatus
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import com.example.ui.screens.SwiftAvatarBadge
import com.example.ui.theme.btnBounce

@Composable
fun SwiftBottomBar(
    currentScreen: ScreenDestination,
    onNavigate: (ScreenDestination) -> Unit
) {
    val items = listOf(
        NavigationItem("Home", ScreenDestination.HOME, Icons.Default.Home),
        NavigationItem("Logs", ScreenDestination.LOGS, Icons.Default.History),
        NavigationItem("Assistant", ScreenDestination.ASSISTANT, Icons.Default.Mic),
        NavigationItem("Tools", ScreenDestination.TOOLS, Icons.Default.Build),
        NavigationItem("Profile", ScreenDestination.PROFILE, Icons.Default.Person)
    )

    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        items.forEach { item ->
            val isSelected = currentScreen == item.destination
            NavigationBarItem(
                selected = isSelected,
                onClick = { onNavigate(item.destination) },
                icon = {
                    Icon(
                        item.icon,
                        contentDescription = item.label,
                        modifier = Modifier.size(20.dp)
                    )
                },
                label = {
                    Text(
                        item.label,
                        fontSize = 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    unselectedIconColor = Color.Gray,
                    unselectedTextColor = Color.Gray
                ),
                modifier = Modifier.testTag("nav_item_${item.label.lowercase()}")
            )
        }
    }
}

@Composable
fun SwiftDrawerContent(
    viewModel: SwiftMainViewModel,
    onCloseDrawer: () -> Unit,
    onNavigate: (ScreenDestination) -> Unit
) {
    val profile by viewModel.userProfile.collectAsState()
    val swiftProfile by viewModel.swiftProfile.collectAsState()
    val localAvatarVersion by viewModel.localAvatarVersion.collectAsState()
    val syncState by viewModel.syncState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth(0.85f)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        // Drawer Header with active account avatar & sync badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        onNavigate(ScreenDestination.PROFILE)
                        onCloseDrawer()
                    }
                    .padding(4.dp)
            ) {
                SwiftAvatarBadge(
                    profile = swiftProfile,
                    localAvatarVersion = localAvatarVersion,
                    sizeDp = 44
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        swiftProfile?.displayName?.ifBlank { "SWIFT" } ?: (profile?.name ?: "SWIFT"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        swiftProfile?.username?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "Personal Assistant",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp
                    )
                    val syncColor = when (syncState.status) {
                        CloudSyncStatus.SYNCED -> Color(0xFF4ADE80)
                        CloudSyncStatus.BACKUP_FAILED -> Color(0xFFFCA5A5)
                        else -> Color(0xFF94A3B8)
                    }
                    Text(
                        syncState.status.label,
                        fontSize = 10.sp,
                        color = syncColor
                    )
                }
            }

            IconButton(onClick = onCloseDrawer, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onBackground)
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(16.dp))

        // Navigation Items
        DrawerItem(Icons.Default.Home, "Dashboard", ScreenDestination.HOME, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.AutoAwesome, "Voice Assistant", ScreenDestination.ASSISTANT, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.DeveloperBoard, "AI Editor", ScreenDestination.AI_EDITOR, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Widgets, "Modules & Overlay", ScreenDestination.MODULES, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Palette, "Floating Assistant Studio", ScreenDestination.FLOATING_STUDIO, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.FlashOn, "Quick Actions & Notes", ScreenDestination.QUICK_ACTIONS, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.History, "Activity Logs", ScreenDestination.LOGS, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Person, "Account & Profile", ScreenDestination.PROFILE, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Build, "Developer & Voice Tools", ScreenDestination.TOOLS, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Security, "Permissions & System Access", ScreenDestination.PERMISSIONS, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Info, "About SWIFT", ScreenDestination.ABOUT, onNavigate, onCloseDrawer)

        Spacer(modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.height(20.dp))

        Text(
            "Created by St3rLight · Akalali Devs",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun DrawerItem(
    icon: ImageVector,
    title: String,
    destination: ScreenDestination,
    onNavigate: (ScreenDestination) -> Unit,
    onCloseDrawer: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                onNavigate(destination)
                onCloseDrawer()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .btnBounce()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
fun NotificationBannerOverlay(
    message: String?,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically(initialOffsetY = { -it }),
        exit = slideOutVertically(targetOffsetY = { -it })
    ) {
        if (message != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 40.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E2128))
                    .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(14.dp))
                    .clickable { onDismiss() }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF38BDF8).copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Notifications,
                            contentDescription = "Notification",
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private data class NavigationItem(
    val label: String,
    val destination: ScreenDestination,
    val icon: ImageVector
)
