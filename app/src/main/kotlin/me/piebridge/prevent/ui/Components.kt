package me.piebridge.prevent.ui

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.piebridge.prevent.R

internal enum class AppFilter(@StringRes val labelRes: Int) {
    All(R.string.filter_all),
    Prevented(R.string.filter_prevented),
    Allowed(R.string.filter_allowed),
}

internal val TopSegmentedCardShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
internal val BottomSegmentedCardShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 20.dp, bottomEnd = 20.dp)

@Composable
internal fun FilterStrip(
    selected: AppFilter,
    allCount: Int,
    preventedCount: Int,
    allowedCount: Int,
    onSelect: (AppFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val counts = listOf(allCount, preventedCount, allowedCount)
    val filters = AppFilter.entries
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        filters.forEachIndexed { index, filter ->
            val isSelected = filter == selected
            ToggleButton(
                checked = isSelected,
                onCheckedChange = { if (it && !isSelected) onSelect(filter) },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    filters.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        stringResource(filter.labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        counts[index].toString(),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = LocalContentColor.current.copy(alpha = 0.78f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SearchTopBar(
    query: String,
    matchCount: Int,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    val cs = MaterialTheme.colorScheme
    val surfaces = LocalPreventSurfaces.current

    val pillColor by animateColorAsState(
        targetValue = if (focused) cs.surfaceContainerHighest else surfaces.card,
        animationSpec = motion.defaultEffectsSpec(),
        label = "searchPillBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (focused) cs.primary else surfaces.hairline,
        animationSpec = motion.defaultEffectsSpec(),
        label = "searchPillBorder",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (focused) 1.5.dp else 0.75.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "searchPillBorderWidth",
    )
    val pillCorner by animateDpAsState(
        targetValue = if (focused) 28.dp else 22.dp,
        animationSpec = motion.defaultSpatialSpec(),
        label = "searchPillCorner",
    )

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Surface(color = surfaces.canvas) {
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(pillCorner),
                color = pillColor,
                border = BorderStroke(borderWidth, borderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_arrow_back), null, tint = cs.primary)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = query.isEmpty(),
                            enter = fadeIn(motion.fastEffectsSpec()),
                            exit = fadeOut(motion.fastEffectsSpec()),
                        ) {
                            Text(
                                stringResource(R.string.search_apps),
                                style = MaterialTheme.typography.bodyLarge,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                            cursorBrush = SolidColor(cs.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onFocusChanged { focused = it.isFocused },
                        )
                    }
                    AnimatedVisibility(
                        visible = query.isNotBlank(),
                        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = cs.primaryContainer,
                            modifier = Modifier.padding(end = 2.dp),
                        ) {
                            Text(
                                matchCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = query.isNotEmpty(),
                        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        IconButton(onClick = { onQueryChange("") }, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear_search), tint = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionHeader(
    title: String,
    count: Int,
    isRunningSection: Boolean,
    expanded: Boolean,
    collapsible: Boolean,
    showActions: Boolean,
    allSelected: Boolean,
    onToggle: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val cs = MaterialTheme.colorScheme
    val surfaces = LocalPreventSurfaces.current

    val containerColor = if (isRunningSection) surfaces.sectionRunning else surfaces.sectionStopped
    val contentColor = if (isRunningSection) surfaces.sectionRunningContent else surfaces.sectionStoppedContent
    val dotColor = if (isRunningSection) cs.primary else cs.outline.copy(alpha = 0.72f)
    val badgeBg = if (isRunningSection) cs.primary else cs.surface.copy(alpha = if (surfaces.isDark) 0.42f else 0.78f)
    val badgeFg = if (isRunningSection) cs.onPrimary else contentColor

    val rotation by animateFloatAsState(if (expanded) 180f else 0f, motion.defaultSpatialSpec(), label = "chevron")
    val corner by animateDpAsState(if (expanded) 18.dp else 26.dp, motion.defaultSpatialSpec(), label = "sectionCorner")

    Surface(
        shape = RoundedCornerShape(corner),
        color = containerColor,
        border = BorderStroke(0.75.dp, surfaces.hairline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .then(if (collapsible) Modifier.clickable(onClick = onToggle) else Modifier)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(7.dp))
                Surface(shape = CircleShape, color = badgeBg) {
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                if (collapsible) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        painterResource(R.drawable.ic_expand_more),
                        null,
                        Modifier
                            .size(18.dp)
                            .rotate(rotation),
                        tint = contentColor.copy(alpha = 0.8f),
                    )
                }
            }
            if (showActions) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionActionPill(
                        label = stringResource(if (allSelected) R.string.deselect_all else R.string.select_all),
                        highlighted = allSelected,
                        contentColor = contentColor,
                        onClick = onSelectAll,
                    )
                    SectionActionPill(
                        label = stringResource(R.string.invert_selection),
                        highlighted = false,
                        contentColor = contentColor,
                        onClick = onInvert,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionActionPill(
    label: String,
    highlighted: Boolean,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val surfaces = LocalPreventSurfaces.current
    val bg = when {
        highlighted -> cs.primary.copy(alpha = if (surfaces.isDark) 0.28f else 0.16f)
        else -> cs.surface.copy(alpha = if (surfaces.isDark) 0.26f else 0.56f)
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlighted) cs.primary else contentColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
internal fun ExpressiveSwitch(checked: Boolean, enabled: Boolean = true) {
    Switch(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        thumbContent = if (checked) {
            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SwitchDefaults.IconSize)) }
        } else {
            null
        },
    )
}

@Composable
internal fun AppItem(
    app: App,
    index: Int,
    count: Int,
    model: Model,
    now: State<Long>,
    modifier: Modifier = Modifier,
) {
    val checked = model.prevents.containsKey(app.pkg)
    val surfaces = LocalPreventSurfaces.current
    SegmentedListItem(
        onClick = { model.setPrevent(app.pkg, !checked) },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = surfaces.card),
        modifier = modifier
            .fillMaxWidth()
            .semantics { role = Role.Switch },
        leadingContent = { AppIcon(app.info) },
        supportingContent = { RunningStatusLine(model.running[app.pkg], now, app.canPrevent) },
        trailingContent = { ExpressiveSwitch(checked = checked, enabled = app.canPrevent) },
    ) {
        Text(
            app.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium),
        )
    }
}

/**
 * Collapses FirstBaseline and LastBaseline to one shared line so Material 3's SegmentedListItem
 * never mistakes a single-line Row mixing body text and StatusChip for multiline (3-line, 88dp) content.
 */
private fun Modifier.singleLineBaseline(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val baseline = placeable[FirstBaseline]
    val alignmentLines: Map<AlignmentLine, Int> = if (baseline != AlignmentLine.Unspecified) {
        mapOf(FirstBaseline to baseline, LastBaseline to baseline)
    } else {
        emptyMap()
    }
    layout(placeable.width, placeable.height, alignmentLines) {
        placeable.placeRelative(0, 0)
    }
}

@Composable
private fun RunningStatusLine(status: Set<Long>?, now: State<Long>, canPrevent: Boolean) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val minLineHeight = with(LocalDensity.current) { 20.sp.toDp() }
    val rowModifier = Modifier
        .singleLineBaseline()
        .fillMaxWidth()
        .heightIn(min = minLineHeight)
    val baseStyle = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp)

    if (status == null) {
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(R.string.dead),
                style = baseStyle,
                color = cs.onSurfaceVariant.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!canPrevent) {
                StatusChip(
                    label = stringResource(R.string.protected_app),
                    containerColor = cs.surfaceContainerHighest,
                    contentColor = cs.onSurfaceVariant,
                )
            }
        }
        return
    }
    // Only running apps read the 1-second ticker so stopped rows skip unnecessary recompositions.
    val info = Model.describeRunning(context, status, now.value) ?: return
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (info.summary.isNotEmpty()) {
            Text(
                info.summary,
                style = baseStyle.copy(
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        info.tags.forEach { tagRes ->
            StatusChip(
                label = stringResource(tagRes),
                containerColor = cs.tertiaryContainer,
                contentColor = cs.onTertiaryContainer,
            )
        }
        if (!canPrevent && info.tags.isEmpty()) {
            StatusChip(
                label = stringResource(R.string.protected_app),
                containerColor = cs.surfaceContainerHighest,
                contentColor = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusChip(label: String, containerColor: Color, contentColor: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(containerColor)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = contentColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun SettingIconBadge(@DrawableRes iconRes: Int, modifier: Modifier = Modifier) {
    val surfaces = LocalPreventSurfaces.current
    Box(
        modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(surfaces.iconBadge),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            tint = surfaces.iconBadgeContent,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun SectionLabel(@StringRes textRes: Int) {
    Text(
        stringResource(textRes),
        modifier = Modifier.padding(start = 12.dp, top = 22.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun RebootCard(onReboot: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.tertiaryContainer,
        contentColor = cs.onTertiaryContainer,
        border = BorderStroke(0.75.dp, cs.tertiary.copy(alpha = 0.28f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(cs.tertiary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_restart), null, tint = cs.tertiary, modifier = Modifier.size(22.dp))
            }
            Text(
                stringResource(R.string.version_mismatch),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Button(
                onClick = onReboot,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.tertiary,
                    contentColor = cs.onTertiary,
                ),
            ) {
                Text(stringResource(R.string.reboot))
            }
        }
    }
}

@Composable
internal fun EmptyState(
    @DrawableRes iconRes: Int,
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = MaterialShapes.Cookie9Sided.toShape()
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = shape,
            color = cs.secondaryContainer,
            modifier = Modifier.size(80.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            FilledTonalButton(onClick = onAction, shapes = ButtonDefaults.shapes()) {
                Text(actionLabel)
            }
        }
    }
}

private object IconCache : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** Icons are decoded lazily, off the main thread, and only for visible rows. */
@Composable
internal fun AppIcon(info: ApplicationInfo) {
    val context = LocalContext.current
    val surfaces = LocalPreventSurfaces.current
    val size = with(LocalDensity.current) { 44.dp.roundToPx() }
    val icon by produceState<ImageBitmap?>(IconCache.get(info.packageName), info.packageName) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val drawable = info.loadIcon(context.packageManager)
                    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, size, size)
                    drawable.draw(Canvas(bitmap))
                    bitmap.asImageBitmap().also { IconCache.put(info.packageName, it) }
                }.getOrNull()
            }
        }
    }
    val bitmap = icon
    val shape = RoundedCornerShape(14.dp)
    if (bitmap != null) {
        Image(
            bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(44.dp)
                .clip(shape)
                .border(0.5.dp, surfaces.hairline, shape),
        )
    } else {
        Spacer(
            Modifier
                .size(44.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    }
}
