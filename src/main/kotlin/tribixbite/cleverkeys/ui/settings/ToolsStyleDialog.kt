package tribixbite.cleverkeys.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tribixbite.cleverkeys.DirectBootAwarePreferences
import tribixbite.cleverkeys.MoreToolsPanel
import tribixbite.cleverkeys.MoreToolsPanelStyle
import tribixbite.cleverkeys.R

/** Load the persisted Tools panel style from DirectBootAwarePreferences. */
internal fun loadToolsPanelStyle(context: Context): MoreToolsPanelStyle {
    val prefs = DirectBootAwarePreferences.get_shared_preferences(context)
    return MoreToolsPanelStyle.parse(prefs.getString(MoreToolsPanelStyle.PREF_KEY, null))
}

/** Persist the Tools panel style immediately so the live keyboard uses it on next open. */
internal fun saveToolsPanelStyle(context: Context, style: MoreToolsPanelStyle) {
    val prefs = DirectBootAwarePreferences.get_shared_preferences(context)
    prefs.edit().putString(MoreToolsPanelStyle.PREF_KEY, style.serialize()).apply()
}

/** Short human-readable summary shown on the Toolbar settings card. */
@Composable
internal fun toolsStyleSummary(style: MoreToolsPanelStyle): String {
    val preset = style.matchingPreset()
    val shapeName = preset?.let { presetLabel(it) } ?: shapeLabel(style.shape)
    val accentName = accentLabel(style.accent)
    // The count word lives in a translated <plurals>: a literal "cols" here stayed English on
    // every locale and ignored the plural rules of cs/pl/ru/uk/lv.
    return pluralStringResource(
        R.plurals.tools_style_summary,
        style.effectiveColumns,
        shapeName,
        style.effectiveColumns,
        accentName,
    )
}

/**
 * Interactive visual designer for the keyboard Tools panel.
 *
 * Features a sticky live preview at the top (with Dark/Light surface toggle and tappable
 * switches), 1-tap presets, and granular controls for shape, columns, accent color, surface
 * treatment, corner radius, size, labels, active dot badge, and section grouping.
 */
@Composable
internal fun ToolsStyleDialog(
    initialStyle: MoreToolsPanelStyle,
    onStyleChanged: (MoreToolsPanelStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var style by remember { mutableStateOf(initialStyle) }
    var darkPreview by remember { mutableStateOf(true) }
    var previewState by remember {
        mutableStateOf(
            MoreToolsPanel.State(
                incognito = true,
                floating = false,
                split = false,
                oneHanded = false,
                sound = true,
            )
        )
    }

    fun update(next: MoreToolsPanelStyle) {
        style = next
        saveToolsPanelStyle(context, next)
        onStyleChanged(next)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.tools_style_dialog_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { update(MoreToolsPanelStyle.DEFAULT) }) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.toolbar_reset_defaults))
                    }
                }

                // Live Interactive Preview (sticky above scroll area)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.tools_style_preview_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = darkPreview,
                            onClick = { darkPreview = !darkPreview },
                            label = {
                                Text(
                                    stringResource(
                                        if (darkPreview) R.string.tools_style_preview_dark
                                        else R.string.tools_style_preview_light
                                    ),
                                    fontSize = 11.sp,
                                )
                            },
                            modifier = Modifier.height(28.dp),
                        )
                    }

                    ToolsLivePreview(
                        style = style,
                        state = previewState,
                        darkSurface = darkPreview,
                        onToggle = { key ->
                            if (MoreToolsPanel.isSwitch(key)) {
                                previewState = previewState.with(key, !previewState.checked(key))
                            }
                        },
                    )
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider()

                // Scrollable controls
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 1-tap Presets
                    SectionLabel(stringResource(R.string.tools_style_presets))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val activePreset = style.matchingPreset()
                        for (preset in MoreToolsPanelStyle.Preset.values()) {
                            FilterChip(
                                selected = activePreset == preset,
                                onClick = { update(preset.style) },
                                label = { Text(presetLabel(preset)) },
                            )
                        }
                    }

                    // Shape
                    SectionLabel(stringResource(R.string.tools_style_shape))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (shape in MoreToolsPanelStyle.Shape.values()) {
                            FilterChip(
                                selected = style.shape == shape,
                                onClick = {
                                    val nextCols = if (shape == MoreToolsPanelStyle.Shape.PILLS && style.columns > 3) {
                                        2
                                    } else if (shape != MoreToolsPanelStyle.Shape.PILLS && style.columns == 2) {
                                        4
                                    } else {
                                        style.columns
                                    }
                                    update(style.copy(shape = shape, columns = nextCols))
                                },
                                label = { Text(shapeLabel(shape)) },
                            )
                        }
                    }

                    // Columns
                    SectionLabel(stringResource(R.string.tools_style_columns))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (cols in MoreToolsPanelStyle.MIN_COLUMNS..MoreToolsPanelStyle.MAX_COLUMNS) {
                            FilterChip(
                                selected = style.effectiveColumns == cols,
                                onClick = { update(style.copy(columns = cols)) },
                                label = { Text(cols.toString()) },
                            )
                        }
                    }

                    // Active Color
                    SectionLabel(stringResource(R.string.tools_style_accent))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val fallbackThemeColor = MaterialTheme.colorScheme.primary
                        for (accent in MoreToolsPanelStyle.Accent.values()) {
                            val selected = style.accent == accent
                            val dotColor = if (accent == MoreToolsPanelStyle.Accent.THEME) {
                                fallbackThemeColor
                            } else {
                                Color(accent.argb)
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { update(style.copy(accent = accent)) }
                                    .padding(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                        .then(
                                            if (selected) {
                                                Modifier.border(
                                                    2.5.dp,
                                                    MaterialTheme.colorScheme.onSurface,
                                                    CircleShape,
                                                )
                                            } else {
                                                Modifier
                                            }
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        val inkArgb = if (accent == MoreToolsPanelStyle.Accent.THEME) {
                                            0xFFFFFFFF.toInt()
                                        } else {
                                            MoreToolsPanelStyle.contrastOn(accent.argb)
                                        }
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = Color(inkArgb),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = accentLabel(accent),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }

                    // Surface (only meaningful when not MINIMAL)
                    if (style.shape != MoreToolsPanelStyle.Shape.MINIMAL) {
                        SectionLabel(stringResource(R.string.tools_style_surface))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (surface in MoreToolsPanelStyle.Surface.values()) {
                                FilterChip(
                                    selected = style.surface == surface,
                                    onClick = { update(style.copy(surface = surface)) },
                                    label = { Text(surfaceLabel(surface)) },
                                )
                            }
                        }
                    }

                    // Corners (only meaningful for CARDS / MINIMAL ripple)
                    if (style.shape == MoreToolsPanelStyle.Shape.CARDS) {
                        SectionLabel(stringResource(R.string.tools_style_corners))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (corner in MoreToolsPanelStyle.CornerStyle.values()) {
                                FilterChip(
                                    selected = style.corner == corner,
                                    onClick = { update(style.copy(corner = corner)) },
                                    label = { Text(cornerLabel(corner)) },
                                )
                            }
                        }
                    }

                    // Size / Density
                    SectionLabel(stringResource(R.string.tools_style_density))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (density in MoreToolsPanelStyle.Density.values()) {
                            FilterChip(
                                selected = style.density == density,
                                onClick = { update(style.copy(density = density)) },
                                label = { Text(densityLabel(density)) },
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                    // Toggle rows
                    StyleSwitchRow(
                        label = stringResource(R.string.tools_style_show_labels),
                        checked = style.showLabels,
                        onCheckedChange = { update(style.copy(showLabels = it)) },
                    )
                    StyleSwitchRow(
                        label = stringResource(R.string.tools_style_show_dot),
                        checked = style.showActiveDot,
                        onCheckedChange = { update(style.copy(showActiveDot = it)) },
                    )
                    StyleSwitchRow(
                        label = stringResource(R.string.tools_style_group_sections),
                        checked = style.groupSections,
                        onCheckedChange = { update(style.copy(groupSections = it)) },
                    )
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.tools_style_done),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsLivePreview(
    style: MoreToolsPanelStyle,
    state: MoreToolsPanel.State,
    darkSurface: Boolean,
    onToggle: (MoreToolsPanel.Key) -> Unit,
) {
    val fieldColor = if (darkSurface) Color(0xFF15171A) else Color(0xFFF1F3F6)
    val idleCardColor = if (darkSurface) Color(0xFF25282D) else Color(0xFFFFFFFF)
    val labelColor = if (darkSurface) Color(0xFFFFFFFF) else Color(0xFF1F242B)
    val subLabelColor = if (darkSurface) Color(0xFFA6AEB8) else Color(0xFF5F6B7A)
    val outlineColor = labelColor.copy(alpha = 0.14f)
    val dividerColor = labelColor.copy(alpha = 0.10f)
    val accentArgb = style.resolveAccentColor(
        themeEnter = if (darkSurface) 0xFF1A73E8.toInt() else 0xFF1A73E8.toInt(),
        themeActivated = if (darkSurface) 0xFF3C4043.toInt() else 0xFFD2E3FC.toInt(),
    )
    val accentColor = Color(accentArgb)
    val litInk = Color(MoreToolsPanelStyle.contrastOn(accentArgb))
    val cornerDp = if (style.corner == MoreToolsPanelStyle.CornerStyle.THEME) 8.dp else style.corner.dp.dp
    val sections = style.buildSections(state)
    val gap = when (style.effectiveColumns) {
        5 -> 4.dp
        2 -> 8.dp
        else -> 6.dp
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(fieldColor)
            .border(1.dp, outlineColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            for ((sIndex, section) in sections.withIndex()) {
                val kind = section.kind
                if (kind != null) {
                    if (sIndex > 0) {
                        HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 2.dp))
                    }
                    Text(
                        text = stringResource(
                            if (kind == MoreToolsPanelStyle.SectionKind.TOGGLES) {
                                R.string.more_tools_section_toggles
                            } else {
                                R.string.more_tools_section_shortcuts
                            }
                        ).uppercase(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = subLabelColor,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }

                // Cap preview height smoothly while showing full layout faithfully.
                for (row in section.rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        for (cell in row) {
                            if (cell == null) {
                                Spacer(modifier = Modifier.weight(1f))
                            } else {
                                PreviewTile(
                                    cell = cell,
                                    style = style,
                                    cornerDp = cornerDp,
                                    idleFill = idleCardColor,
                                    outlineColor = outlineColor,
                                    labelColor = labelColor,
                                    subLabelColor = subLabelColor,
                                    accentColor = accentColor,
                                    litInk = litInk,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onToggle(cell.key) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewTile(
    cell: MoreToolsPanel.Cell,
    style: MoreToolsPanelStyle,
    cornerDp: androidx.compose.ui.unit.Dp,
    idleFill: Color,
    outlineColor: Color,
    labelColor: Color,
    subLabelColor: Color,
    accentColor: Color,
    litInk: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val isSwitch = MoreToolsPanel.isSwitch(cell.key)
    val lit = isSwitch && cell.checked
    val iconRes = previewIconRes(cell.key)
    val labelText = stringResource(previewLabelRes(cell.key))
    val previewHeight = (style.tileHeightDp() * 0.72f).dp
    val iconSize = (style.density.iconDp * 0.76f).dp
    val fill = when {
        lit -> accentColor
        style.surface == MoreToolsPanelStyle.Surface.FLAT -> Color.Transparent
        else -> idleFill
    }
    val showOutline = !lit && style.surface == MoreToolsPanelStyle.Surface.OUTLINED
    val borderMod: (androidx.compose.ui.graphics.Shape) -> Modifier = { shape ->
        if (showOutline) Modifier.border(1.dp, outlineColor, shape) else Modifier
    }

    when (style.shape) {
        MoreToolsPanelStyle.Shape.CIRCLES -> {
            val badgeSize = (style.density.circleBadgeDp * 0.72f).dp
            Column(
                modifier = modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onClick)
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(badgeSize)
                        .clip(CircleShape)
                        .background(fill)
                        .then(borderMod(CircleShape)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = if (lit) litInk else labelColor,
                        modifier = Modifier.size(iconSize),
                    )
                    if (lit && style.showActiveDot) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(litInk)
                        )
                    }
                }
                if (style.showLabels) {
                    Text(
                        text = labelText,
                        fontSize = if (style.effectiveColumns == 5) 7.5.sp else 8.5.sp,
                        lineHeight = 9.5.sp,
                        fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal,
                        color = if (lit) accentColor else subLabelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        MoreToolsPanelStyle.Shape.PILLS -> {
            Row(
                modifier = modifier
                    .height(previewHeight)
                    .clip(RoundedCornerShape(previewHeight / 2))
                    .background(fill)
                    .then(borderMod(RoundedCornerShape(previewHeight / 2)))
                    .clickable(onClick = onClick)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = if (lit) litInk else labelColor,
                    modifier = Modifier.size(iconSize - 2.dp),
                )
                if (style.showLabels) {
                    Text(
                        text = labelText,
                        fontSize = 9.5.sp,
                        fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal,
                        color = if (lit) litInk else labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (lit && style.showActiveDot) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(litInk)
                    )
                }
            }
        }

        MoreToolsPanelStyle.Shape.MINIMAL -> {
            Column(
                modifier = modifier
                    .height(previewHeight)
                    .clip(RoundedCornerShape(cornerDp))
                    .clickable(onClick = onClick),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = if (lit) accentColor else labelColor,
                    modifier = Modifier.size(iconSize),
                )
                if (style.showLabels) {
                    Text(
                        text = labelText,
                        fontSize = if (style.effectiveColumns == 5) 7.5.sp else 8.5.sp,
                        fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal,
                        color = if (lit) accentColor else subLabelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (lit && style.showActiveDot) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                }
            }
        }

        MoreToolsPanelStyle.Shape.CARDS -> {
            val cardShape = RoundedCornerShape(cornerDp)
            Box(
                modifier = modifier
                    .height(previewHeight)
                    .clip(cardShape)
                    .background(fill)
                    .then(borderMod(cardShape))
                    .clickable(onClick = onClick)
                    .padding(horizontal = 3.dp, vertical = 2.dp),
            ) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = if (lit) litInk else labelColor,
                        modifier = Modifier.size(iconSize),
                    )
                    if (style.showLabels) {
                        Text(
                            text = labelText,
                            fontSize = if (style.effectiveColumns == 5) 7.5.sp else 8.5.sp,
                            lineHeight = 9.5.sp,
                            fontWeight = if (lit) FontWeight.Bold else FontWeight.Normal,
                            color = if (lit) litInk else subLabelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                if (lit && style.showActiveDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(3.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(litInk)
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StyleSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun presetLabel(preset: MoreToolsPanelStyle.Preset): String = stringResource(
    when (preset) {
        MoreToolsPanelStyle.Preset.CARDS -> R.string.tools_style_preset_cards
        MoreToolsPanelStyle.Preset.GBOARD -> R.string.tools_style_preset_gboard
        MoreToolsPanelStyle.Preset.LIST -> R.string.tools_style_preset_list
        MoreToolsPanelStyle.Preset.MINIMAL -> R.string.tools_style_preset_minimal
        MoreToolsPanelStyle.Preset.COMPACT -> R.string.tools_style_preset_compact
    }
)

@Composable
private fun shapeLabel(shape: MoreToolsPanelStyle.Shape): String = stringResource(
    when (shape) {
        MoreToolsPanelStyle.Shape.CARDS -> R.string.tools_style_shape_cards
        MoreToolsPanelStyle.Shape.CIRCLES -> R.string.tools_style_shape_circles
        MoreToolsPanelStyle.Shape.PILLS -> R.string.tools_style_shape_pills
        MoreToolsPanelStyle.Shape.MINIMAL -> R.string.tools_style_shape_minimal
    }
)

@Composable
private fun accentLabel(accent: MoreToolsPanelStyle.Accent): String = stringResource(
    when (accent) {
        MoreToolsPanelStyle.Accent.BLUE -> R.string.tools_style_accent_blue
        MoreToolsPanelStyle.Accent.THEME -> R.string.tools_style_accent_theme
        MoreToolsPanelStyle.Accent.TEAL -> R.string.tools_style_accent_teal
        MoreToolsPanelStyle.Accent.PURPLE -> R.string.tools_style_accent_purple
        MoreToolsPanelStyle.Accent.CORAL -> R.string.tools_style_accent_coral
        MoreToolsPanelStyle.Accent.AMBER -> R.string.tools_style_accent_amber
    }
)

@Composable
private fun surfaceLabel(surface: MoreToolsPanelStyle.Surface): String = stringResource(
    when (surface) {
        MoreToolsPanelStyle.Surface.FILLED -> R.string.tools_style_surface_filled
        MoreToolsPanelStyle.Surface.OUTLINED -> R.string.tools_style_surface_outlined
        MoreToolsPanelStyle.Surface.FLAT -> R.string.tools_style_surface_flat
    }
)

@Composable
private fun cornerLabel(corner: MoreToolsPanelStyle.CornerStyle): String = stringResource(
    when (corner) {
        MoreToolsPanelStyle.CornerStyle.THEME -> R.string.tools_style_corner_theme
        MoreToolsPanelStyle.CornerStyle.SHARP -> R.string.tools_style_corner_sharp
        MoreToolsPanelStyle.CornerStyle.ROUNDED -> R.string.tools_style_corner_rounded
        MoreToolsPanelStyle.CornerStyle.SOFT -> R.string.tools_style_corner_soft
    }
)

@Composable
private fun densityLabel(density: MoreToolsPanelStyle.Density): String = stringResource(
    when (density) {
        MoreToolsPanelStyle.Density.COMPACT -> R.string.tools_style_density_compact
        MoreToolsPanelStyle.Density.STANDARD -> R.string.tools_style_density_standard
        MoreToolsPanelStyle.Density.SPACIOUS -> R.string.tools_style_density_spacious
    }
)

private fun previewLabelRes(key: MoreToolsPanel.Key): Int = when (key) {
    MoreToolsPanel.Key.INCOGNITO -> R.string.cmd_incognito_toggle
    MoreToolsPanel.Key.FLOATING -> R.string.cmd_floating_toggle
    MoreToolsPanel.Key.SPLIT -> R.string.cmd_split_toggle
    MoreToolsPanel.Key.ONE_HANDED -> R.string.cmd_one_handed_toggle
    MoreToolsPanel.Key.SOUND -> R.string.settings_key_sound_title
    MoreToolsPanel.Key.EMOJI -> R.string.cmd_switch_emoji
    MoreToolsPanel.Key.CLIPBOARD -> R.string.cmd_switch_clipboard
    MoreToolsPanel.Key.THEME -> R.string.activities_theme_title
    MoreToolsPanel.Key.SETTINGS -> R.string.cmd_config
    MoreToolsPanel.Key.FONTS -> R.string.tool_fonts
    MoreToolsPanel.Key.TEXT_EDIT -> R.string.tool_text_edit
}

private fun previewIconRes(key: MoreToolsPanel.Key): Int = when (key) {
    MoreToolsPanel.Key.INCOGNITO -> R.drawable.ic_tool_incognito
    MoreToolsPanel.Key.FLOATING -> R.drawable.ic_tool_floating
    MoreToolsPanel.Key.SPLIT -> R.drawable.ic_tool_split
    MoreToolsPanel.Key.ONE_HANDED -> R.drawable.ic_tool_one_handed
    MoreToolsPanel.Key.SOUND -> R.drawable.ic_tool_sound
    MoreToolsPanel.Key.EMOJI -> R.drawable.ic_tool_emoji
    MoreToolsPanel.Key.CLIPBOARD -> R.drawable.ic_tool_clipboard
    MoreToolsPanel.Key.THEME -> R.drawable.ic_tool_theme
    MoreToolsPanel.Key.SETTINGS -> R.drawable.ic_tool_settings
    MoreToolsPanel.Key.FONTS -> R.drawable.ic_tool_fonts
    MoreToolsPanel.Key.TEXT_EDIT -> R.drawable.ic_tool_text_edit
}
