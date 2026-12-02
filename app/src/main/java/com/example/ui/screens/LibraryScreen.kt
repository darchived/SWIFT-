package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.model.LibraryCategoryFilter
import com.example.data.model.SwiftLibraryItem
import com.example.ui.SwiftMainViewModel
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by viewModel.libraryManager.items.collectAsState()
    val folders by viewModel.libraryManager.folders.collectAsState()

    var selectedCategory by remember { mutableStateOf(LibraryCategoryFilter.ALL) }
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedItem by remember { mutableStateOf<SwiftLibraryItem?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showRenameDialog by remember { mutableStateOf<SwiftLibraryItem?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var showMoveFolderDialog by remember { mutableStateOf<SwiftLibraryItem?>(null) }

    val filtered = remember(items, selectedCategory, searchQuery, selectedFolderId) {
        viewModel.libraryManager.filterItems(selectedCategory, searchQuery, selectedFolderId)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = viewModel.libraryManager.importFromUri(uri, folderId = selectedFolderId)
                res.onSuccess { viewModel.showNotification("Saved '${it.title}' to Library") }
                    .onFailure { viewModel.showNotification(it.message ?: "Import failed") }
            }
        }
        showAddSheet = false
    }

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = viewModel.libraryManager.importFromUri(uri, folderId = selectedFolderId)
                res.onSuccess { viewModel.showNotification("Imported '${it.fileName}' to Library") }
                    .onFailure { viewModel.showNotification(it.message ?: "Import failed") }
            }
        }
        showAddSheet = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Library", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${items.size} asset(s) · ${folders.size} folder(s)", fontSize = 11.sp, color = Color(0xFF94A3B8))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("library_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showCreateFolderDialog = true }, modifier = Modifier.testTag("library_new_folder_button")) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "New Folder", tint = Color(0xFF38BDF8))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("library_screen")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Category Filter Pills: Suggested | Favorites | Folders | All
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LibraryCategoryFilter.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = {
                                selectedCategory = cat
                                if (cat != LibraryCategoryFilter.FOLDERS) selectedFolderId = null
                            },
                            label = { Text(cat.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.testTag("library_filter_${cat.label.lowercase()}")
                        )
                    }
                }

                // Folder sub-bar
                if (selectedCategory == LibraryCategoryFilter.FOLDERS || folders.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedFolderId == null,
                            onClick = { selectedFolderId = null },
                            leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(14.dp)) },
                            label = { Text("All Folders", fontSize = 11.sp) }
                        )
                        folders.forEach { folder ->
                            FilterChip(
                                selected = selectedFolderId == folder.id,
                                onClick = {
                                    selectedCategory = LibraryCategoryFilter.FOLDERS
                                    selectedFolderId = folder.id
                                },
                                leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color(0xFF38BDF8)) },
                                label = { Text(folder.name, fontSize = 11.sp) }
                            )
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(32.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Folder, contentDescription = null, tint = Color(0xFF475569), modifier = Modifier.size(56.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("No files in this view yet", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Tap + to upload photos, PDFs, docs, or bookmark images from SWIFT chat.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            LibraryGridTile(
                                item = item,
                                onClick = { selectedItem = item },
                                onToggleFavorite = {
                                    scope.launch { viewModel.libraryManager.toggleFavorite(item.id) }
                                }
                            )
                        }
                    }
                }
            }

            // Floating bottom Search pill + Circular (+) button (matching screenshot #5)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search Library...", fontSize = 13.sp, color = Color(0xFF94A3B8)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search", tint = Color(0xFF94A3B8)) },
                    trailingIcon = {
                        if (searchQuery.isNotBlank()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear", tint = Color(0xFF94A3B8))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0xFF16181F),
                        unfocusedContainerColor = Color(0xFF16181F),
                        focusedBorderColor = Color(0xFF38BDF8),
                        unfocusedBorderColor = Color(0xFF2D3340)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("library_search_input")
                )

                FloatingActionButton(
                    onClick = { showAddSheet = true },
                    shape = CircleShape,
                    containerColor = Color(0xFF38BDF8),
                    contentColor = Color(0xFF0A111A),
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("library_add_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add to Library")
                }
            }
        }
    }

    // Add Sheet
    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF161922)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add to SWIFT Library", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Button(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Image, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import Photos or Videos (Photo Picker)")
                }
                OutlinedButton(
                    onClick = { docPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Description, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import PDF, Docs, Code or ZIP (SAF)")
                }
                OutlinedButton(
                    onClick = {
                        showAddSheet = false
                        showCreateFolderDialog = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Create New Folder")
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }

    // Item Detail Sheet
    selectedItem?.let { item ->
        ModalBottomSheet(
            onDismissRequest = { selectedItem = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF161922)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(item.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "${item.fileName} · ${item.origin.label} · ${item.syncState.label} · ${(item.byteSize / 1024).coerceAtLeast(1)} KB",
                    fontSize = 11.5.sp,
                    color = Color(0xFF94A3B8)
                )
                if (!item.sourceDomain.isNullOrBlank()) {
                    Text("Source: ${item.sourceDomain}", fontSize = 11.sp, color = Color(0xFF38BDF8))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            renameDraft = item.title
                            showRenameDialog = item
                            selectedItem = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Rename", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            showMoveFolderDialog = item
                            selectedItem = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Folder", fontSize = 12.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val localFile = item.localPath?.let { File(it) }?.takeIf { it.exists() }
                            if (localFile != null) {
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", localFile)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = item.mimeType
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "Share ${item.fileName}"))
                            } else {
                                viewModel.showNotification("Local file path unavailable for sharing")
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Share", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch { viewModel.libraryManager.deleteItem(item.id) }
                            selectedItem = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delete", color = Color(0xFFEF4444), fontSize = 12.sp)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }

    // Create Folder Dialog
    if (showCreateFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = { Text("Create Library Folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = newFolderName.trim()
                    if (name.isNotBlank()) {
                        scope.launch { viewModel.libraryManager.createFolder(name) }
                    }
                    newFolderName = ""
                    showCreateFolderDialog = false
                }) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Rename Dialog
    showRenameDialog?.let { target ->
        AlertDialog(
            onDismissRequest = { showRenameDialog = null },
            title = { Text("Rename Library Item") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text("Title") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch { viewModel.libraryManager.renameItem(target.id, renameDraft) }
                    showRenameDialog = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = null }) { Text("Cancel") }
            }
        )
    }

    // Move to Folder Dialog
    showMoveFolderDialog?.let { target ->
        AlertDialog(
            onDismissRequest = { showMoveFolderDialog = null },
            title = { Text("Move to Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = target.folderId == null,
                        onClick = {
                            scope.launch { viewModel.libraryManager.moveItemToFolder(target.id, null) }
                            showMoveFolderDialog = null
                        },
                        label = { Text("No Folder (Root)") }
                    )
                    folders.forEach { folder ->
                        FilterChip(
                            selected = target.folderId == folder.id,
                            onClick = {
                                scope.launch { viewModel.libraryManager.moveItemToFolder(target.id, folder.id) }
                                showMoveFolderDialog = null
                            },
                            label = { Text(folder.name) }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveFolderDialog = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun LibraryGridTile(
    item: SwiftLibraryItem,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val context = LocalContext.current
    val thumbModel: Any? = item.thumbnailPath?.let { File(it) }
        ?: (if (item.itemType == "image") item.localPath?.let { File(it) } ?: item.remoteUrl else null)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF161922))
            .border(1.dp, Color(0xFF282E3B), RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .testTag("library_tile_${item.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(Color(0xFF0E1015)),
            contentAlignment = Alignment.Center
        ) {
            if (thumbModel != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(thumbModel).crossfade(true).build(),
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val (icon, tint, badge) = when (item.itemType) {
                    "pdf" -> Triple(Icons.Default.PictureAsPdf, Color(0xFFEF4444), "PDF")
                    "video" -> Triple(Icons.Default.VideoFile, Color(0xFFA855F7), "VIDEO")
                    "code" -> Triple(Icons.Default.Code, Color(0xFF38BDF8), "CODE")
                    "zip" -> Triple(Icons.Default.FolderZip, Color(0xFFF59E0B), "ZIP")
                    "audio" -> Triple(Icons.Default.AudioFile, Color(0xFF22C55E), "AUDIO")
                    else -> Triple(Icons.Default.Description, Color(0xFF94A3B8), item.itemType.uppercase())
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, contentDescription = badge, tint = tint, modifier = Modifier.size(34.dp))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(badge, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = tint)
                }
            }

            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(32.dp)
            ) {
                Icon(
                    imageVector = if (item.isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = "Favorite",
                    tint = if (item.isFavorite) Color(0xFFFACC15) else Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(16.dp)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(item.origin.label, fontSize = 8.5.sp, color = Color(0xFF38BDF8), fontWeight = FontWeight.SemiBold)
            }
        }
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                item.title.ifBlank { item.fileName },
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
