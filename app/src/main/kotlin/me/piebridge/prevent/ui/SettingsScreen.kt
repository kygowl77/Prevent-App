package me.piebridge.prevent.ui

import android.app.Activity
import android.content.SharedPreferences
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.R
import me.piebridge.prevent.common.PreventIntent

private data class SettingSpec(
    val key: String,
    @DrawableRes val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int = 0,
)

private val BEHAVIOR_SETTINGS = listOf(
    SettingSpec(PreventIntent.KEY_DESTROY_PROCESSES, R.drawable.ic_stop_circle, R.string.destroy_processes, R.string.destroy_processes_summary),
    SettingSpec(PreventIntent.KEY_FORCE_STOP_TIMEOUT, R.drawable.ic_timer, R.string.force_stop_label),
    SettingSpec(PreventIntent.KEY_AUTO_PREVENT, R.drawable.ic_auto_add, R.string.auto_prevent, R.string.auto_update_prevent),
    SettingSpec(PreventIntent.KEY_ALLOW_EMPTY_SENDER, R.drawable.ic_notifications_active, R.string.allow_empty_sender, R.string.allow_empty_sender_in_service),
)

private val OPTIMIZATION_SETTINGS = listOf(
    SettingSpec(PreventIntent.KEY_OPTIMIZE_AUDIO, R.drawable.ic_music_note, R.string.optimize_audio, R.string.optimize_audio_focused_app),
    SettingSpec(PreventIntent.KEY_OPTIMIZE_VPN, R.drawable.ic_vpn_key, R.string.optimize_vpn, R.string.optimize_vpn_established_app),
    SettingSpec(PreventIntent.KEY_BACKUP_PREVENT_LIST, R.drawable.ic_backup, R.string.backup, R.string.backup_prevent_list),
)

@Composable
internal fun SettingsScreen(model: Model, color: Int, onColor: (Int) -> Unit, onBack: () -> Unit) {
    val activity = LocalContext.current as Activity
    val prefs = remember { activity.prefs() }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val onChanged = { key: String ->
        model.pushConfiguration()
        if (key == PreventIntent.KEY_BACKUP_PREVENT_LIST) model.backupIfNeeded()
    }
    val surfaces = LocalPreventSurfaces.current
    val cs = MaterialTheme.colorScheme
    val fwVersion = model.frameworkVersion
    val subtitleSlot: (@Composable () -> Unit)? = if (!fwVersion.isNullOrEmpty()) {
        { Text(stringResource(R.string.settings_subtitle, fwVersion)) }
    } else {
        null
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = surfaces.canvas,
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.settings), fontWeight = FontWeight.Bold) },
                subtitle = subtitleSlot,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = surfaces.canvas,
                    scrolledContainerColor = surfaces.chrome,
                ),
                navigationIcon = {
                    Box(Modifier.padding(start = 10.dp)) {
                        FilledTonalIconButton(
                            onClick = onBack,
                            shapes = IconButtonDefaults.shapes(),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = surfaces.iconBadge,
                                contentColor = surfaces.iconBadgeContent,
                            ),
                        ) {
                            Icon(painterResource(R.drawable.ic_arrow_back), null)
                        }
                    }
                },
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item("appearanceTitle") { SectionLabel(R.string.appearance) }
            item("themeMode") {
                var mode by remember { mutableIntStateOf(ThemeSettings.mode(activity)) }
                Surface(shape = TopSegmentedCardShape, color = surfaces.card, modifier = Modifier.fillMaxWidth()) {
                    ThemeModeCard(mode) {
                        mode = it
                        ThemeSettings.setMode(activity, it)
                    }
                }
            }
            item("themeColor") {
                Surface(shape = BottomSegmentedCardShape, color = surfaces.card, modifier = Modifier.fillMaxWidth()) {
                    ThemeColorCard(color, onColor)
                }
            }

            item("behaviorTitle") { SectionLabel(R.string.settings_behavior) }
            itemsIndexed(BEHAVIOR_SETTINGS, key = { _, spec -> spec.key }) { index, spec ->
                val shapes = ListItemDefaults.segmentedShapes(index, BEHAVIOR_SETTINGS.size)
                if (spec.key == PreventIntent.KEY_FORCE_STOP_TIMEOUT) {
                    ForceStopItem(prefs, spec.iconRes, shapes, onChanged)
                } else {
                    SwitchSettingItem(prefs, spec, shapes, onChanged)
                }
            }

            item("optimizeTitle") { SectionLabel(R.string.settings_optimize) }
            itemsIndexed(OPTIMIZATION_SETTINGS, key = { _, spec -> spec.key }) { index, spec ->
                val shapes = ListItemDefaults.segmentedShapes(index, OPTIMIZATION_SETTINGS.size)
                SwitchSettingItem(prefs, spec, shapes, onChanged)
            }

            item("versionFooter") {
                val footer = buildString {
                    append(stringResource(R.string.app_name))
                    append(" v")
                    append(BuildConfig.VERSION_NAME)
                    if (!fwVersion.isNullOrEmpty() && !fwVersion.equals(BuildConfig.VERSION_NAME, ignoreCase = true)) {
                        append(" · ")
                        append(stringResource(R.string.settings_subtitle, fwVersion))
                    }
                }
                Text(
                    footer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 4.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                )
            }
        }
    }
}

@Composable
private fun SwitchSettingItem(
    prefs: SharedPreferences,
    spec: SettingSpec,
    shapes: ListItemShapes,
    onChanged: (String) -> Unit,
) {
    val surfaces = LocalPreventSurfaces.current
    var checked by remember(spec.key) { mutableStateOf(prefs.bool(spec.key)) }
    SegmentedListItem(
        onClick = {
            val next = !checked
            checked = next
            prefs.edit().putBoolean(spec.key, next).apply()
            onChanged(spec.key)
        },
        shapes = shapes,
        colors = ListItemDefaults.segmentedColors(containerColor = surfaces.card),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { role = Role.Switch },
        leadingContent = { SettingIconBadge(spec.iconRes) },
        supportingContent = { Text(stringResource(spec.summaryRes)) },
        trailingContent = { ExpressiveSwitch(checked) },
    ) {
        Text(stringResource(spec.titleRes), fontWeight = FontWeight.Medium)
    }
}

/** Connected button group: follow system / light / dark. */
@Composable
private fun ThemeModeCard(mode: Int, onMode: (Int) -> Unit) {
    val labels = listOf(R.string.theme_auto, R.string.theme_light, R.string.theme_dark)
    Column(Modifier.padding(16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 14.dp),
        ) {
            SettingIconBadge(R.drawable.ic_contrast)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.dark_theme),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            labels.forEachIndexed { i, label ->
                ToggleButton(
                    checked = mode == i,
                    onCheckedChange = { if (it && mode != i) onMode(i) },
                    modifier = Modifier
                        .weight(1f)
                        .semantics { role = Role.RadioButton },
                    shapes = when (i) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                ) {
                    Text(
                        stringResource(label),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = if (mode == i) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

private val RAINBOW = listOf(
    Color(0xFFEA4335),
    Color(0xFFFBBC04),
    Color(0xFF34A853),
    Color(0xFF4285F4),
    Color(0xFFA142F4),
    Color(0xFFEA4335),
)

/** Seed color swatches; the first one is dynamic color (12+) or wallpaper color (10/11). */
@Composable
private fun ThemeColorCard(selected: Int, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val surfaces = LocalPreventSurfaces.current
    val motion = MaterialTheme.motionScheme
    val dynamicLabel = stringResource(if (ThemeSettings.hasMonet) R.string.color_dynamic else R.string.color_wallpaper)
    val selectedName = when {
        selected == 0 -> dynamicLabel
        else -> ThemeSettings.labelResForSeed(selected)?.let { stringResource(it) } ?: "#%06X".format(selected and 0xFFFFFF)
    }

    Column(Modifier.padding(vertical = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingIconBadge(R.drawable.ic_palette)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.theme_color),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Surface(shape = CircleShape, color = cs.primaryContainer) {
                Text(
                    selectedName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(listOf(0) + ThemeSettings.SEEDS) { seed ->
                val isSelected = seed == selected
                val shape = if (isSelected) MaterialShapes.Cookie9Sided.toShape() else CircleShape
                val fill = if (seed == 0) Modifier.background(Brush.sweepGradient(RAINBOW), shape) else Modifier.background(Color(seed), shape)
                val borderModifier = if (isSelected) {
                    Modifier
                } else {
                    Modifier.border(1.dp, surfaces.hairline, shape)
                }
                Box(
                    Modifier
                        .size(50.dp)
                        .clip(shape)
                        .then(fill)
                        .then(borderModifier)
                        .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(seed) },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isSelected,
                        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_check),
                            contentDescription = if (seed == 0) dynamicLabel else null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ForceStopItem(
    prefs: SharedPreferences,
    @DrawableRes iconRes: Int,
    shapes: ListItemShapes,
    onChanged: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val surfaces = LocalPreventSurfaces.current
    val values = stringArrayResource(R.array.force_stop_values)
    val entries = stringArrayResource(R.array.force_stop_entries)
    var timeout by remember { mutableLongStateOf(prefs.forceStopTimeout) }
    var open by remember { mutableStateOf(false) }
    val index = values.indexOf(timeout.toString()).coerceAtLeast(0)

    SegmentedListItem(
        onClick = { open = true },
        shapes = shapes,
        colors = ListItemDefaults.segmentedColors(containerColor = surfaces.card),
        modifier = Modifier.fillMaxWidth(),
        leadingContent = { SettingIconBadge(iconRes) },
        supportingContent = {
            Text(if (index == 0) entries[0] else stringResource(R.string.force_stop_summary, entries[index]))
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(shape = CircleShape, color = cs.surfaceContainerHighest) {
                    Text(
                        entries[index].substringBefore('（').substringBefore('(').trim(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    ) {
        Text(stringResource(R.string.force_stop_label), fontWeight = FontWeight.Medium)
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.force_stop_label), fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    entries.forEachIndexed { i, entry ->
                        val selected = i == index
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) cs.primaryContainer.copy(alpha = 0.55f) else Color.Transparent,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .selectable(selected = selected, role = Role.RadioButton) {
                                        timeout = values[i].toLong()
                                        prefs.edit().putString(PreventIntent.KEY_FORCE_STOP_TIMEOUT, values[i]).apply()
                                        onChanged(PreventIntent.KEY_FORCE_STOP_TIMEOUT)
                                        open = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected, onClick = null)
                                Text(
                                    entry,
                                    Modifier.padding(start = 12.dp),
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) cs.onPrimaryContainer else cs.onSurface,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
