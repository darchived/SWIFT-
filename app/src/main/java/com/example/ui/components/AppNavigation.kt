package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ChatThread
import com.example.data.model.CloudSyncStatus
import com.example.ui.ScreenDestination
import com.example.ui.SwiftMainViewModel
import com.example.ui.screens.SwiftAvatarBadge
import com.example.ui.theme.btnBounce
import java.util.Locale

@Composable
fun SwiftBottomBar(
    currentScreen: ScreenDestination,
    onNavigate: (ScreenDestination) -> Unit
) {
    val items = listOf(
        NavigationItem("Home", ScreenDestination.HOME, Icons.Default.Home),
        NavigationItem("Library", ScreenDestination.LIBRARY, Icons.Default.PhotoLibrary),
        NavigationItem("Assistant", ScreenDestination.ASSISTANT, Icons.Default.Mic),
        NavigationItem("Studio", ScreenDestination.CODING_STUDIO, Icons.Default.Code),
        NavigationItem("Profile", ScreenDestination.PROFILE, Icons.Default.Person)
    )

    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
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
    val threads by viewModel.chatThreads.collectAsState()
    val deletedThreads by viewModel.deletedChatThreads.collectAsState()
    val activeThreadId by viewModel.activeThreadId.collectAsState()
    val changelogUnread by viewModel.updateManager.unreadCount.collectAsState()

    var drawerSearch by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }

    val q = drawerSearch.trim().lowercase(Locale.ROOT)
    val matchingThreads = remember(threads, q) {
        if (q.isBlank()) threads
        else threads.filter { t ->
            t.title.lowercase(Locale.ROOT).contains(q) ||
                t.messages.any { m -> m.text.lowercase(Locale.ROOT).contains(q) }
        }
    }
    val pinnedThreads = matchingThreads.filter { it.pinned && !it.archived }
    val branchedThreads = matchingThreads.filter { !it.pinned && !it.archived && !it.parentThreadId.isNullOrBlank() }
    val activeThreads = matchingThreads.filter { !it.pinned && !it.archived && it.parentThreadId.isNullOrBlank() }
    val archivedThreads = matchingThreads.filter { it.archived }

    Column(
        modifier = Modifier
            .fillMaxWidth(0.86f)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .verticalScroll(rememberScrollState())
            .testTag("swift_drawer_content")
    ) {
        // Account Header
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
                    sizeDp = 42
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        swiftProfile?.displayName?.ifBlank { "SWIFT" } ?: (profile?.name ?: "SWIFT"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val syncColor = when (syncState.status) {
                        CloudSyncStatus.SYNCED -> Color(0xFF4ADE80)
                        CloudSyncStatus.BACKUP_FAILED -> Color(0xFFFCA5A5)
                        else -> Color(0xFF38BDF8)
                    }
                    Text(syncState.status.label, fontSize = 10.5.sp, color = syncColor)
                }
            }

            IconButton(onClick = onCloseDrawer, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close Drawer", tint = MaterialTheme.colorScheme.onBackground)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // New Chat CTA + Conversation Search
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    viewModel.startNewChatThread()
                    onNavigate(ScreenDestination.ASSISTANT)
                    onCloseDrawer()
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("drawer_new_chat_button")
            ) {
                Icon(Icons.Default.AddComment, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("New Chat", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = drawerSearch,
            onValueChange = { drawerSearch = it },
            placeholder = { Text("Search chats & branches...", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF161922),
                unfocusedContainerColor = Color(0xFF161922),
                focusedBorderColor = Color(0xFF38BDF8),
                unfocusedBorderColor = Color(0xFF283040)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("drawer_search_input")
        )

        Spacer(modifier = Modifier.height(14.dp))
        DrawerSectionHeader("Workspaces")
        DrawerItem(Icons.Default.Home, "Dashboard", ScreenDestination.HOME, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.AutoAwesome, "Assistant Chat", ScreenDestination.ASSISTANT, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.PhotoLibrary, "Library", ScreenDestination.LIBRARY, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Code, "Coding Studio", ScreenDestination.CODING_STUDIO, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Computer, "SWIFT Connect (PC)", ScreenDestination.CONNECT_HUB, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Public, "Web Research", ScreenDestination.RESEARCH, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Palette, "Floating Studio", ScreenDestination.FLOATING_STUDIO, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Widgets, "Modules & Overlay", ScreenDestination.MODULES, onNavigate, onCloseDrawer)

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(10.dp))

        // Grouped Chats (Pinned / Branches / History)
        if (pinnedThreads.isNotEmpty()) {
            DrawerSectionHeader("Pinned Chats")
            pinnedThreads.forEach { t ->
                DrawerThreadRow(
                    thread = t,
                    isActive = t.id == activeThreadId,
                    isBranch = !t.parentThreadId.isNullOrBlank(),
                    onSelect = {
                        viewModel.selectChatThread(t.id)
                        onNavigate(ScreenDestination.ASSISTANT)
                        onCloseDrawer()
                    },
                    onTogglePin = { viewModel.togglePinThread(t.id) },
                    onToggleArchive = { viewModel.toggleArchiveThread(t.id) },
                    onDelete = { viewModel.deleteChatThread(t.id) }
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (branchedThreads.isNotEmpty()) {
            DrawerSectionHeader("Branches")
            branchedThreads.take(8).forEach { t ->
                DrawerThreadRow(
                    thread = t,
                    isActive = t.id == activeThreadId,
                    isBranch = true,
                    onSelect = {
                        viewModel.selectChatThread(t.id)
                        onNavigate(ScreenDestination.ASSISTANT)
                        onCloseDrawer()
                    },
                    onTogglePin = { viewModel.togglePinThread(t.id) },
                    onToggleArchive = { viewModel.toggleArchiveThread(t.id) },
                    onDelete = { viewModel.deleteChatThread(t.id) }
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        DrawerSectionHeader("Conversations (${activeThreads.size})")
        activeThreads.take(12).forEach { t ->
            DrawerThreadRow(
                thread = t,
                isActive = t.id == activeThreadId,
                isBranch = false,
                onSelect = {
                    viewModel.selectChatThread(t.id)
                    onNavigate(ScreenDestination.ASSISTANT)
                    onCloseDrawer()
                },
                onTogglePin = { viewModel.togglePinThread(t.id) },
                onToggleArchive = { viewModel.toggleArchiveThread(t.id) },
                onDelete = { viewModel.deleteChatThread(t.id) }
            )
        }

        if (archivedThreads.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showArchived = !showArchived }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Archive, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Archived (${archivedThreads.size})", fontSize = 12.sp, color = Color(0xFF94A3B8), fontWeight = FontWeight.SemiBold)
            }
            AnimatedVisibility(visible = showArchived) {
                Column {
                    archivedThreads.forEach { t ->
                        DrawerThreadRow(
                            thread = t,
                            isActive = t.id == activeThreadId,
                            isBranch = false,
                            onSelect = {
                                viewModel.selectChatThread(t.id)
                                onNavigate(ScreenDestination.ASSISTANT)
                                onCloseDrawer()
                            },
                            onTogglePin = { viewModel.togglePinThread(t.id) },
                            onToggleArchive = { viewModel.toggleArchiveThread(t.id) },
                            onDelete = { viewModel.deleteChatThread(t.id) }
                        )
                    }
                }
            }
        }

        if (deletedThreads.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        viewModel.requestOpenChatHistory()
                        onNavigate(ScreenDestination.ASSISTANT)
                        onCloseDrawer()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.RestoreFromTrash, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Trash (${deletedThreads.size}) · Restore", fontSize = 11.5.sp, color = Color(0xFF64748B))
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(10.dp))

        DrawerSectionHeader("System & Releases")
        DrawerItem(Icons.Default.SystemUpdate, "Update Center", ScreenDestination.UPDATES, onNavigate, onCloseDrawer)
        DrawerItem(
            Icons.Default.NewReleases,
            "Changelog Center",
            ScreenDestination.CHANGELOG,
            onNavigate,
            onCloseDrawer,
            badgeCount = changelogUnread
        )
        DrawerItem(Icons.Default.Key, "AI Providers & Keys", ScreenDestination.AI_PROVIDER_SETUP, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.DeveloperBoard, "AI Editor", ScreenDestination.AI_EDITOR, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.History, "Activity Logs", ScreenDestination.LOGS, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Build, "Developer Tools", ScreenDestination.TOOLS, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Person, "Profile & Security", ScreenDestination.PROFILE, onNavigate, onCloseDrawer)
        DrawerItem(Icons.Default.Info, "About SWIFT 3.0", ScreenDestination.ABOUT, onNavigate, onCloseDrawer)

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            "SWIFT 3.0 · St3rLight & Akalali Devs",
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun DrawerSectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = Color(0xFF64748B),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun DrawerThreadRow(
    thread: ChatThread,
    isActive: Boolean,
    isBranch: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isActive) Color(0xFF1E293B) else Color.Transparent)
            .clickable { onSelect() }
            .padding(start = 8.dp, top = 4.dp, bottom = 4.dp, end = 2.dp)
    ) {
        Icon(
            imageVector = if (isBranch) Icons.AutoMirrored.Filled.AltRoute else Icons.Default.ChatBubbleOutline,
            contentDescription = null,
            tint = if (isActive) Color(0xFF38BDF8) else Color(0xFF94A3B8),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = thread.title,
            fontSize = 12.5.sp,
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
            color = if (isActive) Color.White else Color(0xFFCBD5E1),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onTogglePin, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Default.PushPin,
                contentDescription = if (thread.pinned) "Unpin" else "Pin",
                tint = if (thread.pinned) Color(0xFFFACC15) else Color(0xFF64748B),
                modifier = Modifier.size(14.dp)
            )
        }
        IconButton(onClick = onToggleArchive, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Default.Archive,
                contentDescription = "Archive",
                tint = Color(0xFF64748B),
                modifier = Modifier.size(14.dp)
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
            Icon(
                Icons.Default.DeleteOutline,
                contentDescription = "Delete",
                tint = Color(0xFF64748B),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun DrawerItem(
    icon: ImageVector,
    title: String,
    destination: ScreenDestination,
    onNavigate: (ScreenDestination) -> Unit,
    onCloseDrawer: () -> Unit,
    badgeCount: Int = 0
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                onNavigate(destination)
                onCloseDrawer()
            }
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .btnBounce()
            .testTag("drawer_item_${destination.name.lowercase()}")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            if (badgeCount > 0) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0xFF38BDF8))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        badgeCount.toString(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        color = Color(0xFF0A121C)
                    )
                }
            }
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
