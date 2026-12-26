package dev.freefall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.freefall.android.creator.StyleCatalog
import dev.freefall.android.creator.StyleItem
import dev.freefall.android.creator.StyleSuite
import dev.freefall.android.ui.theme.FreefallColors

/**
 * Offline 116-style visual catalog (100 Lemo-Opuscar film styles + 16 animation styles).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StyleCatalogScreen(
    catalog: StyleCatalog,
    onSendToAgent: (String) -> Unit,
) {
    val palette = FreefallColors.palette
    val clipboard = LocalClipboardManager.current

    var query by remember { mutableStateOf("") }
    var selectedSuite by remember { mutableStateOf<StyleSuite?>(null) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var activeStyle by remember { mutableStateOf<StyleItem?>(null) }
    var copiedMessage by remember { mutableStateOf<String?>(null) }

    val categories = remember(selectedSuite) { catalog.categories(selectedSuite) }
    val filtered = remember(query, selectedSuite, selectedCategory) {
        catalog.filter(query = query, suite = selectedSuite, category = selectedCategory)
    }

    activeStyle?.let { style ->
        StyleDetailSheet(
            catalog = catalog,
            style = style,
            onCopyPrompt = { prompt ->
                clipboard.setText(AnnotatedString(prompt))
                copiedMessage = "Copied prompt for ${style.name}"
            },
            onSendPrompt = { prompt ->
                activeStyle = null
                onSendToAgent(prompt)
            },
            onDismiss = { activeStyle = null },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.surface),
    ) {
        // Header band
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.skyBrush)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Styles (${catalog.totalCount})",
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (palette.isDark) Color.White else palette.ink,
                )
                Text(
                    text = "${catalog.filmCount} film styles + ${catalog.animationCount} animation styles · Browse offline; video rendering runs on a host Freefall brain.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (palette.isDark) Color.White.copy(alpha = 0.85f) else palette.ink2,
                )
            }
        }

        // Search & filter controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search styles, categories, moods…", color = palette.ink2) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.ink2) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = palette.ink2)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.action,
                    unfocusedBorderColor = palette.line,
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                ),
            )

            // Suite filter row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedSuite == null,
                    onClick = {
                        selectedSuite = null
                        selectedCategory = null
                    },
                    label = { Text("All (${catalog.totalCount})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.cardOn,
                        selectedLabelColor = palette.accentText,
                    ),
                )
                FilterChip(
                    selected = selectedSuite == StyleSuite.FILM,
                    onClick = {
                        selectedSuite = StyleSuite.FILM
                        selectedCategory = null
                    },
                    label = { Text("Film (${catalog.filmCount})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.cardOn,
                        selectedLabelColor = palette.accentText,
                    ),
                )
                FilterChip(
                    selected = selectedSuite == StyleSuite.ANIMATION,
                    onClick = {
                        selectedSuite = StyleSuite.ANIMATION
                        selectedCategory = null
                    },
                    label = { Text("Animation (${catalog.animationCount})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.cardOn,
                        selectedLabelColor = palette.accentText,
                    ),
                )
            }

            // Category chips
            if (categories.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All categories", style = MaterialTheme.typography.labelSmall) },
                    )
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                            label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.cardOn,
                                selectedLabelColor = palette.accentText,
                            ),
                        )
                    }
                }
            }

            if (!copiedMessage.isNullOrBlank()) {
                Text(
                    text = copiedMessage.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.ok,
                )
            }
        }

        // Scrollable catalog list
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = "Showing ${filtered.size} style${if (filtered.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.ink2,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
            items(filtered, key = { "${it.suite.name}:${it.slug}" }) { item ->
                StyleCard(
                    item = item,
                    onClick = { activeStyle = item },
                )
            }
            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun StyleCard(
    item: StyleItem,
    onClick: () -> Unit,
) {
    val palette = FreefallColors.palette
    val suiteColor = if (item.suite == StyleSuite.FILM) palette.accentText else palette.ok
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (item.suite == StyleSuite.FILM) Icons.Rounded.Movie else Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = suiteColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = suiteColor.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = item.suite.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = suiteColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.slug,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = palette.ink2,
                )
                if (item.category.isNotBlank()) {
                    Text("·", style = MaterialTheme.typography.labelSmall, color = palette.ink2)
                    Text(
                        text = item.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accentText,
                    )
                }
            }
            if (item.tagline.isNotBlank()) {
                Text(
                    text = item.tagline,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StyleDetailSheet(
    catalog: StyleCatalog,
    style: StyleItem,
    onCopyPrompt: (String) -> Unit,
    onSendPrompt: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = FreefallColors.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var topic by remember(style.slug) { mutableStateOf("") }
    val prompt = remember(style.slug, topic) { catalog.buildPrompt(style, topic) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(style.name, style = MaterialTheme.typography.headlineSmall, color = palette.ink)
                Text(
                    text = "${style.suite.label} · ${style.category} · ${style.slug}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.accentText,
                )
            }

            if (style.description.isNotBlank()) {
                Text(style.description, style = MaterialTheme.typography.bodyMedium, color = palette.ink2)
            }

            OutlinedTextField(
                value = topic,
                onValueChange = { topic = it },
                label = { Text("Your topic") },
                placeholder = { Text("e.g. Why 6GB RAM phones can run AI locally") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.action,
                    unfocusedBorderColor = palette.line,
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                ),
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.line),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Live Prompt Preview", style = MaterialTheme.typography.labelLarge, color = palette.ink2)
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = palette.ink,
                    )
                }
            }

            Text(
                text = "Heavy video rendering runs on a host Freefall brain — keeping this APK lightweight and fast.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onCopyPrompt(prompt) },
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, palette.line),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.ink)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Prompt", color = palette.ink)
                }
                Button(
                    onClick = { onSendPrompt(prompt) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.action,
                        contentColor = palette.actionText,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Send to Agent")
                }
            }
        }
    }
}
