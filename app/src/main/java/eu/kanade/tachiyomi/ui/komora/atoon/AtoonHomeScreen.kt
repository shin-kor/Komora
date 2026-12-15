package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var showSettings by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("서재") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("최신목록") })
            }
            Box(Modifier.weight(1f)) {
                if (tab == 1) {
                    latest.LatestContent()
                } else {
                    Scaffold(topBar = {
                        AppBar(title = "Atoon 서재", navigateUp = { navigator.pop() }, actions = {
                            TextButton(onClick = { showSettings = true }) { Text("서재 설정") }
                            TextButton(onClick = { navigator.push(AtoonLogScreen()) }) { Text("로그") }
                            TextButton(onClick = { navigator.push(AtoonSettingsScreen()) }) { Text("설정") }
                        })
                    }) { padding ->
                        when {
                            state.isLoading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                                androidx.compose.material3.CircularProgressIndicator()
                            }
                            state.isLibraryEmpty -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                                Text("등록한 Atoon 작품이 없습니다.")
                            }
                            else -> LibraryContent(
                                categories = state.displayedCategories,
                                activeCategoryIndex = state.coercedActiveCategoryIndex,
                                searchQuery = null,
                                selection = emptySet(),
                                contentPadding = padding,
                                currentPage = state.coercedActiveCategoryIndex,
                                hasActiveFilters = state.hasActiveFilters,
                                showPageTabs = state.showCategoryTabs,
                                onChangeCurrentPage = model::updateActiveCategoryIndex,
                                onClickManga = { navigator.push(MangaScreen(it)) },
                                onContinueReadingClicked = { item: LibraryManga ->
                                    scope.launch {
                                        val chapter = model.getNextUnreadChapter(item.manga)
                                        if (chapter != null) context.startActivity(ReaderActivity.newIntent(context, chapter.mangaId, chapter.id))
                                    }
                                    Unit
                                }.takeIf { state.showMangaContinueButton },
                                onToggleSelection = { _, _ -> },
                                onToggleRangeSelection = { _, item -> navigator.push(MangaScreen(item.manga.id)) },
                                onRefresh = { false },
                                onGlobalSearchClicked = {},
                                getItemCountForCategory = { state.getItemCountForCategory(it) },
                                getDisplayMode = { model.getDisplayMode() },
                                getColumnsForOrientation = { model.getColumnsForOrientation(it) },
                                getItemsForCategory = { state.getItemsForCategory(it) },
                            )
                        }
                    }
                }
            }
        }
        if (showSettings) LibrarySettingsDialog(
            onDismissRequest = { showSettings = false },
            screenModel = settings,
            category = state.activeCategory,
            hasCategories = state.libraryData.categories.any { !it.isSystemCategory },
            categories = state.libraryData.categories.filterNot(Category::isSystemCategory),
        )
    }
}
