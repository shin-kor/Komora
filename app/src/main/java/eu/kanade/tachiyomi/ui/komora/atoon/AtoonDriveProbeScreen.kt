package eu.kanade.tachiyomi.ui.komora.atoon

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.material.Scaffold

internal class AtoonDriveProbeScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val prefs = remember { context.getSharedPreferences("atoon-drive-test", Context.MODE_PRIVATE) }
        val scope = rememberCoroutineScope()
        val client = remember { Identity.getAuthorizationClient(context) }
        var folder by remember { mutableStateOf(prefs.getString("folder", "").orEmpty()) }
        var token by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("Google 인증 필요") }

        fun accept(result: AuthorizationResult) {
            token = result.accessToken
            busy = false
            message = if (token.isNullOrBlank()) "Drive 권한이 승인되지 않았습니다." else "인증 완료. PC에서 생성한 폴더 ID를 입력하세요."
        }
        val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) {
                token = null
                busy = false
                message = "Google 인증 취소"
            } else {
                try {
                    accept(client.getAuthorizationResultFromIntent(result.data))
                } catch (_: Exception) {
                    token = null
                    busy = false
                    message = "Google 인증 실패. Cloud 프로젝트 및 Android OAuth 등록을 확인하세요."
                }
            }
        }
        Scaffold(topBar = { AppBar(title = "Google Drive 연결 테스트", navigateUp = { navigator.pop() }) }) { padding ->
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("서재, 이미지, ZIP은 전송하지 않습니다. PC에서 생성한 테스트 폴더에 임의 JSON만 저장합니다.")
                Button(enabled = !busy, onClick = {
                    token = null
                    busy = true
                    message = "Google 인증 중…"
                    val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(AtoonDriveProbe.SCOPE))).build()
                    try {
                        client.authorize(request).addOnSuccessListener { result ->
                        try {
                            if (result.hasResolution()) {
                                authorization.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent).intentSender).build())
                            } else accept(result)
                        } catch (_: Exception) {
                            busy = false
                            message = "Google 인증 화면을 열 수 없습니다."
                        }
                    }.addOnFailureListener {
                        busy = false
                        message = "Google 인증 실패. Play 서비스와 OAuth 등록을 확인하세요."
                    }
                    } catch (_: Exception) {
                        busy = false
                        message = "Google Play 서비스를 확인하세요."
                    }
                }) { Text("Google 계정 인증") }
                OutlinedTextField(value = folder, onValueChange = { folder = it }, modifier = Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text("PC 테스트 폴더 ID") }, singleLine = true)
                Button(enabled = !busy && !token.isNullOrBlank() && folder.isNotBlank(), onClick = {
                    val access = token ?: return@Button
                    val id = folder.trim()
                    busy = true
                    message = "JSON 송수신 검증 중…"
                    scope.launch {
                        try {
                            message = AtoonDriveProbe(access).test(id)
                            prefs.edit().putString("folder", id).apply()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = if (e is IllegalArgumentException || e is IllegalStateException) e.message ?: "검증 실패" else "연결 실패. 계정, 권한 및 네트워크를 확인하세요."
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("JSON 송수신 테스트") }
                TextButton(enabled = !busy && token != null, onClick = { token = null; message = "세션 인증 정보 제거 완료" }) { Text("세션 종료") }
                if (busy) CircularProgressIndicator()
                Text(message)
            }
        }
    }
}
