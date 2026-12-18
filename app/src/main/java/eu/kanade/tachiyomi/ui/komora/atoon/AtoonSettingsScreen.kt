package eu.kanade.tachiyomi.ui.komora.atoon

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonSettingsScreen : Screen() {
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        var saved by remember { mutableStateOf(AtoonSettings.baseUrl(context)) }
        var input by remember { mutableStateOf(saved) }
        var message by remember { mutableStateOf("") }
        var invalid by remember { mutableStateOf(false) }

        Scaffold(topBar = { AppBar(title = "Atoon 설정", navigateUp = { navigator.pop() }) }) { padding ->
            Column(
                modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("사이트 설정", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        message = ""
                        invalid = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL") },
                    singleLine = true,
                    isError = invalid,
                )
                Text("저장된 주소: " + saved, style = MaterialTheme.typography.bodySmall)
                Text("주소 변경 후 Atoon 목록을 다시 열어 주세요.")
                Button(
                    onClick = {
                        try {
                            saved = AtoonSettings.saveBaseUrl(context, input)
                            input = saved
                            invalid = false
                            message = "저장했습니다."
                        } catch (e: IllegalArgumentException) {
                            invalid = true
                            message = e.message ?: "주소 형식 오류"
                        }
                    },
                ) { Text("저장") }
                TextButton(onClick = {
                    saved = AtoonSettings.reset(context)
                    input = saved
                    invalid = false
                    message = "기본값으로 복원했습니다."
                }) { Text("기본값 복원") }
                if (message.isNotEmpty()) {
                    Text(message, color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
                HorizontalDivider()
                TextButton(onClick = { navigator.push(AtoonPreferencesScreen("artist")) }) { Text("선호 작가 관리") }
                TextButton(onClick = { navigator.push(AtoonPreferencesScreen("tag")) }) { Text("선호 태그 관리") }
                TextButton(onClick = { navigator.push(AtoonTagDatabaseScreen()) }) { Text("수집된 전체 태그") }
                // KMK -->
                TextButton(onClick = { navigator.push(AtoonDriveProbeScreen()) }) { Text(context.stringResource(KMR.strings.komora_sync_settings_title)) }
                // KMK <--
                // KMK -->
                HorizontalDivider()
                AtoonTranslationSettings()
                HorizontalDivider()
                // KMK <--
                Text("저장 공간", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                ListItem(
                    headlineContent = { Text("이미지 캐시 관리") },
                    supportingContent = { Text("표지 및 미리보기 저장 공간 확인") },
                    modifier = Modifier.clickable { navigator.push(AtoonCacheScreen()) },
                )
            }
        }
    }
}
