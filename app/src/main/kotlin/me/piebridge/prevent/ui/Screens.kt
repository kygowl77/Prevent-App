package me.piebridge.prevent.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.R
import me.piebridge.prevent.common.PreventIntent
import me.piebridge.prevent.common.TimeUtils

// Material 3 Expressive theme-tinted surface hierarchy (surfaces are pre-tinted in Theme.kt):
// Light: airy tinted surface canvas + ~#ECF5F8 surfaceContainerLow cards + surfaceContainerHigh chrome.
// Dark:  deep tinted surface canvas + lifted surfaceContainerHigh cards + surfaceContainer chrome.
@Composable
private fun isDarkScheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
private fun md3eCanvasColor(): Color = MaterialTheme.colorScheme.surface

@Composable
private fun md3eCardColor(): Color {
    val cs = MaterialTheme.colorScheme
    return if (isDarkScheme()) cs.surfaceContainerHigh else cs.surfaceContainerLow
}

@Composable
private fun md3eChromeColor(): Color {
    val cs = MaterialTheme.colorScheme
    return if (isDarkScheme()) cs.surfaceContainer else cs.surfaceContainerHigh
}

@Composable
private fun md3eSectionHeaderColor(): Color {
    val cs = MaterialTheme.colorScheme
    return if (isDarkScheme()) {
        lerp(cs.secondaryContainer, cs.surfaceContainerHighest, 0.45f)
    } else {
        lerp(cs.secondaryContainer, cs.primaryContainer, 0.35f)
    }
}

@Composable
internal fun PreventApp(model: Model) {
    val context = LocalContext.current
    var color by rememberSaveable { mutableIntStateOf(ThemeSettings.color(context)) }
    PreventTheme(color) {
        var settings by rememberSaveable { mutableStateOf(false) }
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = settings,
            transitionSpec = {
                val dir = if (targetState) 1 else -1
                (slideInHorizontally(motion.defaultSpatialSpec()) { it * dir / 4 } + fadeIn(motion.defaultEffectsSpec()))
                    .togetherWith(slideOutHorizontally(motion.defaultSpatialSpec()) { -it * dir / 4 } + fadeOut(motion.defaultEffectsSpec()))
            },
            label = "screen",
        ) { showSettings ->
            if (showSettings) {
                SettingsScreen(model, color, onColor = { color = it; ThemeSettings.setColor(context, it) }, onBack = { settings = false })
            } else {
                MainScreen(model, onSettings = { settings = true })
            }
        }
        BackHandler(settings) { settings = false }
    }
}

// ---------------------------------------------------------------- main

@Composable
private fun MainScreen(model: Model, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pager = rememberPagerState { 2 }
    var reboot by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val now = remember { mutableLongStateOf(TimeUtils.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now.longValue = TimeUtils.now()
        }
    }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val closeSearch = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        searching = false
        query = ""
    }
    BackHandler(searching) { closeSearch() }

    val canvasColor = md3eCanvasColor()
    val cardColor = md3eCardColor()
    val chromeColor = md3eChromeColor()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = canvasColor,
        topBar = {
            val motion = MaterialTheme.motionScheme
            // Continuous canvas-colored wrapper prevents any unpainted black gap during topBar height/IME transitions.
            Surface(color = canvasColor, modifier = Modifier.fillMaxWidth()) {
                AnimatedContent(
                    targetState = searching,
                    transitionSpec = {
                        (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f))
                            .togetherWith(fadeOut(motion.fastEffectsSpec()))
                            .using(SizeTransform(clip = true) { _, _ -> motion.defaultSpatialSpec() })
                    },
                    label = "topBarSearch",
                ) { isSearching ->
                    if (isSearching) {
                        SearchTopBar(
                            query = query,
                            onQueryChange = { query = it },
                            onClose = closeSearch,
                            canvasColor = canvasColor,
                            cardColor = cardColor,
                        )
                    } else {
                        LargeFlexibleTopAppBar(
                            title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold) },
                            subtitle = { Text(stringResource(R.string.prevent_list) + " · " + model.prevents.size) },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = canvasColor,
                                scrolledContainerColor = chromeColor,
                            ),
                            actions = {
                                FilledTonalIconButton(onClick = { searching = true }, shapes = IconButtonDefaults.shapes()) {
                                    Icon(painterResource(R.drawable.ic_search), stringResource(R.string.search_apps))
                                }
                                Spacer(Modifier.width(4.dp))
                                FilledTonalIconButton(onClick = onSettings, shapes = IconButtonDefaults.shapes()) {
                                    Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                                }
                                Spacer(Modifier.width(8.dp))
                            },
                            scrollBehavior = scroll,
                        )
                    }
                }
            }
        },
        bottomBar = {
            ShortNavigationBar(containerColor = chromeColor) {
                listOf(R.string.title_user_app to R.drawable.ic_user, R.string.title_system_app to R.drawable.ic_android)
                    .forEachIndexed { page, (label, icon) ->
                        ShortNavigationBarItem(
                            selected = pager.currentPage == page,
                            onClick = { scope.launch { pager.animateScrollToPage(page) } },
                            icon = { Icon(painterResource(icon), null) },
                            label = { Text(stringResource(label)) },
                        )
                    }
            }
        },
    ) { padding ->
        when (val status = model.status) {
            Model.Status.Loading -> Column(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ContainedLoadingIndicator(Modifier.size(72.dp))
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.retrieving), style = MaterialTheme.typography.bodyLarge)
            }
            is Model.Status.Disabled -> DisabledDialog(status.message)
            Model.Status.Ready -> HorizontalPager(pager, Modifier.padding(padding), beyondViewportPageCount = 1) { page ->
                AppList(model, system = page == 1, query = query, now = now, canvasColor = canvasColor, cardColor = cardColor, onReboot = { reboot = true })
            }
        }
    }

    if (reboot) {
        AlertDialog(
            onDismissRequest = { reboot = false },
            title = { Text(stringResource(R.string.reboot)) },
            text = { Text(stringResource(R.string.are_you_sure)) },
            confirmButton = {
                TextButton(onClick = { reboot = false; model.sendSimple(PreventIntent.ACTION_REBOOT) }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { reboot = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun SearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    canvasColor: Color,
    cardColor: Color,
) {
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    val cs = MaterialTheme.colorScheme
    val pillColor by animateColorAsState(
        targetValue = if (focused) cs.surfaceContainerHighest else cardColor,
        animationSpec = motion.defaultEffectsSpec(),
        label = "searchPillBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (focused) cs.primary else cs.outlineVariant,
        animationSpec = motion.defaultEffectsSpec(),
        label = "searchPillBorder",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (focused) 1.5.dp else 0.75.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "searchPillBorderWidth",
    )
    val pillCorner by animateDpAsState(
        targetValue = if (focused) 28.dp else 20.dp,
        animationSpec = motion.defaultSpatialSpec(),
        label = "searchPillCorner",
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Surface(color = canvasColor) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Surface(
                shape = RoundedCornerShape(pillCorner),
                color = pillColor,
                border = BorderStroke(borderWidth, borderColor),
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 4.dp),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onFocusChanged { focused = it.isFocused },
                        )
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
private fun DisabledDialog(message: String) {
    val activity = LocalContext.current as Activity
    AlertDialog(
        onDismissRequest = { activity.finish() },
        icon = { Image(painterResource(R.mipmap.ic_launcher), null, Modifier.size(48.dp)) },
        title = { Text(stringResource(R.string.app_name) + " (" + BuildConfig.VERSION_NAME + ")") },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = {
                if (message == activity.getString(R.string.install_internal)) {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
                }
                activity.finish()
            }) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

private data class PendingSystemBatch(val titleRes: Int, val toEnable: List<String>, val toDisable: List<String>)

@Composable
private fun AppList(
    model: Model,
    system: Boolean,
    query: String,
    now: State<Long>,
    canvasColor: Color,
    cardColor: Color,
    onReboot: () -> Unit,
) {
    val trimmed = query.trim()
    val apps by remember(system, trimmed) {
        derivedStateOf {
            model.apps.filter {
                it.system == system &&
                    (trimmed.isEmpty() || it.label.contains(trimmed, ignoreCase = true) || it.pkg.contains(trimmed, ignoreCase = true))
            }
        }
    }
    val groups by remember(system, trimmed) { derivedStateOf { apps.partition { model.running.containsKey(it.pkg) } } }
    var showRunning by rememberSaveable { mutableStateOf(true) }
    var showStopped by rememberSaveable { mutableStateOf(true) }
    var pendingSystemBatch by remember { mutableStateOf<PendingSystemBatch?>(null) }
    val version = model.frameworkVersion
    val mismatch = !version.isNullOrEmpty() && !version.equals(BuildConfig.VERSION_NAME, ignoreCase = true)
    val state = rememberPullToRefreshState()
    val handleSectionSelect = { sectionApps: List<App>, allSelected: Boolean ->
        val preventable = sectionApps.filter { it.canPrevent }.map { it.pkg }
        if (allSelected) {
            model.setPreventBatch(preventable, prevent = false)
        } else {
            val toEnable = preventable.filterNot { model.prevents.containsKey(it) }
            if (system && toEnable.isNotEmpty()) {
                pendingSystemBatch = PendingSystemBatch(R.string.select_all, toEnable, emptyList())
            } else {
                model.setPreventBatch(toEnable, prevent = true)
            }
        }
    }
    val handleSectionInvert = { sectionApps: List<App> ->
        val preventable = sectionApps.filter { it.canPrevent }.map { it.pkg }
        val (toDisable, toEnable) = preventable.partition { model.prevents.containsKey(it) }
        if (system && toEnable.isNotEmpty()) {
            pendingSystemBatch = PendingSystemBatch(R.string.invert_selection, toEnable, toDisable)
        } else {
            model.updatePreventBatch(toEnable, toDisable)
        }
    }
    PullToRefreshBox(
        isRefreshing = model.refreshing,
        onRefresh = { model.refresh() },
        state = state,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(state = state, isRefreshing = model.refreshing, modifier = Modifier.align(Alignment.TopCenter))
        },
    ) {
        if (trimmed.isNotEmpty() && apps.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.no_matching_apps),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                if (mismatch) item("reboot") { RebootCard(onReboot, Modifier.padding(horizontal = 16.dp).animateItem()) }
                if (trimmed.isEmpty() || groups.first.isNotEmpty()) {
                    section(
                        "running",
                        R.string.running,
                        groups.first,
                        showRunning || trimmed.isNotEmpty(),
                        { showRunning = !showRunning },
                        handleSectionSelect,
                        handleSectionInvert,
                        model,
                        now,
                        canvasColor,
                        cardColor,
                    )
                }
                if (trimmed.isEmpty() || groups.second.isNotEmpty()) {
                    section(
                        "stopped",
                        R.string.dead,
                        groups.second,
                        showStopped || trimmed.isNotEmpty(),
                        { showStopped = !showStopped },
                        handleSectionSelect,
                        handleSectionInvert,
                        model,
                        now,
                        canvasColor,
                        cardColor,
                    )
                }
            }
        }
    }
    pendingSystemBatch?.let { batch ->
        AlertDialog(
            onDismissRequest = { pendingSystemBatch = null },
            title = { Text(stringResource(batch.titleRes)) },
            text = { Text(stringResource(R.string.select_all_system_confirm, batch.toEnable.size)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingSystemBatch = null
                    model.updatePreventBatch(batch.toEnable, batch.toDisable)
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingSystemBatch = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

private fun LazyListScope.section(
    key: String,
    title: Int,
    apps: List<App>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelectSection: (List<App>, Boolean) -> Unit,
    onInvertSection: (List<App>) -> Unit,
    model: Model,
    now: State<Long>,
    canvasColor: Color,
    cardColor: Color,
) {
    stickyHeader(key = key) {
        val preventable = apps.filter { it.canPrevent }
        val allSelected = preventable.isNotEmpty() && preventable.all { model.prevents.containsKey(it.pkg) }
        // Edge-to-edge canvas mask keeps scrolling cards from peeking behind the pinned rounded pill.
        Box(Modifier.fillMaxWidth().background(canvasColor).padding(horizontal = 16.dp, vertical = 6.dp)) {
            SectionHeader(
                title = stringResource(title),
                count = apps.size,
                expanded = expanded,
                showSelectAll = preventable.isNotEmpty(),
                allSelected = allSelected,
                onToggle = onToggle,
                onSelectAll = { onSelectSection(apps, allSelected) },
                onInvert = { onInvertSection(apps) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (expanded) {
        itemsIndexed(apps, key = { _, app -> app.pkg }) { index, app ->
            AppItem(app, index, apps.size, model, now, cardColor, Modifier.padding(horizontal = 16.dp).animateItem())
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    showSelectAll: Boolean,
    allSelected: Boolean,
    onToggle: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
    modifier: Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val cs = MaterialTheme.colorScheme
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, motion.defaultSpatialSpec(), label = "chevron")
    val corner by animateDpAsState(if (expanded) 18.dp else 26.dp, motion.defaultSpatialSpec(), label = "sectionCorner")
    Surface(
        shape = RoundedCornerShape(corner),
        color = md3eSectionHeaderColor(),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).clip(CircleShape).clickable(onClick = onToggle).padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_expand_more),
                    null,
                    Modifier.size(20.dp).rotate(rotation),
                    tint = cs.onSecondaryContainer,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Surface(shape = CircleShape, color = cs.primary) {
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (showSelectAll) {
                TextButton(
                    onClick = onSelectAll,
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.onSecondaryContainer),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all), maxLines = 1, fontWeight = FontWeight.Medium)
                }
                TextButton(
                    onClick = onInvert,
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.onSecondaryContainer),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.invert_selection), maxLines = 1, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun ExpressiveSwitch(checked: Boolean) {
    Switch(
        checked = checked,
        onCheckedChange = null,
        thumbContent = if (checked) {
            { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SwitchDefaults.IconSize)) }
        } else {
            null
        },
    )
}

@Composable
private fun AppItem(app: App, index: Int, count: Int, model: Model, now: State<Long>, cardColor: Color, modifier: Modifier) {
    val checked = model.prevents.containsKey(app.pkg)
    SegmentedListItem(
        onClick = { model.setPrevent(app.pkg, !checked) },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = cardColor),
        modifier = modifier.semantics { role = Role.Switch },
        leadingContent = { AppIcon(app.info) },
        supportingContent = { StatusText(model.running[app.pkg], now) },
        trailingContent = { ExpressiveSwitch(checked) },
    ) {
        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StatusText(status: Set<Long>?, now: State<Long>) {
    val context = LocalContext.current
    val isRunning = status != null
    // only running apps show elapsed times, so only they read the ticker
    Text(
        Model.format(context, status, if (isRunning) now.value else 0),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun RebootCard(onReboot: () -> Unit, modifier: Modifier) {
    ElevatedCard(modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.version_mismatch), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            FilledTonalButton(onClick = onReboot, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.reboot)) }
        }
    }
}

private object IconCache : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** Icons are decoded lazily, off the main thread, and only for visible rows. */
@Composable
private fun AppIcon(info: ApplicationInfo) {
    val context = LocalContext.current
    val size = with(LocalDensity.current) { 40.dp.roundToPx() }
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
    val shape = RoundedCornerShape(12.dp)
    if (bitmap != null) {
        Image(bitmap, null, Modifier.size(40.dp).clip(shape))
    } else {
        Spacer(Modifier.size(40.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

// ---------------------------------------------------------------- settings

private val PREVENT_SWITCHES = listOf(
    PreventIntent.KEY_DESTROY_PROCESSES to (R.string.destroy_processes to R.string.destroy_processes_summary),
    PreventIntent.KEY_BACKUP_PREVENT_LIST to (R.string.backup to R.string.backup_prevent_list),
    PreventIntent.KEY_AUTO_PREVENT to (R.string.auto_prevent to R.string.auto_update_prevent),
    PreventIntent.KEY_FORCE_STOP_TIMEOUT to (R.string.force_stop_label to 0),
    PreventIntent.KEY_ALLOW_EMPTY_SENDER to (R.string.allow_empty_sender to R.string.allow_empty_sender_in_service),
    PreventIntent.KEY_OPTIMIZE_AUDIO to (R.string.optimize_audio to R.string.optimize_audio_focused_app),
    PreventIntent.KEY_OPTIMIZE_VPN to (R.string.optimize_vpn to R.string.optimize_vpn_established_app),
)

private val TopSegmentedCardShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
private val BottomSegmentedCardShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 20.dp, bottomEnd = 20.dp)

@Composable
private fun SettingsScreen(model: Model, color: Int, onColor: (Int) -> Unit, onBack: () -> Unit) {
    val activity = LocalContext.current as Activity
    val prefs = remember { activity.prefs() }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val onChanged = { key: String ->
        model.pushConfiguration()
        if (key == PreventIntent.KEY_BACKUP_PREVENT_LIST) model.backupIfNeeded()
    }
    val canvasColor = md3eCanvasColor()
    val cardColor = md3eCardColor()
    val chromeColor = md3eChromeColor()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = canvasColor,
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.settings), fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = canvasColor,
                    scrolledContainerColor = chromeColor,
                ),
                navigationIcon = {
                    Box(Modifier.padding(start = 8.dp)) {
                        FilledTonalIconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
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
                start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item { Title(R.string.appearance) }
            item {
                var mode by remember { mutableIntStateOf(ThemeSettings.mode(activity)) }
                Surface(shape = TopSegmentedCardShape, color = cardColor, modifier = Modifier.fillMaxWidth()) {
                    ThemeMode(mode) {
                        mode = it
                        ThemeSettings.setMode(activity, it)
                    }
                }
            }
            item {
                Surface(shape = BottomSegmentedCardShape, color = cardColor, modifier = Modifier.fillMaxWidth()) {
                    ThemeColor(color, onColor)
                }
            }
            item { Title(R.string.prevent_list) }
            itemsIndexed(PREVENT_SWITCHES) { index, (key, texts) ->
                val shapes = ListItemDefaults.segmentedShapes(index, PREVENT_SWITCHES.size)
                if (key == PreventIntent.KEY_FORCE_STOP_TIMEOUT) {
                    ForceStopItem(prefs, shapes, cardColor, onChanged)
                } else {
                    var checked by remember { mutableStateOf(prefs.bool(key)) }
                    SegmentedListItem(
                        onClick = {
                            val next = !checked
                            checked = next
                            prefs.edit().putBoolean(key, next).apply()
                            onChanged(key)
                        },
                        shapes = shapes,
                        colors = ListItemDefaults.segmentedColors(containerColor = cardColor),
                        modifier = Modifier.semantics { role = Role.Switch },
                        supportingContent = { Text(stringResource(texts.second)) },
                        trailingContent = { ExpressiveSwitch(checked) },
                    ) { Text(stringResource(texts.first), fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

@Composable
private fun Title(text: Int) {
    Text(
        stringResource(text),
        Modifier.padding(start = 12.dp, top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** Connected button group: follow system / light / dark. */
@Composable
private fun ThemeMode(mode: Int, onMode: (Int) -> Unit) {
    val labels = listOf(R.string.theme_auto, R.string.theme_light, R.string.theme_dark)
    Column(Modifier.padding(16.dp)) {
        Text(stringResource(R.string.dark_theme), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            labels.forEachIndexed { i, label ->
                ToggleButton(
                    checked = mode == i,
                    onCheckedChange = { if (it && mode != i) onMode(i) },
                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                    shapes = when (i) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                ) { Text(stringResource(label), maxLines = 1) }
            }
        }
    }
}

private val RAINBOW = listOf(Color(0xFFEA4335), Color(0xFFFBBC04), Color(0xFF34A853), Color(0xFF4285F4), Color(0xFFA142F4), Color(0xFFEA4335))

/** Seed color swatches; the first one is dynamic color (12+) or wallpaper color (10/11). */
@Composable
private fun ThemeColor(selected: Int, onSelect: (Int) -> Unit) {
    val dynamicLabel = stringResource(if (ThemeSettings.hasMonet) R.string.color_dynamic else R.string.color_wallpaper)
    Column(Modifier.padding(vertical = 16.dp)) {
        Text(stringResource(R.string.theme_color), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(listOf(0) + ThemeSettings.SEEDS) { seed ->
                val isSelected = seed == selected
                val shape = if (isSelected) MaterialShapes.Cookie9Sided.toShape() else CircleShape
                val fill = if (seed == 0) Modifier.background(Brush.sweepGradient(RAINBOW), shape) else Modifier.background(Color(seed), shape)
                Box(
                    Modifier.size(48.dp).clip(shape).then(fill)
                        .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(seed) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) Icon(painterResource(R.drawable.ic_check), if (seed == 0) dynamicLabel else null, tint = Color.White)
                }
            }
        }
        Text(
            if (selected == 0) dynamicLabel else "#%06X".format(selected and 0xFFFFFF),
            Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ForceStopItem(
    prefs: android.content.SharedPreferences,
    shapes: androidx.compose.material3.ListItemShapes,
    cardColor: Color,
    onChanged: (String) -> Unit,
) {
    val values = stringArrayResource(R.array.force_stop_values)
    val entries = stringArrayResource(R.array.force_stop_entries)
    var timeout by remember { mutableLongStateOf(prefs.forceStopTimeout) }
    var open by remember { mutableStateOf(false) }
    val index = values.indexOf(timeout.toString()).coerceAtLeast(0)
    SegmentedListItem(
        onClick = { open = true },
        shapes = shapes,
        colors = ListItemDefaults.segmentedColors(containerColor = cardColor),
        supportingContent = { Text(if (index == 0) entries[0] else stringResource(R.string.force_stop_summary, entries[index])) },
    ) { Text(stringResource(R.string.force_stop_label), fontWeight = FontWeight.Medium) }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.force_stop_label)) },
            text = {
                Column {
                    entries.forEachIndexed { i, entry ->
                        Row(
                            Modifier.fillMaxWidth().clip(CircleShape)
                                .selectable(selected = i == index, role = Role.RadioButton) {
                                    timeout = values[i].toLong()
                                    prefs.edit().putString(PreventIntent.KEY_FORCE_STOP_TIMEOUT, values[i]).apply()
                                    onChanged(PreventIntent.KEY_FORCE_STOP_TIMEOUT)
                                    open = false
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = i == index, onClick = null)
                            Text(entry, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
