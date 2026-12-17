package eu.kanade.tachiyomi.ui.komora.atoon

import android.accounts.Account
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.common.api.Scope
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import java.util.concurrent.atomic.AtomicBoolean

internal class AtoonDriveProbeScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val prefs = remember { context.getSharedPreferences("atoon-drive-test", Context.MODE_PRIVATE) }
        val scope = rememberCoroutineScope()
        val client = remember { Identity.getAuthorizationClient(context) }
        var folder by remember { mutableStateOf(prefs.getString("folder", "").orEmpty()) }
        // KMK -->
        val previewPrefs = remember { context.getSharedPreferences("atoon-sync-preview-v1", Context.MODE_PRIVATE) }
        var syncCode by remember { mutableStateOf(previewPrefs.getString("binding", "").orEmpty()) }
        var approved by remember { mutableStateOf<AtoonInitialPreview.Exchange?>(null) }
        var approvedCode by remember { mutableStateOf("") }
        var confirmApply by remember { mutableStateOf(false) }
        // KMK <--
        var enabled by remember { mutableStateOf(prefs.getBoolean("auth-enabled", false)) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("Google 인증 필요") }
        val active = remember { AtomicBoolean(true) }
        DisposableEffect(Unit) {
            active.set(true)
            onDispose { active.set(false) }
        }

        fun fail(text: String) {
            busy = false
            message = text
        }

        @Suppress("DEPRECATION")
        fun accept(result: AuthorizationResult, test: Boolean, preview: Boolean = false, applyInitial: Boolean = false, manual: Boolean = false) {
            val access = result.accessToken
            if (access.isNullOrBlank()) {
                fail("Drive 권한이 승인되지 않았습니다.")
                return
            }
            // Only the opt-in and optional account selector are stored, never OAuth tokens.
            val account = result.toGoogleSignInAccount()?.account?.name
            val previous = prefs.getString("account", null)
            if (previous != null && account != null && previous != account) {
                fail("다른 Google 계정입니다. 기존 인증 정보를 제거한 후 다시 인증하세요.")
                return
            }
            prefs.edit().putBoolean("auth-enabled", true).apply {
                if (account != null) putString("account", account)
            }.apply()
            enabled = true
            if (!test && !preview && !applyInitial && !manual) {
                fail("Google 인증 확인 완료. 이후 테스트에서 자동 갱신합니다.")
                return
            }
            val id = folder.trim()
            message = if (preview || applyInitial || manual) context.stringResource(KMR.strings.komora_sync_preview_busy) else "JSON 송수신 검증 중…"
            scope.launch {
                var clearing = false
                try {
                    // KMK -->
                    if (manual) {
                        val binding = AtoonPreviewPacket.binding(syncCode)
                        val writer = previewPrefs.getString("writer", null) ?: java.util.UUID.randomUUID().toString().also {
                            check(previewPrefs.edit().putString("writer", it).commit())
                        }
                        val probe = AtoonDriveProbe(access)
                        if (!AtoonUserData.manualSyncReady(context)) {
                            val snapshot = AtoonSyncJournal.parse(AtoonUserData.syncSnapshot(context).toString())
                            val peer = requireNotNull(probe.exchangeInitialPreview(binding, writer, snapshot)) {
                                context.stringResource(KMR.strings.komora_sync_preview_wait)
                            }
                            AtoonUserData.enrollManualSync(context, binding, writer, peer)
                            message = context.stringResource(KMR.strings.komora_sync_manual_ready)
                        } else {
                            val (sent, received) = AtoonUserData.manualSync(context, binding, writer, probe)
                            message = context.stringResource(KMR.strings.komora_sync_manual_done, sent, received)
                        }
                        check(previewPrefs.edit().putString("binding", binding.toString()).commit())
                    } else if (preview || applyInitial) {
                        val binding = AtoonPreviewPacket.binding(syncCode)
                        val writer = previewPrefs.getString("writer", null) ?: java.util.UUID.randomUUID().toString().also {
                            check(previewPrefs.edit().putString("writer", it).commit())
                        }
                        val snapshot = kotlinx.serialization.json.Json.parseToJsonElement(AtoonUserData.syncSnapshot(context).toString()) as kotlinx.serialization.json.JsonObject
                        val plan = approved
                        if (applyInitial) {
                            require(plan != null && approvedCode == binding.toString() && plan.local == snapshot) {
                                context.stringResource(KMR.strings.komora_sync_initial_changed)
                            }
                        } else {
                            approved = null
                        }
                        val exchange = AtoonDriveProbe(access).exchangeInitialPreview(binding, writer, snapshot)
                        if (applyInitial) {
                            require(exchange != null && plan != null && exchange.peerWriter == plan.peerWriter && exchange.remote == plan.remote) {
                                context.stringResource(KMR.strings.komora_sync_initial_changed)
                            }
                            val count = AtoonUserData.applyInitialPreview(context, binding.namespace, plan)
                            approved = null
                            message = context.stringResource(KMR.strings.komora_sync_initial_done, count)
                            return@launch
                        }
                        approved = exchange
                        approvedCode = binding.toString()
                        val overview = exchange?.overview
                        check(previewPrefs.edit().putString("binding", binding.toString()).commit())
                        message = if (overview == null) {
                            context.stringResource(KMR.strings.komora_sync_preview_wait)
                        } else {
                            context.stringResource(KMR.strings.komora_sync_preview_result, overview.pcOnly.size, overview.androidOnly.size,
                                overview.shared.size, overview.structureConflicts.size, overview.metadataDifferences.size, overview.pcPending, overview.androidPending) +
                                if (overview.structureConflicts.isEmpty()) "" else "\n" +
                                    context.stringResource(KMR.strings.komora_sync_preview_conflicts, overview.structureConflicts.take(20).joinToString(", "))
                        }
                    } else {
                        val fixturePrefs = context.getSharedPreferences("atoon-sync-fixture-v1", Context.MODE_PRIVATE)
                        val writer = fixturePrefs.getString("writer", null) ?: java.util.UUID.randomUUID().toString().also {
                            check(fixturePrefs.edit().putString("writer", it).commit())
                        }
                        message = AtoonDriveProbe(access).test(id, writer)
                        prefs.edit().putString("folder", id).apply()
                    }
                    // KMK <--
                } catch (e: CancellationException) {
                    throw e
                } catch (_: AtoonDriveUnauthorized) {
                    // Do not automatically repeat a write if an upload might already have happened.
                    try {
                        clearing = true
                        client.clearToken(ClearTokenRequest.builder().setToken(access).build())
                            .addOnCompleteListener {
                                if (active.get()) fail("Google 인증 갱신이 필요합니다. 송수신 테스트를 다시 실행하세요.")
                            }
                        return@launch
                    } catch (_: Exception) {
                        clearing = false
                        message = "Google 인증 갱신 필요. 다시 인증하세요."
                    }
                } catch (e: Exception) {
                    message = if (e is IllegalArgumentException || e is IllegalStateException) e.message ?: "검증 실패" else "연결 실패. 계정, 권한 및 네트워크를 확인하세요."
                } finally {
                    if (!clearing) busy = false
                }
            }
        }

        val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) {
                fail("Google 인증 취소")
            } else {
                try {
                    accept(client.getAuthorizationResultFromIntent(result.data), false)
                } catch (_: Exception) {
                    fail("Google 인증 실패. Cloud 프로젝트 및 Android OAuth 등록을 확인하세요.")
                }
            }
        }

        fun authorize(interactive: Boolean, test: Boolean = false, preview: Boolean = false, applyInitial: Boolean = false, manual: Boolean = false) {
            if (busy) return
            busy = true
            message = "Google 인증 확인 중…"
            try {
                val builder = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(AtoonDriveProbe.SCOPE)))
                prefs.getString("account", null)?.let { builder.setAccount(Account(it, "com.google")) }
                client.authorize(builder.build()).addOnSuccessListener { result ->
                    if (!active.get()) return@addOnSuccessListener
                    try {
                        if (result.hasResolution()) {
                            if (interactive) {
                                authorization.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent).intentSender).build())
                            } else {
                                fail("Google 계정 인증 버튼을 눌러 권한을 다시 확인하세요.")
                            }
                        } else {
                            accept(result, test, preview, applyInitial, manual)
                        }
                    } catch (_: Exception) {
                        fail("Google 인증을 완료할 수 없습니다.")
                    }
                }.addOnFailureListener {
                    if (active.get()) fail("Google 인증 실패. Play 서비스와 OAuth 등록을 확인하세요.")
                }
            } catch (_: Exception) {
                fail("Google Play 서비스를 확인하세요.")
            }
        }

        LaunchedEffect(Unit) {
            if (enabled) authorize(interactive = false)
        }

        Scaffold(topBar = { AppBar(title = "Google Drive 연결 테스트", navigateUp = { navigator.pop() }) }) { padding ->
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("서재, 이미지, ZIP은 전송하지 않습니다. PC에서 생성한 테스트 폴더에 임의 JSON만 저장합니다.")
                Button(enabled = !busy, onClick = { authorize(interactive = true) }) { Text("Google 계정 인증") }
                OutlinedTextField(value = folder, onValueChange = { folder = it }, modifier = Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text("PC 테스트 폴더 ID") }, singleLine = true)
                Button(enabled = !busy && enabled && folder.isNotBlank(), onClick = {
                    authorize(interactive = false, test = true)
                }) { Text("JSON 송수신 테스트") }
                // KMK -->
                HorizontalDivider()
                Text(context.stringResource(KMR.strings.komora_sync_preview_title))
                Text(context.stringResource(KMR.strings.komora_sync_preview_consent))
                OutlinedTextField(value = syncCode, onValueChange = { syncCode = it; approved = null }, modifier = Modifier.fillMaxWidth(),
                    enabled = !busy, label = { Text(context.stringResource(KMR.strings.komora_sync_preview_code)) }, singleLine = true)
                Button(enabled = !busy && enabled && syncCode.isNotBlank(), onClick = {
                    authorize(interactive = false, preview = true)
                }) { Text(context.stringResource(KMR.strings.komora_sync_preview_start)) }
                Button(enabled = !busy && enabled && approved != null && approvedCode == syncCode.trim(), onClick = {
                    confirmApply = true
                }) { Text(context.stringResource(KMR.strings.komora_sync_initial_apply)) }
                Text(context.stringResource(KMR.strings.komora_sync_manual_explanation))
                Button(enabled = !busy && enabled && syncCode.isNotBlank(), onClick = {
                    authorize(interactive = false, manual = true)
                }) { Text(context.stringResource(KMR.strings.komora_sync_manual_start)) }
                if (confirmApply) {
                    AlertDialog(
                        onDismissRequest = { confirmApply = false },
                        title = { Text(context.stringResource(KMR.strings.komora_sync_initial_apply)) },
                        text = { Text(context.stringResource(KMR.strings.komora_sync_initial_consent, approved?.overview?.pcOnly?.size ?: 0)) },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmApply = false
                                authorize(interactive = false, applyInitial = true)
                            }) { Text(context.stringResource(KMR.strings.komora_sync_initial_apply)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmApply = false }) { Text(context.stringResource(KMR.strings.komora_sync_initial_cancel)) }
                        },
                    )
                }
                // KMK <--
                TextButton(enabled = !busy && enabled, onClick = {
                    prefs.edit().remove("auth-enabled").remove("account").apply()
                    enabled = false
                    approved = null
                    message = "이 기기의 연결 설정 제거 완료. Google 계정 전체 권한은 유지됩니다."
                }) { Text("이 기기 인증 정보 제거") }
                if (busy) CircularProgressIndicator()
                Text(message)
            }
        }
    }
}


