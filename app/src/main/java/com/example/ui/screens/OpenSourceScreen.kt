package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.OpenSourceCatalogSummary
import com.example.data.OpenSourceRepository
import com.example.data.SourceFileEntry
import com.example.ui.components.CodeViewerPane
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch

@Composable
fun OpenSourceScreen(
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var catalog by remember { mutableStateOf<OpenSourceCatalogSummary?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    var selectedFile by remember { mutableStateOf<SourceFileEntry?>(null) }
    var selectedFileContent by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }
    var licenseText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        catalog = OpenSourceRepository.loadCatalog(context)
    }

    LaunchedEffect(selectedFile?.path) {
        val file = selectedFile
        if (file == null) {
            selectedFileContent = null
        } else {
            selectedFileContent = null
            selectedFileContent = OpenSourceRepository.readSourceFile(context, file.path)
        }
    }

    LaunchedEffect(showLicenseDialog) {
        if (showLicenseDialog && licenseText == null) {
            licenseText = OpenSourceRepository.readLicense(context)
        }
    }

    val filteredFiles by remember(catalog, searchQuery, selectedCategory) {
        derivedStateOf {
            val all = catalog?.entries.orEmpty()
            val query = searchQuery.trim()
            all.filter { entry ->
                val matchesCat = selectedCategory == "All" || entry.category == selectedCategory
                val matchesQuery = query.isEmpty() ||
                    entry.name.contains(query, ignoreCase = true) ||
                    entry.path.contains(query, ignoreCase = true) ||
                    entry.category.contains(query, ignoreCase = true)
                matchesCat && matchesQuery
            }
        }
    }

    fun exportAllAsZip() {
        val entries = catalog?.entries.orEmpty()
        if (entries.isEmpty() || isExporting) return
        isExporting = true
        scope.launch {
            runCatching {
                val zip = OpenSourceRepository.exportSourceZip(context, entries)
                OpenSourceRepository.shareZipFile(context, zip)
            }.onFailure { err ->
                onShowToast(err.localizedMessage ?: "Failed to export source ZIP.")
            }
            isExporting = false
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.20f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    )
                )
            ),
    ) {
        val twoPane = maxWidth >= 840.dp

        // Compact mode: Back closes the active code viewer before popping to the Live tab.
        BackHandler(enabled = !twoPane && selectedFile != null) {
            selectedFile = null
        }

        if (!twoPane && selectedFile != null) {
            val active = selectedFile!!
            CodeViewerPane(
                entry = active,
                content = selectedFileContent,
                showBackButton = true,
                onBack = { selectedFile = null },
                onCopyFile = { text ->
                    clipboard.setText(AnnotatedString(text))
                    onShowToast("Copied ${active.name}")
                },
                onShareFile = { text ->
                    OpenSourceRepository.shareTextFile(context, active, text)
                },
            )
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                SourceFileBrowserPane(
                    catalog = catalog,
                    filteredFiles = filteredFiles,
                    searchQuery = searchQuery,
                    selectedCategory = selectedCategory,
                    selectedPath = selectedFile?.path,
                    isExporting = isExporting,
                    onSearchChanged = { searchQuery = it },
                    onCategorySelected = { selectedCategory = it },
                    onFileSelected = { selectedFile = it },
                    onViewLicense = { showLicenseDialog = true },
                    onExportZip = { exportAllAsZip() },
                    modifier = if (twoPane) {
                        Modifier
                            .width(380.dp)
                            .fillMaxHeight()
                    } else {
                        Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp)
                    },
                )

                if (twoPane) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        val active = selectedFile
                        if (active != null) {
                            CodeViewerPane(
                                entry = active,
                                content = selectedFileContent,
                                showBackButton = false,
                                onBack = {},
                                onCopyFile = { text ->
                                    clipboard.setText(AnnotatedString(text))
                                    onShowToast("Copied ${active.name}")
                                },
                                onShareFile = { text ->
                                    OpenSourceRepository.shareTextFile(context, active, text)
                                },
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Code,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                    modifier = Modifier.size(48.dp),
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Select a file to inspect its code",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLicenseDialog) {
        AlertDialog(
            onDismissRequest = { showLicenseDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Gavel,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text("MIT Open Source License") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = licenseText ?: "Loading license…",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        licenseText?.let {
                            clipboard.setText(AnnotatedString(it))
                            onShowToast("MIT License copied")
                        }
                    },
                    enabled = licenseText != null,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLicenseDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
private fun SourceFileBrowserPane(
    catalog: OpenSourceCatalogSummary?,
    filteredFiles: List<SourceFileEntry>,
    searchQuery: String,
    selectedCategory: String,
    selectedPath: String?,
    isExporting: Boolean,
    onSearchChanged: (String) -> Unit,
    onCategorySelected: (String) -> Unit,
    onFileSelected: (SourceFileEntry) -> Unit,
    onViewLicense: () -> Unit,
    onExportZip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Open Source",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                    ) {
                        Text(
                            text = "MIT LICENSE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = "Browse, copy, or export the full SubGlass codebase",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Open Source Stats & Export Hero Card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatMetric(
                            label = "FILES",
                            value = catalog?.entries?.size?.toString() ?: "—",
                        )
                        StatMetric(
                            label = "LINES",
                            value = catalog?.totalLines?.toString() ?: "—",
                        )
                        StatMetric(
                            label = "SIZE",
                            value = catalog?.let { OpenSourceRepository.formatBytes(it.totalBytes) } ?: "—",
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onExportZip,
                            enabled = !isExporting && (catalog?.entries?.isNotEmpty() == true),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("export_source_zip_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            if (isExporting) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.FolderZip,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export ZIP", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onViewLicense,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("view_license_button"),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Gavel,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("MIT License", maxLines = 1)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = "Private configs (google-services.json, .env, keystores) are excluded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Search files
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChanged,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                    )
                },
                placeholder = {
                    Text("Search Kotlin, XML, or Gradle files…")
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("source_search_input"),
            )
        }

        // Category Filter Chips
        if (catalog != null && catalog.categories.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(catalog.categories) { category ->
                        val selected = category == selectedCategory
                        FilterChip(
                            selected = selected,
                            onClick = { onCategorySelected(category) },
                            label = { Text(category) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("source_filter_${category.lowercase()}"),
                        )
                    }
                }
            }
        }

        if (catalog == null) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        } else if (filteredFiles.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = "No source files match \"$searchQuery\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(
                items = filteredFiles,
                key = { it.path },
            ) { entry ->
                SourceFileRowCard(
                    entry = entry,
                    selected = entry.path == selectedPath,
                    onClick = { onFileSelected(entry) },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun StatMetric(
    label: String,
    value: String,
) {
    Column {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SourceFileRowCard(
    entry: SourceFileEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val badgeLabel = when (entry.language) {
        "kotlin" -> "KT"
        "kts" -> "KTS"
        "xml" -> "XML"
        "toml" -> "TOML"
        "license" -> "MIT"
        else -> "TXT"
    }
    val badgeContainer = when (entry.language) {
        "kotlin", "kts" -> MaterialTheme.colorScheme.primaryContainer
        "xml" -> MaterialTheme.colorScheme.secondaryContainer
        "license" -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val badgeTint = when (entry.language) {
        "kotlin", "kts" -> MaterialTheme.colorScheme.primary
        "xml" -> MaterialTheme.colorScheme.secondary
        "license" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(15.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (selected) 1.dp else 0.75.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .clickable(onClick = onClick)
            .testTag("source_file_${entry.name}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(badgeContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = badgeTint,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.path,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${entry.lines}L",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = OpenSourceRepository.formatBytes(entry.bytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
