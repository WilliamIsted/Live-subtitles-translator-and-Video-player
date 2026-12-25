package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OpenSourceRepository
import com.example.data.SourceFileEntry
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun CodeViewerPane(
    entry: SourceFileEntry,
    content: String?,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onCopyFile: (String) -> Unit,
    onShareFile: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val palette = remember(colorScheme) {
        SyntaxPalette(
            plain = colorScheme.onSurface.copy(alpha = 0.92f),
            keyword = colorScheme.primary,
            string = colorScheme.tertiary,
            comment = colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            annotation = colorScheme.secondary,
            number = colorScheme.secondary.copy(alpha = 0.88f),
            tag = colorScheme.primary,
            searchHighlight = colorScheme.secondary,
            searchHighlightText = colorScheme.onSecondary,
        )
    }

    var searchOpen by remember(entry.path) { mutableStateOf(false) }
    var searchQuery by remember(entry.path) { mutableStateOf("") }
    var activeMatchIdx by remember(entry.path) { mutableIntStateOf(0) }

    val lines = remember(content) {
        content?.replace("\r\n", "\n")?.split('\n').orEmpty()
    }
    val matchingLines = remember(lines, searchQuery) {
        if (searchQuery.isBlank()) {
            emptyList()
        } else {
            lines.mapIndexedNotNull { idx, text ->
                if (text.contains(searchQuery, ignoreCase = true)) idx else null
            }
        }
    }

    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val gutterChars = remember(lines.size) { lines.size.coerceAtLeast(1).toString().length.coerceAtLeast(2) }

    var lastScrolledQuery by remember(entry.path) { mutableStateOf("") }

    LaunchedEffect(activeMatchIdx, matchingLines, searchQuery) {
        if (matchingLines.isNotEmpty()) {
            val safeIdx = activeMatchIdx.coerceIn(0, matchingLines.lastIndex)
            if (searchQuery != lastScrolledQuery) {
                lastScrolledQuery = searchQuery
                listState.scrollToItem(matchingLines[safeIdx])
            } else {
                listState.animateScrollToItem(matchingLines[safeIdx])
            }
        } else {
            lastScrolledQuery = searchQuery
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = colorScheme.surfaceContainerLowest,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Viewer Header
            Surface(
                color = colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showBackButton) {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("code_viewer_back_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back to source files",
                                )
                            }
                        } else {
                            Spacer(modifier = Modifier.width(12.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${entry.path} · ${entry.lines} lines · ${OpenSourceRepository.formatBytes(entry.bytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        IconButton(
                            onClick = {
                                searchOpen = !searchOpen
                                if (!searchOpen) searchQuery = ""
                            },
                            modifier = Modifier.testTag("code_viewer_search_toggle"),
                        ) {
                            Icon(
                                imageVector = if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = if (searchOpen) "Close in-file search" else "Search inside file",
                                tint = if (searchOpen) colorScheme.primary else colorScheme.onSurface,
                            )
                        }

                        IconButton(
                            onClick = { content?.let(onCopyFile) },
                            enabled = content != null,
                            modifier = Modifier.testTag("code_viewer_copy_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy file code",
                            )
                        }

                        IconButton(
                            onClick = { content?.let(onShareFile) },
                            enabled = content != null,
                            modifier = Modifier.testTag("code_viewer_share_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share file code",
                            )
                        }
                    }

                    AnimatedVisibility(visible = searchOpen) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 6.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = {
                                    searchQuery = it
                                    activeMatchIdx = 0
                                },
                                placeholder = {
                                    Text(
                                        text = "Find in ${entry.name}…",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colorScheme.primary,
                                    unfocusedBorderColor = colorScheme.outlineVariant,
                                    focusedContainerColor = colorScheme.surfaceContainer,
                                    unfocusedContainerColor = colorScheme.surfaceContainer,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("code_viewer_search_input"),
                            )

                            if (searchQuery.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, colorScheme.outlineVariant),
                                ) {
                                    Text(
                                        text = if (matchingLines.isEmpty()) {
                                            "0"
                                        } else {
                                            "${(activeMatchIdx % matchingLines.size) + 1}/${matchingLines.size}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (matchingLines.isNotEmpty()) {
                                            activeMatchIdx = (activeMatchIdx - 1 + matchingLines.size) % matchingLines.size
                                        }
                                    },
                                    enabled = matchingLines.isNotEmpty(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowUp,
                                        contentDescription = "Previous match",
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (matchingLines.isNotEmpty()) {
                                            activeMatchIdx = (activeMatchIdx + 1) % matchingLines.size
                                        }
                                    },
                                    enabled = matchingLines.isNotEmpty(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Next match",
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
            }

            // Code Content Area
            if (content == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(horizontalScroll),
                    contentPadding = PaddingValues(vertical = 12.dp, horizontal = 10.dp),
                ) {
                    itemsIndexed(
                        items = lines,
                        key = { index, _ -> index },
                    ) { index, lineText ->
                        val isMatchLine = searchQuery.isNotBlank() &&
                            lineText.contains(searchQuery, ignoreCase = true)
                        val highlighted = remember(lineText, entry.language, searchQuery, palette) {
                            CodeSyntaxHighlighter.highlightLine(
                                line = lineText,
                                language = entry.language,
                                palette = palette,
                                searchQuery = searchQuery,
                            )
                        }

                        Row(
                            modifier = Modifier
                                .background(
                                    if (isMatchLine) {
                                        colorScheme.primaryContainer.copy(alpha = 0.35f)
                                    } else {
                                        colorScheme.surfaceContainerLowest
                                    }
                                )
                                .padding(vertical = 1.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = (index + 1).toString().padStart(gutterChars, ' '),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = if (isMatchLine) {
                                    colorScheme.primary
                                } else {
                                    colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                },
                                textAlign = TextAlign.End,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                            Text(
                                text = highlighted,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                ),
                                softWrap = false,
                            )
                        }
                    }
                    item { Spacer(modifier = Modifier.height(24.dp)) }
                }
            }
        }
    }
}
