package com.example.ui.components

import android.content.Intent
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.model.ChatImageItem
import com.example.data.model.ChatMessage
import com.example.system.SwiftCropRatio
import com.example.system.SwiftImageFilter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal sealed interface SwiftMarkdownBlock {
    data class Heading(val level: Int, val text: String) : SwiftMarkdownBlock
    data class Paragraph(val text: String) : SwiftMarkdownBlock
    data class BulletList(val items: List<String>, val ordered: Boolean = false) : SwiftMarkdownBlock
    data class CodeCanvas(val label: String, val code: String) : SwiftMarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : SwiftMarkdownBlock
}

internal object SwiftMarkdownParser {
    fun parse(raw: String): List<SwiftMarkdownBlock> {
        val lines = raw.replace("\r\n", "\n").split("\n")
        val blocks = mutableListOf<SwiftMarkdownBlock>()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isBlank()) {
                i++
                continue
            }

            // Fenced Code / Writing Canvas Card
            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim().ifBlank { "Writing" }
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                blocks.add(SwiftMarkdownBlock.CodeCanvas(lang, codeLines.joinToString("\n")))
                continue
            }

            // Markdown Table
            if (trimmed.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---")) {
                val headers = splitTableRow(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows.add(splitTableRow(lines[i].trim()))
                    i++
                }
                blocks.add(SwiftMarkdownBlock.Table(headers, rows))
                continue
            }

            // Headings (# / ## / ###)
            if (trimmed.startsWith("### ")) {
                blocks.add(SwiftMarkdownBlock.Heading(3, trimmed.removePrefix("### ").trim()))
                i++
                continue
            }
            if (trimmed.startsWith("## ")) {
                blocks.add(SwiftMarkdownBlock.Heading(2, trimmed.removePrefix("## ").trim()))
                i++
                continue
            }
            if (trimmed.startsWith("# ")) {
                blocks.add(SwiftMarkdownBlock.Heading(1, trimmed.removePrefix("# ").trim()))
                i++
                continue
            }

            // Unordered list
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val t = lines[i].trim()
                    if (t.startsWith("- ") || t.startsWith("* ")) {
                        items.add(t.drop(2).trim())
                        i++
                    } else break
                }
                blocks.add(SwiftMarkdownBlock.BulletList(items, ordered = false))
                continue
            }

            // Ordered list
            val orderedRegex = Regex("^\\d+\\.\\s+(.+)$")
            if (orderedRegex.matches(trimmed)) {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val m = orderedRegex.matchEntire(lines[i].trim())
                    if (m != null) {
                        items.add(m.groupValues[1].trim())
                        i++
                    } else break
                }
                blocks.add(SwiftMarkdownBlock.BulletList(items, ordered = true))
                continue
            }

            // Paragraph
            val paraLines = mutableListOf<String>()
            while (i < lines.size) {
                val t = lines[i].trim()
                if (t.isBlank() || t.startsWith("#") || t.startsWith("```") ||
                    t.startsWith("- ") || t.startsWith("* ") ||
                    orderedRegex.matches(t) || t.startsWith("|")
                ) {
                    break
                }
                paraLines.add(t)
                i++
            }
            if (paraLines.isNotEmpty()) {
                blocks.add(SwiftMarkdownBlock.Paragraph(paraLines.joinToString("\n")))
            } else {
                i++
            }
        }
        return blocks
    }

    private fun splitTableRow(row: String): List<String> {
        return row.trim().trim('|').split('|').map { it.trim() }
    }
}

@Composable
fun SwiftMarkdownRenderer(
    markdown: String,
    textColor: Color,
    isUserBubble: Boolean = false,
    onExpandCanvas: ((String, String) -> Unit)? = null
) {
    val blocks = remember(markdown) { SwiftMarkdownParser.parse(markdown) }
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var localExpandedCanvas by remember { mutableStateOf<Pair<String, String>?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is SwiftMarkdownBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 18.sp
                        2 -> 16.sp
                        else -> 14.5.sp
                    }
                    Text(
                        text = buildInlineStyledText(block.text, textColor),
                        fontSize = size,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        lineHeight = (size.value + 5).sp
                    )
                }
                is SwiftMarkdownBlock.Paragraph -> {
                    val annotated = buildInlineStyledText(block.text, textColor)
                    androidx.compose.foundation.text.ClickableText(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = textColor,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        ),
                        onClick = { offset ->
                            annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.let { ann ->
                                runCatching { uriHandler.openUri(ann.item) }
                            }
                        }
                    )
                }
                is SwiftMarkdownBlock.BulletList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEachIndexed { idx, item ->
                            val bulletPrefix = if (block.ordered) "${idx + 1}." else "•"
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = bulletPrefix,
                                    color = if (isUserBubble) textColor else Color(0xFF38BDF8),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    modifier = Modifier.width(20.dp)
                                )
                                val annotated = buildInlineStyledText(item, textColor)
                                androidx.compose.foundation.text.ClickableText(
                                    text = annotated,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = textColor,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp
                                    ),
                                    modifier = Modifier.weight(1f),
                                    onClick = { offset ->
                                        annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.let { ann ->
                                            runCatching { uriHandler.openUri(ann.item) }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                is SwiftMarkdownBlock.CodeCanvas -> {
                    SwiftCanvasCard(
                        label = block.label,
                        content = block.code,
                        onCopy = {
                            clipboard.setText(AnnotatedString(block.code))
                        },
                        onExpand = {
                            if (onExpandCanvas != null) {
                                onExpandCanvas(block.label, block.code)
                            } else {
                                localExpandedCanvas = block.label to block.code
                            }
                        }
                    )
                }
                is SwiftMarkdownBlock.Table -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0E1117))
                            .border(1.dp, Color(0xFF2B3445), RoundedCornerShape(10.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .background(Color(0xFF171D28))
                                .padding(vertical = 6.dp)
                        ) {
                            block.headers.forEach { header ->
                                Text(
                                    text = header,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF38BDF8),
                                    modifier = Modifier
                                        .width(120.dp)
                                        .padding(horizontal = 8.dp)
                                )
                            }
                        }
                        block.rows.forEach { row ->
                            HorizontalDivider(color = Color(0xFF252D3D))
                            Row(modifier = Modifier.padding(vertical = 6.dp)) {
                                row.forEach { cell ->
                                    Text(
                                        text = cell,
                                        fontSize = 12.sp,
                                        color = Color(0xFFE2E8F0),
                                        modifier = Modifier
                                            .width(120.dp)
                                            .padding(horizontal = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    localExpandedCanvas?.let { (label, body) ->
        SwiftFullscreenCanvasDialog(
            label = label,
            content = body,
            onDismiss = { localExpandedCanvas = null }
        )
    }
}

@Composable
fun SwiftCanvasCard(
    label: String,
    content: String,
    onCopy: () -> Unit,
    onExpand: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF181A20))
            .border(1.dp, Color(0xFF2D313C), RoundedCornerShape(14.dp))
            .testTag("swift_canvas_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF22252E))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label.replaceFirstChar { it.uppercase() },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFCBD5E1)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("canvas_copy_button")
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy Canvas Content",
                        tint = Color(0xFFCBD5E1),
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onExpand,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("canvas_expand_button")
                ) {
                    Icon(
                        Icons.Default.OpenInFull,
                        contentDescription = "Expand Fullscreen Canvas",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(14.dp)
        ) {
            Text(
                text = content,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = Color(0xFFE2E8F0)
            )
        }
    }
}

@Composable
fun SwiftFullscreenCanvasDialog(
    label: String,
    content: String,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF0E1015))
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(20.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF171A21))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${label.replaceFirstChar { it.uppercase() }} · Expanded View",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Row {
                    IconButton(onClick = { clipboard.setText(AnnotatedString(content)) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = Color(0xFF38BDF8))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text(
                    text = content,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = Color(0xFFF1F5F9)
                )
            }
        }
    }
}

@Composable
fun AttributedWebImageCard(
    item: ChatImageItem,
    isBookmarked: Boolean,
    onPreview: () -> Unit,
    onBookmarkLibrary: () -> Unit,
    onSaveToAlbum: () -> Unit,
    onMoveAnywhere: () -> Unit,
    onEditImage: () -> Unit,
    cardWidthDp: Int = 260
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val modelSource: Any? = item.localCachePath?.let { File(it) }
        ?: item.localUri?.let { android.net.Uri.parse(it) }
        ?: item.thumbnailUrl
        ?: item.remoteUrl

    val domainBadge = remember(item) {
        val rawUrl = item.pageUrl ?: item.remoteUrl
        val host = rawUrl?.let {
            runCatching { java.net.URI(it).host?.removePrefix("www.") }.getOrNull()
        }
        host?.takeIf { it.isNotBlank() } ?: item.sourceName.ifBlank { if (item.isGenerated) "AI Studio" else "SWIFT" }
    }

    Column(
        modifier = Modifier
            .width(cardWidthDp.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF10131A))
            .border(1.dp, Color(0xFF283244), RoundedCornerShape(16.dp))
            .padding(8.dp)
            .testTag("attributed_image_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black)
                .clickable { onPreview() }
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(modelSource).crossfade(true).build(),
                contentDescription = item.title.ifBlank { "Image result" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Top-right Bookmark / Save to Library button (matching visual reference)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.68f))
                    .clickable { onBookmarkLibrary() }
                    .testTag("bookmark_image_library_button")
            ) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    contentDescription = "Save to Library",
                    tint = if (isBookmarked) Color(0xFF38BDF8) else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Bottom-left domain / origin pill (matching visual reference)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF12151C).copy(alpha = 0.85f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .clickable {
                        val target = item.pageUrl ?: item.remoteUrl
                        if (!target.isNullOrBlank()) runCatching { uriHandler.openUri(target) }
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = domainBadge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (item.title.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = item.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFF1F5F9),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        val attributionLine = listOfNotNull(
            item.author?.takeIf { it.isNotBlank() }?.let { "By $it" },
            item.license?.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        if (attributionLine.isNotBlank()) {
            Text(
                text = attributionLine,
                fontSize = 10.sp,
                color = Color(0xFF94A3B8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!item.pageUrl.isNullOrBlank()) {
            Text(
                text = "Open Source Page ->",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF38BDF8),
                modifier = Modifier
                    .clickable { runCatching { uriHandler.openUri(item.pageUrl) } }
                    .padding(vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            OutlinedButton(
                onClick = onSaveToAlbum,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .testTag("save_image_album_button")
            ) {
                Icon(Icons.Default.Download, contentDescription = "Save to Album", modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("Album", fontSize = 10.sp)
            }
            OutlinedButton(
                onClick = onMoveAnywhere,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .testTag("move_image_anywhere_button")
            ) {
                Icon(Icons.Default.DriveFileMove, contentDescription = "Move Anywhere", modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("Move", fontSize = 10.sp)
            }
            OutlinedButton(
                onClick = onEditImage,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .testTag("edit_image_studio_button")
            ) {
                Icon(Icons.Default.Tune, contentDescription = "Edit Image", modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("Edit", fontSize = 10.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageContextActionSheet(
    message: ChatMessage,
    onDismiss: () -> Unit,
    onBranchChat: () -> Unit,
    onRetry: () -> Unit,
    onEditUserMessage: (String) -> Unit,
    onReadAloud: () -> Unit,
    onFeedback: (String?) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isUser = message.sender == "user"
    var showEditBox by remember { mutableStateOf(false) }
    var editDraft by remember(message.id) { mutableStateOf(message.text) }
    val timeString = remember(message.timestamp) {
        SimpleDateFormat("EEE, HH:mm", Locale.getDefault()).format(Date(message.timestamp))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF171920),
        modifier = Modifier.testTag("message_context_action_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Text(
                text = timeString,
                fontSize = 11.5.sp,
                color = Color(0xFF94A3B8),
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))

            if (showEditBox) {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    label = { Text("Edit Message & Resend") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 5
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { showEditBox = false }) { Text("Cancel") }
                    Button(
                        onClick = {
                            if (editDraft.isNotBlank()) {
                                onEditUserMessage(editDraft.trim())
                                onDismiss()
                            }
                        }
                    ) {
                        Text("Save & Resend")
                    }
                }
            } else {
                ContextMenuRow(Icons.AutoMirrored.Filled.AltRoute, "Branch in new chat", "context_branch_button") {
                    onBranchChat()
                    onDismiss()
                }
                if (!isUser) {
                    ContextMenuRow(Icons.Default.Refresh, "Retry", "context_retry_button") {
                        onRetry()
                        onDismiss()
                    }
                }
                if (isUser) {
                    ContextMenuRow(Icons.Default.Edit, "Edit", "context_edit_button") {
                        showEditBox = true
                    }
                }
                ContextMenuRow(Icons.Default.ContentCopy, "Copy", "context_copy_button") {
                    clipboard.setText(AnnotatedString(message.text))
                    onDismiss()
                }
                if (!isUser) {
                    ContextMenuRow(Icons.AutoMirrored.Filled.VolumeUp, "Read Aloud", "context_read_aloud_button") {
                        onReadAloud()
                        onDismiss()
                    }
                }
                ContextMenuRow(Icons.Default.Share, "Share", "context_share_button") {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message.text)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share via"))
                    onDismiss()
                }
                if (!isUser) {
                    HorizontalDivider(color = Color(0xFF2B303C), modifier = Modifier.padding(vertical = 8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Response Feedback", fontSize = 13.sp, color = Color(0xFFCBD5E1))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = message.feedback == "up",
                                onClick = {
                                    onFeedback(if (message.feedback == "up") null else "up")
                                    onDismiss()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.ThumbUp, contentDescription = "Helpful", modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Good", fontSize = 12.sp) }
                            )
                            FilterChip(
                                selected = message.feedback == "down",
                                onClick = {
                                    onFeedback(if (message.feedback == "down") null else "down")
                                    onDismiss()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.ThumbDown, contentDescription = "Not Helpful", modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Bad", fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ContextMenuRow(
    icon: ImageVector,
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 12.dp)
            .testTag(testTag)
    ) {
        Icon(icon, contentDescription = label, tint = Color(0xFFE2E8F0), modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(14.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwiftImageEditorSheet(
    source: ChatImageItem,
    onDismiss: () -> Unit,
    onApply: (SwiftImageFilter, SwiftCropRatio, String) -> Unit
) {
    var selectedFilter by remember { mutableStateOf(SwiftImageFilter.CRISP_CONTRAST) }
    var selectedCrop by remember { mutableStateOf(SwiftCropRatio.FREE) }
    var caption by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF141821)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Text("SWIFT Non-Destructive Image Studio", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(
                "Original remains untouched — creates a separate EDITED copy saved to chat & Library.",
                fontSize = 11.5.sp,
                color = Color(0xFF94A3B8)
            )
            Spacer(modifier = Modifier.height(12.dp))

            Text("Filter", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF38BDF8))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SwiftImageFilter.entries.forEach { f ->
                    FilterChip(
                        selected = selectedFilter == f,
                        onClick = { selectedFilter = f },
                        label = { Text(f.label, fontSize = 11.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text("Aspect Crop", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF38BDF8))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SwiftCropRatio.entries.forEach { c ->
                    FilterChip(
                        selected = selectedCrop == c,
                        onClick = { selectedCrop = c },
                        label = { Text(c.label, fontSize = 11.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = caption,
                onValueChange = { caption = it },
                label = { Text("Optional Watermark / Caption Overlay") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onApply(selectedFilter, selectedCrop, caption) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("apply_image_edit_button")
                ) {
                    Text("Create Edited Copy")
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

private fun buildInlineStyledText(input: String, defaultColor: Color): AnnotatedString {
    return buildAnnotatedString {
        var idx = 0
        while (idx < input.length) {
            // [label](url)
            if (input[idx] == '[') {
                val closeBracket = input.indexOf(']', idx + 1)
                if (closeBracket > idx && closeBracket + 1 < input.length && input[closeBracket + 1] == '(') {
                    val closeParen = input.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = input.substring(idx + 1, closeBracket)
                        val url = input.substring(closeBracket + 2, closeParen)
                        pushStringAnnotation("URL", url)
                        withStyle(SpanStyle(color = Color(0xFF38BDF8), textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium)) {
                            append(label)
                        }
                        pop()
                        idx = closeParen + 1
                        continue
                    }
                }
            }
            // **bold**
            if (input.startsWith("**", idx)) {
                val end = input.indexOf("**", idx + 2)
                if (end > idx + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = defaultColor)) {
                        append(input.substring(idx + 2, end))
                    }
                    idx = end + 2
                    continue
                }
            }
            // `code`
            if (input[idx] == '`') {
                val end = input.indexOf('`', idx + 1)
                if (end > idx + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = Color(0xFF38BDF8), background = Color(0xFF1E293B))) {
                        append(" ${input.substring(idx + 1, end)} ")
                    }
                    idx = end + 1
                    continue
                }
            }
            // *italic*
            if (input[idx] == '*' && (idx + 1 >= input.length || input[idx + 1] != '*')) {
                val end = input.indexOf('*', idx + 1)
                if (end > idx + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = defaultColor)) {
                        append(input.substring(idx + 1, end))
                    }
                    idx = end + 1
                    continue
                }
            }
            withStyle(SpanStyle(color = defaultColor)) {
                append(input[idx])
            }
            idx++
        }
    }
}
