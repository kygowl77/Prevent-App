package me.piebridge.prevent.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.R
import me.piebridge.prevent.common.PreventIntent
import me.piebridge.prevent.common.TimeUtils

@Composable
internal fun PreventApp(model: Model) {
    val context = LocalContext.current
    var color by rememberSaveable { mutableIntStateOf(ThemeSettings.color(context)) }
    PreventTheme(color) {
        var settings by rememberSaveable { mutableStateOf(false) }
        val motion = MaterialTheme.motionScheme
        // Keep MainScreen mounted underneath so active tab, scroll offsets, filters, and collapsed states never reset.
        Box(Modifier.fillMaxSize()) {
            MainScreen(model = model, active = !settings, onSettings = { settings = true })
            androidx.compose.animation.AnimatedVisibility(
                visible = settings,
                enter = slideInHorizontally(motion.defaultSpatialSpec()) { it / 3 } + fadeIn(motion.defaultEffectsSpec()),
                exit = slideOutHorizontally(motion.defaultSpatialSpec()) { it / 3 } + fadeOut(motion.defaultEffectsSpec()),
            ) {
                SettingsScreen(
                    model = model,
                    color = color,
                    onColor = {
                        color = it
                        ThemeSettings.setColor(context, it)
                    },
                    onBack = { settings = false },
                )
            }
        }
        BackHandler(settings) { settings = false }
    }
}

@Composable
private fun MainScreen(model: Model, active: Boolean, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pager = rememberPagerState { 2 }
    var reboot by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val now = remember { mutableLongStateOf(TimeUtils.now()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        now.longValue = TimeUtils.now()
        while (true) {
            delay(1000)
            now.longValue = TimeUtils.now()
        }
    }
    LaunchedEffect(pager.settledPage) {
        model.syncPinnedOrder()
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val closeSearch = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        searching = false
        query = ""
        model.syncPinnedOrder()
    }
    BackHandler(searching) { closeSearch() }

    val surfaces = LocalPreventSurfaces.current
    val trimmed = query.trim()
    val activePageMatchCount by remember(pager.currentPage, trimmed) {
        derivedStateOf {
            if (trimmed.isEmpty()) 0
            else {
                val isSystemPage = pager.currentPage == 1
                model.apps.count {
                    it.system == isSystemPage &&
                        (it.label.contains(trimmed, ignoreCase = true) || it.pkg.contains(trimmed, ignoreCase = true))
                }
            }
        }
    }

    val topActionColors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = surfaces.iconBadge,
        contentColor = surfaces.iconBadgeContent,
    )

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = surfaces.canvas,
        topBar = {
            val motion = MaterialTheme.motionScheme
            // Continuous canvas-colored surface prevents any unpainted dark gap during topBar height/IME transitions.
            Surface(color = surfaces.canvas, modifier = Modifier.fillMaxWidth()) {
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
                            matchCount = activePageMatchCount,
                            onQueryChange = { query = it },
                            onClose = closeSearch,
                        )
                    } else {
                        val ready = model.status == Model.Status.Ready
                        val subtitleSlot: (@Composable () -> Unit)? = if (ready) {
                            {
                                Text(
                                    stringResource(R.string.summary_subtitle, model.prevents.size, model.running.size),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                        } else {
                            null
                        }
                        LargeFlexibleTopAppBar(
                            title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold) },
                            subtitle = subtitleSlot,
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = surfaces.canvas,
                                scrolledContainerColor = surfaces.chrome,
                            ),
                            actions = {
                                if (ready) {
                                    FilledTonalIconButton(
                                        onClick = { searching = true },
                                        shapes = IconButtonDefaults.shapes(),
                                        colors = topActionColors,
                                    ) {
                                        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.search_apps))
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    FilledTonalIconButton(
                                        onClick = onSettings,
                                        shapes = IconButtonDefaults.shapes(),
                                        colors = topActionColors,
                                    ) {
                                        Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                }
                            },
                            scrollBehavior = scroll,
                        )
                    }
                }
            }
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(thickness = 0.5.dp, color = surfaces.hairline)
                ShortNavigationBar(containerColor = surfaces.chrome) {
                    ShortNavigationBarItem(
                        selected = pager.currentPage == 0,
                        onClick = { scope.launch { pager.animateScrollToPage(0) } },
                        icon = {
                            Icon(
                                painterResource(if (pager.currentPage == 0) R.drawable.ic_user_filled else R.drawable.ic_user),
                                contentDescription = null,
                            )
                        },
                        label = { Text(stringResource(R.string.title_user_app), fontWeight = FontWeight.Medium) },
                    )
                    ShortNavigationBarItem(
                        selected = pager.currentPage == 1,
                        onClick = { scope.launch { pager.animateScrollToPage(1) } },
                        icon = { Icon(painterResource(R.drawable.ic_android), contentDescription = null) },
                        label = { Text(stringResource(R.string.title_system_app), fontWeight = FontWeight.Medium) },
                    )
                }
            }
        },
    ) { padding ->
        when (val status = model.status) {
            Model.Status.Loading -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ContainedLoadingIndicator(Modifier.size(72.dp))
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.retrieving),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is Model.Status.Disabled -> DisabledDialog(status.message)
            Model.Status.Ready -> HorizontalPager(pager, Modifier.padding(padding), beyondViewportPageCount = 1) { page ->
                AppList(
                    model = model,
                    system = page == 1,
                    isActivePage = pager.currentPage == page,
                    topAppBarState = scroll.state,
                    query = query,
                    now = now,
                    onClearSearch = { query = "" },
                    onReboot = { reboot = true },
                )
            }
        }
    }

    if (reboot) {
        AlertDialog(
            onDismissRequest = { reboot = false },
            title = { Text(stringResource(R.string.reboot)) },
            text = { Text(stringResource(R.string.are_you_sure)) },
            confirmButton = {
                TextButton(onClick = { reboot = false; model.sendSimple(PreventIntent.ACTION_REBOOT) }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { reboot = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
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
    isActivePage: Boolean,
    topAppBarState: TopAppBarState,
    query: String,
    now: State<Long>,
    onClearSearch: () -> Unit,
    onReboot: () -> Unit,
) {
    val listState = rememberLazyListState()
    var filter by rememberSaveable { mutableStateOf(AppFilter.All) }
    var showRunning by rememberSaveable { mutableStateOf(true) }
    var showStopped by rememberSaveable { mutableStateOf(true) }
    var pendingSystemBatch by remember { mutableStateOf<PendingSystemBatch?>(null) }

    val trimmed = query.trim()
    val pageApps by remember(system) {
        derivedStateOf { model.apps.filter { it.system == system } }
    }
    val preventedCount by remember(system) {
        derivedStateOf { pageApps.count { model.prevents.containsKey(it.pkg) } }
    }
    val allowedCount = pageApps.size - preventedCount

    val visibleApps by remember(system, trimmed, filter) {
        derivedStateOf {
            if (trimmed.isNotEmpty()) {
                pageApps.filter {
                    it.label.contains(trimmed, ignoreCase = true) || it.pkg.contains(trimmed, ignoreCase = true)
                }
            } else {
                when (filter) {
                    AppFilter.All -> pageApps
                    AppFilter.Prevented -> pageApps.filter { model.prevents.containsKey(it.pkg) }
                    AppFilter.Allowed -> pageApps.filterNot { model.prevents.containsKey(it.pkg) }
                }
            }
        }
    }
    val groups by remember(system, trimmed, filter) {
        derivedStateOf {
            val pinned = model.pinnedPrevents
            val (runningApps, stoppedApps) = visibleApps.partition { model.running.containsKey(it.pkg) }
            runningApps.sortedByDescending { it.pkg in pinned } to stoppedApps.sortedByDescending { it.pkg in pinned }
        }
    }

    // Keep TopAppBar from staying stuck collapsed when switching tabs or collapsing a list into non-scrollable height.
    val atTopAndStatic by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 &&
                listState.firstVisibleItemScrollOffset == 0 &&
                !listState.canScrollForward
        }
    }
    LaunchedEffect(isActivePage, atTopAndStatic) {
        if (isActivePage && atTopAndStatic) {
            topAppBarState.heightOffset = 0f
            topAppBarState.contentOffset = 0f
        }
    }
    LaunchedEffect(isActivePage) {
        if (isActivePage && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
            topAppBarState.heightOffset = 0f
            topAppBarState.contentOffset = 0f
        }
    }

    val version = model.frameworkVersion
    val mismatch = !version.isNullOrEmpty() && !version.equals(BuildConfig.VERSION_NAME, ignoreCase = true)
    val pullState = rememberPullToRefreshState()
    val surfaces = LocalPreventSurfaces.current

    val collapsible = trimmed.isEmpty()
    val showRunningSection = (trimmed.isEmpty() && filter == AppFilter.All) || groups.first.isNotEmpty()
    val showStoppedSection = (trimmed.isEmpty() && filter == AppFilter.All) || groups.second.isNotEmpty()
    val runningExpanded = showRunning || !collapsible
    val stoppedExpanded = showStopped || !collapsible

    val runningHeaderIndex = (if (mismatch) 1 else 0) + (if (trimmed.isEmpty()) 1 else 0)
    val stoppedHeaderIndex = runningHeaderIndex +
        (if (showRunningSection) 1 + (if (runningExpanded) groups.first.size else 0) else 0)

    // Synchronously anchor LazyColumn scroll in the same frame as collapsing so sticky headers never flash/jump.
    val onToggleRunning = {
        if (collapsible) {
            val next = !showRunning
            showRunning = next
            if (!next) {
                val remainingStopped = if (stoppedExpanded) groups.second.size else 0
                if (remainingStopped < 8) {
                    listState.requestScrollToItem(0, 0)
                    topAppBarState.heightOffset = 0f
                    topAppBarState.contentOffset = 0f
                } else if (listState.firstVisibleItemIndex >= runningHeaderIndex) {
                    listState.requestScrollToItem(runningHeaderIndex, 0)
                }
            }
        }
    }
    val onToggleStopped = {
        if (collapsible) {
            val next = !showStopped
            showStopped = next
            if (!next) {
                val remainingRunning = if (runningExpanded) groups.first.size else 0
                if (remainingRunning < 8) {
                    listState.requestScrollToItem(0, 0)
                    topAppBarState.heightOffset = 0f
                    topAppBarState.contentOffset = 0f
                } else if (listState.firstVisibleItemIndex >= stoppedHeaderIndex) {
                    listState.requestScrollToItem(stoppedHeaderIndex, 0)
                }
            }
        }
    }

    val onFilterChange = { next: AppFilter ->
        filter = next
        if (next == AppFilter.All) model.syncPinnedOrder()
        listState.requestScrollToItem(0, 0)
        topAppBarState.heightOffset = 0f
        topAppBarState.contentOffset = 0f
    }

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
        state = pullState,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullState,
                isRefreshing = model.refreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
    ) {
        if (trimmed.isNotEmpty() && visibleApps.isEmpty()) {
            EmptyState(
                iconRes = R.drawable.ic_search_off,
                title = stringResource(R.string.no_matching_apps),
                actionLabel = stringResource(R.string.clear_search),
                onAction = onClearSearch,
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                if (mismatch) {
                    item("reboot") {
                        RebootCard(onReboot, Modifier.padding(horizontal = 16.dp))
                    }
                }
                if (trimmed.isEmpty()) {
                    item("filter") {
                        FilterStrip(
                            selected = filter,
                            allCount = pageApps.size,
                            preventedCount = preventedCount,
                            allowedCount = allowedCount,
                            onSelect = onFilterChange,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                        )
                    }
                }
                if (trimmed.isEmpty() && visibleApps.isEmpty() && filter != AppFilter.All) {
                    item("emptyFilter") {
                        EmptyState(
                            iconRes = R.drawable.ic_shield_check,
                            title = stringResource(
                                if (filter == AppFilter.Prevented) R.string.empty_prevented else R.string.empty_allowed,
                            ),
                            actionLabel = stringResource(R.string.show_all_apps),
                            onAction = { onFilterChange(AppFilter.All) },
                            modifier = Modifier.fillParentMaxHeight(0.72f),
                        )
                    }
                } else {
                    if (showRunningSection) {
                        section(
                            key = "running",
                            title = R.string.running,
                            isRunningSection = true,
                            apps = groups.first,
                            expanded = runningExpanded,
                            collapsible = collapsible,
                            onToggle = onToggleRunning,
                            onSelectSection = handleSectionSelect,
                            onInvertSection = handleSectionInvert,
                            model = model,
                            now = now,
                            canvasColor = surfaces.canvas,
                        )
                    }
                    if (showStoppedSection) {
                        section(
                            key = "stopped",
                            title = R.string.dead,
                            isRunningSection = false,
                            apps = groups.second,
                            expanded = stoppedExpanded,
                            collapsible = collapsible,
                            onToggle = onToggleStopped,
                            onSelectSection = handleSectionSelect,
                            onInvertSection = handleSectionInvert,
                            model = model,
                            now = now,
                            canvasColor = surfaces.canvas,
                        )
                    }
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
    isRunningSection: Boolean,
    apps: List<App>,
    expanded: Boolean,
    collapsible: Boolean,
    onToggle: () -> Unit,
    onSelectSection: (List<App>, Boolean) -> Unit,
    onInvertSection: (List<App>) -> Unit,
    model: Model,
    now: State<Long>,
    canvasColor: Color,
) {
    stickyHeader(key = key) {
        val preventable = remember(apps) { apps.filter { it.canPrevent } }
        val allSelected = preventable.isNotEmpty() && preventable.all { model.prevents.containsKey(it.pkg) }
        // Edge-to-edge canvas mask keeps scrolling cards from peeking behind the pinned rounded capsule.
        Box(
            Modifier
                .fillMaxWidth()
                .background(canvasColor)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            SectionHeader(
                title = stringResource(title),
                count = apps.size,
                isRunningSection = isRunningSection,
                expanded = expanded,
                collapsible = collapsible,
                showActions = preventable.isNotEmpty(),
                allSelected = allSelected,
                onToggle = onToggle,
                onSelectAll = { onSelectSection(apps, allSelected) },
                onInvert = { onInvertSection(apps) },
            )
        }
    }
    if (expanded) {
        itemsIndexed(apps, key = { _, app -> app.pkg }) { index, app ->
            AppItem(
                app = app,
                index = index,
                count = apps.size,
                model = model,
                now = now,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}
