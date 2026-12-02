package com.example.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SwiftMainViewModel
import com.example.ui.components.AttributedWebImageCard
import com.example.ui.components.SwiftMarkdownRenderer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResearchScreen(
    viewModel: SwiftMainViewModel,
    onBack: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val report by viewModel.latestResearchReport.collectAsState()
    val isLoading by viewModel.isResearchLoading.collectAsState()
    val libraryItems by viewModel.libraryManager.items.collectAsState()
    var queryInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Live Web Research", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Cited DuckDuckGo & Wikipedia sources", fontSize = 11.sp, color = Color(0xFF38BDF8))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("research_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("research_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = queryInput,
                    onValueChange = { queryInput = it },
                    placeholder = { Text("Research any topic, chart, API, or news...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("research_query_input")
                )
                Button(
                    enabled = queryInput.isNotBlank() && !isLoading,
                    onClick = { viewModel.runWebResearch(queryInput) },
                    modifier = Modifier.testTag("research_submit_button")
                ) {
                    Text("Go")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Quantum Computing", "Candlestick Chart Support Resistance", "Kotlin Multiplatform", "Aurora Borealis").forEach { topic ->
                    FilterChip(
                        selected = false,
                        onClick = {
                            queryInput = topic
                            viewModel.runWebResearch(topic)
                        },
                        label = { Text(topic, fontSize = 11.5.sp) }
                    )
                }
            }

            if (isLoading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Gathering live cited sources & images...", fontSize = 13.sp, color = Color(0xFF94A3B8))
                }
            }

            val currentReport = report
            if (currentReport == null && !isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF151821))
                        .border(1.dp, Color(0xFF283040), RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Public, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(28.dp))
                        Text("Source-Cited Web Search", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                        Text(
                            "Enter any question or pick a quick topic above to synthesize verified sources and web imagery.",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            } else if (currentReport != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141820))
                        .border(1.dp, Color(0xFF2B3445), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    SwiftMarkdownRenderer(
                        markdown = currentReport.summaryMarkdown,
                        textColor = Color(0xFFE2E8F0)
                    )
                }

                if (currentReport.sources.isNotEmpty()) {
                    Text("Clickable Sources (${currentReport.sources.size})", fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = Color.White)
                    currentReport.sources.forEach { src ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF181C26))
                                .border(1.dp, Color(0xFF2C3547), RoundedCornerShape(12.dp))
                                .clickable { runCatching { uriHandler.openUri(src.url) } }
                                .padding(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(src.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(src.domain, fontSize = 11.sp, color = Color(0xFF38BDF8))
                                if (src.snippet.isNotBlank()) {
                                    Text(src.snippet, fontSize = 11.sp, color = Color(0xFF94A3B8), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Icon(Icons.Default.OpenInNew, contentDescription = "Open Source", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (currentReport.relatedImages.isNotEmpty()) {
                    Text("Attributed Web Images", fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = Color.White)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        currentReport.relatedImages.forEach { img ->
                            val isSaved = libraryItems.any { it.id == img.id }
                            AttributedWebImageCard(
                                item = img,
                                isBookmarked = isSaved,
                                onPreview = {
                                    val url = img.pageUrl ?: img.remoteUrl
                                    if (!url.isNullOrBlank()) runCatching { uriHandler.openUri(url) }
                                },
                                onBookmarkLibrary = { viewModel.saveChatImageToLibrary(img) },
                                onSaveToAlbum = { viewModel.saveImageToAlbum(img, "SWIFT") },
                                onMoveAnywhere = { viewModel.saveChatImageToLibrary(img) },
                                onEditImage = { viewModel.openImageEditor(img) }
                            )
                        }
                    }
                }
            }
        }
    }
}
