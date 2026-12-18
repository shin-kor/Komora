package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.library.components.LibraryContent
import eu.kanade.presentation.library.LibrarySettingsDialog
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.library.LibraryScreenModel
import eu.kanade.tachiyomi.ui.library.LibrarySettingsScreenModel
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.launch
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonHomeScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        var tab by rememberSaveable { mutableStateOf(0) }
        val latest = remember { AtoonMainScreen() }
        val model = rememberScreenModel { LibraryScreenModel(sourceFilter = AtoonSource.ID) }
        val settings = rememberScreenModel { LibrarySettingsScreenModel() }
        val state by model.state.collectAsState()
        BackHandler(enabled = tab == 0 && state.selectionMode) { model.clearSelection() }
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var showSettings by remember { mutableStateOf(false) }
        var mergeSelection by remember { mutableStateOf(emptyList<tachiyomi.domain.manga.model.Manga>()) }
        var mergeBusy by remember { mutableStateOf(false) }
        var mergeError by remember { mutableStateOf<String?>(null) }
        if (mergeSelection.isNotEmpty()) {
            AtoonMergeDialog(mergeSelection, mergeBusy, onDismiss = { if (!mergeBusy) mergeSelection = emptyList() }) { target ->
                if (!mergeBusy) {
                    val ids = mergeSelection.map { it.id }.toSet()
                    mergeBusy = true
                    scope.launch {
                        try {
                            val groupId = AtoonUserData.merge(context, ids, target)
                            model.clearSelection()
                            mergeSelection = emptyList()
                            navigator.push(AtoonWorkScreen(groupId))
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            mergeError = e.message ?: "병합 실패"
                        } finally { mergeBusy = false }
                    }
                }
            }
        }
        mergeError?.let { message ->
            androidx.compose.material3.AlertDialog(onDismissRequest = { mergeError = null }, title = { Text("병합 안내") },
                text = { Text(message) }, confirmButton = { TextButton(onClick = { mergeError = null }) { Text("확인") } })
        }
        val tabs: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
                listOf("서재", "최신목록").forEachIndexed { index, title ->
                    val selected = tab == index
                    Tab(selected = selected, onClick = { tab = index },
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant),
                        selectedContentColor = MaterialTheme.colorScheme.onSurface,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        text = { Text(title, fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal) })
                }
            }
        }
        // KMK -->
        val translations by AtoonTitleTranslations.titles.collectAsState()
        androidx.compose.runtime.LaunchedEffect(Unit) { AtoonTitleTranslations.load(context) }
        // KMK <--
        val users by AtoonUserData.mangaWorks.collectAsState()
        var sort by rememberSaveable { mutableStateOf(0) }
        androidx.compose.runtime.LaunchedEffect(Unit) { AtoonUserData.load(context) }
        val holder = rememberSaveableStateHolder()
        holder.SaveableStateProvider(tab) {
        if (tab == 1) {
            latest.LatestContent(topTabs = tabs)
        } else {
                    Scaffold(topBar = {
                        Column {
                        AppBar(title = "Atoon", navigateUp = { if (state.selectionMode) model.clearSelection() else navigator.pop() }, actions = {
                            TextButton(onClick = { showSettings = true }) { Text("서재 설정") }
                            TextButton(onClick = { navigator.push(AtoonLogScreen()) }) { Text("로그") }
                            TextButton(onClick = { navigator.push(AtoonSettingsScreen()) }) { Text("설정") }
                        })
                        tabs()
                        androidx.compose.foundation.layout.Row {
                            listOf("기본", "별점순", "읽은 횟수순").forEachIndexed { index, label -> TextButton(onClick = { sort = index }) { Text(if (sort == index) "✓ $label" else label) } }
                        }
                        }
                    }, bottomBar = {
                        if (state.selectionMode) androidx.compose.foundation.layout.Row {
                            TextButton(onClick = model::clearSelection) { Text("취소") }
                            TextButton(onClick = { model.markReadSelection(true) }) { Text("읽음") }
                            TextButton(onClick = { model.markReadSelection(false) }) { Text("안 읽음") }
                            TextButton(onClick = model::openChangeCategoryDialog) { Text("분류") }
                            TextButton(onClick = model::openDeleteMangaDialog) { Text("삭제") }
                            TextButton(enabled = state.selectedManga.size >= 2 && !mergeBusy, onClick = { mergeSelection = state.selectedManga }) { Text("병합") }
                        }
                    }) { padding ->
                        when {
                            state.isLoading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                                androidx.compose.material3.CircularProgressIndicator()
                            }
                            state.isLibraryEmpty -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                                Text("등록한 Atoon 작품이 없습니다.")
                            }
                            else -> androidx.compose.runtime.CompositionLocalProvider(eu.kanade.tachiyomi.ui.komora.LocalVendorLibraryBadge provides { manga: tachiyomi.domain.manga.model.Manga -> AtoonRatingControl(manga) }) { LibraryContent(
                                categories = state.displayedCategories,
                                activeCategoryIndex = state.coercedActiveCategoryIndex,
                                searchQuery = null,
                                selection = state.selection,
                                contentPadding = padding,
                                currentPage = state.coercedActiveCategoryIndex,
                                hasActiveFilters = state.hasActiveFilters,
                                showPageTabs = state.showCategoryTabs,
                                onChangeCurrentPage = model::updateActiveCategoryIndex,
                                onClickManga = { navigator.push(AtoonWorkScreen(it)) },
                                onContinueReadingClicked = { item: LibraryManga ->
                                    scope.launch {
                                        // KMK -->
                                        val original = state.favorites.firstOrNull { it.id == item.id }?.libraryManga?.manga ?: item.manga
                                        val chapter = model.getNextUnreadChapter(original)
                                        // KMK <--
                                        if (chapter != null) context.startActivity(ReaderActivity.newIntent(context, item.manga.id, chapter.id))
                                    }
                                    Unit
                                }.takeIf { state.showMangaContinueButton },
                                onToggleSelection = model::toggleSelection,
                                onToggleRangeSelection = model::toggleRangeSelection,
                                onRefresh = { false },
                                onGlobalSearchClicked = {},
                                getItemCountForCategory = { state.getItemCountForCategory(it) },
                                getDisplayMode = { model.getDisplayMode() },
                                getColumnsForOrientation = { model.getColumnsForOrientation(it) },
                                getItemsForCategory = { category ->
                                    // KMK -->
                                    val items = state.getItemsForCategory(category).map { item ->
                                        val manga = item.libraryManga.manga
                                        val translated = translations.displayTitle(manga.url, manga.title)
                                        if (translated == manga.title) {
                                            item
                                        } else {
                                            item.copy(libraryManga = item.libraryManga.copy(manga = manga.copy(title = translated)))
                                        }
                                    }
                                    // KMK <--
                                    when (sort) {
                                        1 -> items.sortedByDescending { users[it.libraryManga.manga.id]?.rating ?: 0.0 }
                                        2 -> items.sortedByDescending { users[it.libraryManga.manga.id]?.reads ?: 0L }
                                        else -> items
                                    }
                                },
                            ) }
                        }
                    }
        }
        }
        when (val dialog = state.dialog) {
            is LibraryScreenModel.Dialog.ChangeCategory -> eu.kanade.presentation.category.components.ChangeCategoryDialog(initialSelection = dialog.initialSelection, onDismissRequest = model::closeDialog, onEditCategories = { navigator.push(eu.kanade.tachiyomi.ui.category.CategoryScreen()) }, onConfirm = { include, exclude -> model.clearSelection(); model.setMangaCategories(dialog.manga, include, exclude) })
            is LibraryScreenModel.Dialog.DeleteManga -> eu.kanade.presentation.library.DeleteLibraryMangaDialog(containsLocalManga = false, onDismissRequest = model::closeDialog, onConfirm = { deleteManga, deleteChapter -> model.removeMangas(dialog.manga, deleteManga, deleteChapter); model.clearSelection() })
            else -> Unit
        }
        if (showSettings) LibrarySettingsDialog(
            showVendorFilter = false,
            onDismissRequest = { showSettings = false },
            screenModel = settings,
            category = state.activeCategory,
            hasCategories = state.libraryData.categories.any { !it.isSystemCategory },
            categories = state.libraryData.categories.filterNot(Category::isSystemCategory),
        )
    }
}
