package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.system.SwiftStorageManager
import com.example.ui.SwiftMainViewModel
import com.example.ui.theme.SwiftBlack
import com.example.ui.theme.SwiftDarkBorder
import com.example.ui.theme.SwiftDarkSurface
import com.example.ui.theme.SwiftTextGrey
import com.example.ui.theme.btnBounce
import com.example.ui.theme.staggeredEntry

/**
 * Screen managing Long-Term Memory records and scalable 2TB Storage Architecture
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageMemoryScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val memoryManager = viewModel.memoryManager
    val memories by memoryManager.memories.collectAsState()
    val canUndoMemory by viewModel.canUndoMemory.collectAsState()
    val syncState by viewModel.syncState.collectAsState()

    var showAddDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportedJsonText by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }
    var newCategory by remember { mutableStateOf("PREFERENCE") }

    val storageBreakdown = remember { SwiftStorageManager.getStorageBreakdown(context) }
    val storageTiers = remember { SwiftStorageManager.getStorageTiers(context) }
    var isCloudLinked by remember { mutableStateOf(storageBreakdown.is2TBCloudTierLinked) }

    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Storage, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Memory & 2TB Storage", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 18.sp)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add Memory", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SwiftBlack)
            )
        },
        containerColor = SwiftBlack
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(16.dp)
        ) {
            // HEADER OVERVIEW
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(16.dp))
                    .padding(16.dp)
                    .staggeredEntry(0)
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Psychology, contentDescription = null, tint = Color(0xFFA855F7), modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Persistent Knowledge & Storage", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF1E293B))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = syncState.status.label,
                                color = Color(0xFF38BDF8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "SWIFT isolates and syncs your personal preferences, project facts, and memory records to your account across sessions and devices.",
                        color = SwiftTextGrey,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // SECTION 1: LONG-TERM MEMORY RECORDS
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "ACTIVE LONG-TERM MEMORIES (${memories.size})",
                    color = SwiftTextGrey,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (canUndoMemory) {
                        Text(
                            text = "Undo",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable { viewModel.undoLastMemoryChange() }
                                .padding(horizontal = 8.dp, vertical = 12.dp)
                                .testTag("undo_memory_button")
                        )
                    }
                    if (memories.isNotEmpty()) {
                        Text(
                            text = "Export JSON",
                            color = Color(0xFF4ADE80),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable {
                                    exportedJsonText = viewModel.exportMemoriesJson()
                                    showExportDialog = true
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp)
                                .testTag("export_memories_button")
                        )
                        Text(
                            text = "Clear All",
                            color = Color(0xFFEF4444),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable {
                                    viewModel.clearAllMemories()
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp)
                                .testTag("clear_all_memories_button")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (memories.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(12.dp))
                        .padding(24.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No Memories Stored Yet", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Tell SWIFT: \"Remember that I prefer simple black-and-white designs\" or tap [+] above to add one manually.",
                            color = SwiftTextGrey,
                            fontSize = 12.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    memories.forEachIndexed { idx, mem ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SwiftDarkSurface)
                                .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(12.dp))
                                .padding(14.dp)
                                .staggeredEntry(idx + 1)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color(0xFF263238))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(mem.category, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(mem.key, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(mem.value, color = Color(0xFFE2E8F0), fontSize = 13.sp)
                                }
                                IconButton(
                                    onClick = {
                                        viewModel.deleteMemory(mem.id)
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("delete_memory_${mem.id}")
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Forget", tint = SwiftTextGrey, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // SECTION 2: STORAGE ARCHITECTURE (2TB FUTURE EXPANSION)
            Text(
                text = "STORAGE ARCHITECTURE (PREPARED FOR 2TB)",
                color = SwiftTextGrey,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(8.dp))

            // Storage Tiers
            storageTiers.forEachIndexed { idx, tier ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SwiftDarkSurface)
                        .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(14.dp))
                        .padding(16.dp)
                        .staggeredEntry(idx + 4)
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (tier.tierName.contains("Cloud")) Icons.Default.Cloud else Icons.Default.Storage,
                                    contentDescription = null,
                                    tint = if (tier.isConnected) Color(0xFF38BDF8) else Color(0xFF64748B),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(tier.tierName, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (tier.isConnected) Color(0x3322C55E) else Color(0x3364748B))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (tier.isConnected) "ACTIVE" else "READY TO LINK",
                                    color = if (tier.isConnected) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(tier.statusDescription, color = SwiftTextGrey, fontSize = 12.sp)

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Used: ${SwiftStorageManager.formatBytes(tier.usedBytes)}", color = SwiftTextGrey, fontSize = 12.sp)
                            Text("Capacity: ${SwiftStorageManager.formatBytes(tier.totalBytes)}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }

                        if (tier.tierName.contains("Cloud")) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    if (isCloudLinked) {
                                        SwiftStorageManager.unlinkCloudStorageTier(context)
                                        isCloudLinked = false
                                        viewModel.showNotification("2TB Cloud Slot unlinked.")
                                    } else {
                                        SwiftStorageManager.linkCloudStorageTier(context, "Google Drive 2TB Cloud Tier")
                                        isCloudLinked = true
                                        viewModel.showNotification("2TB Cloud Expansion Tier connected successfully!")
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isCloudLinked) Color(0xFF1E2430) else Color(0xFF2563EB)
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().height(40.dp)
                            ) {
                                Text(
                                    text = if (isCloudLinked) "Disconnect 2TB Cloud Tier" else "Link Future 2TB Cloud Storage",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Local Cache Management
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SwiftDarkSurface)
                    .border(BorderStroke(1.dp, SwiftDarkBorder), RoundedCornerShape(12.dp))
                    .padding(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Text("App Temporary Cache", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                        Text("Size: ${SwiftStorageManager.formatBytes(storageBreakdown.cacheBytes)}", color = SwiftTextGrey, fontSize = 11.sp)
                    }
                    Button(
                        onClick = {
                            val freed = SwiftStorageManager.clearAppCache(context)
                            viewModel.showNotification("Freed ${SwiftStorageManager.formatBytes(freed)} of cache space.")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E2430)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Clear Cache", fontSize = 11.sp, color = Color.White)
                    }
                }
            }

            Spacer(modifier = Modifier.height(30.dp))
        }

        // Add Memory Modal
        if (showAddDialog) {
            AlertDialog(
                onDismissRequest = { showAddDialog = false },
                containerColor = Color(0xFF151821),
                titleContentColor = Color.White,
                textContentColor = Color.White,
                title = { Text("Add Long-Term Memory", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                text = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("Teach SWIFT a personal preference, project fact, or guideline to remember permanently.", color = SwiftTextGrey, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = newKey,
                            onValueChange = { newKey = it },
                            placeholder = { Text("Memory Topic (e.g. Design Style)", color = SwiftTextGrey) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = SwiftDarkSurface,
                                unfocusedContainerColor = SwiftDarkSurface,
                                focusedBorderColor = Color.White,
                                unfocusedBorderColor = SwiftDarkBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = newValue,
                            onValueChange = { newValue = it },
                            placeholder = { Text("Fact / Detail to remember", color = SwiftTextGrey) },
                            singleLine = false,
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = SwiftDarkSurface,
                                unfocusedContainerColor = SwiftDarkSurface,
                                focusedBorderColor = Color.White,
                                unfocusedBorderColor = SwiftDarkBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf("PREFERENCE", "PROJECT", "PERSONAL").forEach { cat ->
                                FilterChip(
                                    selected = newCategory == cat,
                                    onClick = { newCategory = cat },
                                    label = { Text(cat.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (newKey.isNotBlank() && newValue.isNotBlank()) {
                                viewModel.addNote(newKey.trim(), newValue.trim(), newCategory)
                                showAddDialog = false
                                newKey = ""
                                newValue = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                        modifier = Modifier.testTag("confirm_add_memory_button")
                    ) {
                        Text("Remember Fact", fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showAddDialog = false }) {
                        Text("Cancel", color = Color.White)
                    }
                }
            )
        }

        if (showExportDialog) {
            AlertDialog(
                onDismissRequest = { showExportDialog = false },
                containerColor = SwiftDarkSurface,
                title = { Text("Exported Memory JSON", fontWeight = FontWeight.Bold, color = Color.White) },
                text = {
                    OutlinedTextField(
                        value = exportedJsonText,
                        onValueChange = {},
                        readOnly = true,
                        maxLines = 12,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF38BDF8),
                            unfocusedBorderColor = SwiftDarkBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("SWIFT Memories", exportedJsonText))
                            viewModel.showNotification("Copied memory JSON to clipboard")
                            showExportDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                        modifier = Modifier.testTag("copy_exported_memories_button")
                    ) {
                        Text("Copy JSON", fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showExportDialog = false }) {
                        Text("Close", color = Color.White)
                    }
                }
            )
        }
    }
}
