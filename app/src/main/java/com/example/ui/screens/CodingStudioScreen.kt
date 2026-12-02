package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.SwiftCodeLanguage
import com.example.data.model.SwiftPromptCatalog
import com.example.system.SwiftCodingStudioEngine
import com.example.ui.SwiftMainViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodingStudioScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val projects by viewModel.codeProjects.collectAsState()
    val activeProjectId by viewModel.activeCodeProjectId.collectAsState()
    val pairedDevices by viewModel.connectManager.devices.collectAsState()

    val activeProject = remember(projects, activeProjectId) {
        projects.firstOrNull { it.id == activeProjectId } ?: projects.firstOrNull()
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedFilePath by remember(activeProject?.id) {
        mutableStateOf(activeProject?.files?.firstOrNull()?.path.orEmpty())
    }
    val activeFile = activeProject?.files?.firstOrNull { it.path == selectedFilePath }
        ?: activeProject?.files?.firstOrNull()

    var editorDraft by remember(activeProject?.id, activeFile?.path, activeFile?.content) {
        mutableStateOf(activeFile?.content.orEmpty())
    }

    var showNewProjectDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }
    var newLang by remember { mutableStateOf(SwiftCodeLanguage.PYTHON) }
    var showPromptCatalogSheet by remember { mutableStateOf(false) }

    LaunchedEffect(projects.size) {
        if (projects.isEmpty()) {
            viewModel.loadCodeProjectsForUser()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Coding Studio", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(
                            activeProject?.let { "${it.title} · ${it.primaryLanguage.displayName}" }
                                ?: "19 Languages · Multi-File & Sandbox",
                            fontSize = 11.sp,
                            color = Color(0xFF38BDF8)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("coding_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showPromptCatalogSheet = true }, modifier = Modifier.testTag("coding_prompts_button")) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "16 Prompt Categories", tint = Color(0xFFF59E0B))
                    }
                    IconButton(onClick = { showNewProjectDialog = true }, modifier = Modifier.testTag("coding_new_project_button")) {
                        Icon(Icons.Default.Add, contentDescription = "New Project", tint = Color(0xFF38BDF8))
                    }
                    if (activeProject != null) {
                        IconButton(onClick = { viewModel.exportAndSaveCodeProjectZip(activeProject.id) }) {
                            Icon(Icons.Default.FolderZip, contentDescription = "Export ZIP to Library", tint = Color(0xFF22C55E))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("coding_studio_screen")
        ) {
            // Project Selector Chips
            if (projects.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    projects.forEach { proj ->
                        FilterChip(
                            selected = proj.id == activeProject?.id,
                            onClick = { viewModel.selectCodeProject(proj.id) },
                            label = { Text("${proj.title} (${proj.primaryLanguage.extension})", fontSize = 11.sp) }
                        )
                    }
                }
            }

            if (activeProject == null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().padding(28.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Code, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(56.dp))
                        Text("Create Your First Multi-File Project", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(
                            "Supports all 19 languages, revision history, .zip export, and live HTML/JS/SQL sandbox.",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { showNewProjectDialog = true }, modifier = Modifier.testTag("coding_empty_create_button")) {
                                Text("New Project")
                            }
                            OutlinedButton(onClick = { showPromptCatalogSheet = true }) {
                                Text("16 Prompt Templates")
                            }
                        }
                    }
                }
            } else {
                TabRow(selectedTabIndex = selectedTab) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Files & Editor", fontSize = 12.sp) })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Revisions (${activeProject.revisions.size})", fontSize = 12.sp) })
                    Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Sandbox", fontSize = 12.sp) })
                }

                when (selectedTab) {
                    0 -> {
                        // Multi-file switcher
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            activeProject.files.forEach { file ->
                                FilterChip(
                                    selected = file.path == activeFile?.path,
                                    onClick = { selectedFilePath = file.path },
                                    label = { Text(file.path, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = editorDraft,
                            onValueChange = { editorDraft = it },
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = Color(0xFFE2E8F0)),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(editorDraft))
                                    viewModel.showNotification("Code copied to clipboard")
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy", fontSize = 12.sp)
                            }
                            Button(
                                onClick = {
                                    if (activeFile != null) {
                                        viewModel.updateCodeProjectFile(activeProject.id, activeFile.path, editorDraft)
                                        viewModel.showNotification("Saved revision for ${activeFile.path}")
                                    }
                                },
                                modifier = Modifier.weight(1.4f).testTag("coding_save_revision_button")
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save Revision", fontSize = 12.sp)
                            }
                        }
                    }

                    1 -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(activeProject.revisions, key = { it.revisionId }) { rev ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF161922))
                                        .border(1.dp, Color(0xFF2B3445), RoundedCornerShape(12.dp))
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.History, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rev.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                        Text(rev.summary, fontSize = 11.sp, color = Color(0xFF94A3B8))
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        CodingSandboxTab(
                            project = activeProject,
                            hasOnlinePc = pairedDevices.any { it.isOnline },
                            onRunSql = { sql -> viewModel.runSqlSandboxOnProject(activeProject.id, sql) },
                            onRunOnPc = {
                                val onlinePc = pairedDevices.firstOrNull { it.isOnline }
                                if (onlinePc != null) {
                                    scope.launch {
                                        val res = viewModel.connectManager.sendRemoteCommand(
                                            onlinePc,
                                            "run_code_snippet",
                                            "${activeProject.primaryLanguage.id}:${activeFile?.path.orEmpty()}"
                                        )
                                        viewModel.showNotification(res.getOrElse { it.message ?: "PC execution failed" })
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showNewProjectDialog) {
        AlertDialog(
            onDismissRequest = { showNewProjectDialog = false },
            title = { Text("New Coding Studio Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text("Project Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newDescription,
                        onValueChange = { newDescription = it },
                        label = { Text("Goal / Notes") },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Language (All 19 Supported)", fontSize = 11.5.sp, color = Color(0xFF38BDF8))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SwiftCodeLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = newLang == lang,
                                onClick = { newLang = lang },
                                label = { Text(lang.displayName, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val t = newTitle.trim().ifBlank { "${newLang.displayName} Project" }
                    val d = newDescription.trim()
                    showNewProjectDialog = false
                    newTitle = ""
                    newDescription = ""
                    scope.launch { viewModel.createCodeProject(t, newLang, d) }
                }) {
                    Text("Scaffold")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewProjectDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPromptCatalogSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPromptCatalogSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF151821)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text("SWIFT 16-Category Prompt Library", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("Tap any template to scaffold or send directly to Coding Studio.", fontSize = 11.sp, color = Color(0xFF94A3B8))
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(SwiftPromptCatalog.CATEGORIES, key = { it.id }) { tpl ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1D222D))
                                .border(1.dp, Color(0xFF2D3546), RoundedCornerShape(12.dp))
                                .clickable {
                                    showPromptCatalogSheet = false
                                    scope.launch {
                                        viewModel.createCodeProject(tpl.category, tpl.recommendedLanguage, tpl.promptBody)
                                    }
                                }
                                .padding(12.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(tpl.category, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                                Text(tpl.recommendedLanguage.displayName, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF38BDF8))
                            }
                            Text(tpl.description, fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CodingSandboxTab(
    project: com.example.data.model.SwiftCodeProject,
    hasOnlinePc: Boolean,
    onRunSql: (String) -> Unit,
    onRunOnPc: () -> Unit
) {
    val lang = project.primaryLanguage
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "${lang.displayName} Sandbox · ${lang.sandboxNote}",
            fontSize = 12.sp,
            color = Color(0xFF38BDF8),
            fontWeight = FontWeight.SemiBold
        )

        when (lang) {
            SwiftCodeLanguage.HTML, SwiftCodeLanguage.CSS, SwiftCodeLanguage.JAVASCRIPT -> {
                val htmlDoc = remember(project.files) {
                    SwiftCodingStudioEngine.buildHtmlSandboxDocument(project)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, Color(0xFF334155), RoundedCornerShape(14.dp))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                            }
                        },
                        update = { webView ->
                            webView.loadDataWithBaseURL(null, htmlDoc, "text/html", "UTF-8", null)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            SwiftCodeLanguage.SQL -> {
                val sqlText = remember(project.files) {
                    project.files.firstOrNull { it.path.endsWith(".sql", true) }?.content.orEmpty()
                }
                Button(
                    onClick = { onRunSql(sqlText) },
                    modifier = Modifier.testTag("run_sql_sandbox_button")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Execute in In-Memory SQLite")
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0C0F14))
                        .border(1.dp, Color(0xFF283040), RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = project.lastSandboxOutput.ifBlank { "Tap 'Execute in In-Memory SQLite' to run queries safely." },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = Color(0xFF4ADE80)
                    )
                }
            }

            else -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141821))
                        .border(1.dp, Color(0xFF2A3142), RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "${lang.displayName} native execution is isolated off-device (no unsafe APK dynamic code loading).",
                            fontSize = 13.sp,
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Export this workspace as a clean .zip bundle to SWIFT Library, or dispatch execution cleanly to your paired Windows PC Companion.",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Button(
                            enabled = hasOnlinePc,
                            onClick = onRunOnPc
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (hasOnlinePc) "Run on Paired Windows PC" else "Pair a Windows PC in Connect Hub")
                        }
                    }
                }
            }
        }
    }
}
