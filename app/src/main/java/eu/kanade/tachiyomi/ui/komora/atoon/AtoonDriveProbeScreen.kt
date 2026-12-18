package eu.kanade.tachiyomi.ui.komora.atoon

import android.accounts.Account
import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import java.util.concurrent.atomic.AtomicBoolean

// KMK -->
@Composable
private fun SyncSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun SyncCount(title: String, count: Int, modifier: Modifier = Modifier) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium)
            Text(count.toString(), style = MaterialTheme.typography.headlineSmall)
        }
    }
}
// KMK <--

internal class AtoonDriveProbeScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val prefs = remember { context.getSharedPreferences("atoon-drive-test", Context.MODE_PRIVATE) }
        val scope = rememberCoroutineScope()
        val client = remember { Identity.getAuthorizationClient(context) }
        // KMK -->
        val previewPrefs = remember { context.getSharedPreferences("atoon-sync-preview-v1", Context.MODE_PRIVATE) }
        var syncCode by remember { mutableStateOf(previewPrefs.getString("binding", "").orEmpty()) }
        var approved by remember { mutableStateOf<AtoonInitialPreview.Exchange?>(null) }
        var approvedCode by remember { mutableStateOf("") }
        var confirmApply by remember { mutableStateOf(false) }
        var pinned by remember { mutableStateOf<AtoonDatabase.ManualBinding?>(null) }
        var loaded by remember { mutableStateOf(false) }
        var imported by remember { mutableStateOf(false) }
        var lastSuccess by remember { mutableStateOf(previewPrefs.getLong("last-success", 0L)) }
        var conflict by remember { mutableStateOf<AtoonStructureConflict?>(null) }
        var confirmConflict by remember { mutableStateOf(false) }
        var approvalToken by remember { mutableStateOf<String?>(null) }
        fun importedFor(code: String): Boolean = runCatching {
            val binding = AtoonPreviewPacket.binding(code)
            context.getSharedPreferences("atoon-sync-initial-import-v1", Context.MODE_PRIVATE).getBoolean(binding.namespace, false)
        }.getOrDefault(false)
        // KMK <--
        var enabled by remember { mutableStateOf(prefs.getBoolean("auth-enabled", false)) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf(context.stringResource(KMR.strings.komora_sync_ui_auth_needed)) }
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
        fun accept(result: AuthorizationResult, preview: Boolean = false, applyInitial: Boolean = false, manual: Boolean = false) {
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
            if (!preview && !applyInitial && !manual) {
                fail(context.stringResource(KMR.strings.komora_sync_auth_ready))
                return
            }
            message = context.stringResource(KMR.strings.komora_sync_running)
            scope.launch {
                var clearing = false
                try {
                    // KMK -->
                    if (manual) {
                        val registered = AtoonUserData.manualSyncBinding(context)
                        val binding = registered?.let { AtoonPreviewPacket.Binding(it.namespace, it.folder) } ?: AtoonPreviewPacket.binding(syncCode)
                        val writer = registered?.writer ?: previewPrefs.getString("writer", null) ?: java.util.UUID.randomUUID().toString().also {
                            check(previewPrefs.edit().putString("writer", it).commit())
                        }
                        val probe = AtoonDriveProbe(access)
                        if (registered == null) {
                            val snapshot = AtoonSyncJournal.parse(AtoonUserData.syncSnapshot(context).toString())
                            var peer = requireNotNull(probe.exchangeInitialPreview(binding, writer, snapshot)) {
                                context.stringResource(KMR.strings.komora_sync_preview_wait)
                            }
                            var repair = AtoonInitialPreview.validateEnrollmentRepair(peer.remote, peer.local)
                            var added = 0
                            if (repair.pcOnly.isNotEmpty()) {
                                val peerWriter = peer.peerWriter
                                added = AtoonUserData.applyInitialPreview(context, binding.namespace, peer, repairBeforeEnrollment = true)
                                val current = AtoonSyncJournal.parse(AtoonUserData.syncSnapshot(context).toString())
                                peer = requireNotNull(probe.exchangeInitialPreview(binding, writer, current)) {
                                    context.stringResource(KMR.strings.komora_sync_preview_wait)
                                }
                                check(peer.peerWriter == peerWriter) { "상대 기기 정보가 변경되었습니다. 기준점 설정을 다시 실행하세요." }
                                repair = AtoonInitialPreview.validateEnrollmentRepair(peer.remote, peer.local)
                            }
                            approved = peer
                            approvedCode = binding.toString()
                            if (repair.pcOnly.isNotEmpty() || repair.androidOnly.isNotEmpty()) {
                                message = "누락 단편 ${added}개 자동 등록 및 서재 정보 전송 완료. PC에서 기준점 설정을 실행한 후 모바일에서 다시 눌러주세요. (PC 전용 ${repair.pcOnly.size} / 모바일 전용 ${repair.androidOnly.size})"
                            } else {
                                AtoonUserData.enrollManualSync(context, binding, writer, peer)
                                pinned = AtoonUserData.manualSyncBinding(context)
                                approved = null
                                message = "기준점 설정 완료 (누락 단편 ${added}개 자동 등록). 상대 기기에서도 기준점을 설정한 후 정보를 변경하세요."
                            }
                        } else {
                            val token = approvalToken
                            approvalToken = null
                            conflict = null
                            val (sent, received, awaiting) = AtoonUserData.manualSync(context, binding, writer, probe, token)
                            lastSuccess = System.currentTimeMillis()
                            check(previewPrefs.edit().putLong("last-success", lastSuccess).commit())
                            val receiptStatus = if (awaiting == null) {
                                context.stringResource(KMR.strings.komora_sync_receipt_wait)
                            } else {
                                context.stringResource(KMR.strings.komora_sync_receipt_pending, awaiting)
                            }
                            message = context.stringResource(KMR.strings.komora_sync_manual_done, sent, received) + "\n" + receiptStatus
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
                            imported = true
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
                            context.stringResource(KMR.strings.komora_sync_ui_preview_ready)
                        }
                    }
                    // KMK <--
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AtoonStructureConflict) {
                    conflict = e
                    message = context.stringResource(KMR.strings.komora_sync_conflict_title)
                } catch (_: AtoonDriveUnauthorized) {
                    // Do not automatically repeat a write if an upload might already have happened.
                    try {
                        clearing = true
                        client.clearToken(ClearTokenRequest.builder().setToken(access).build())
                            .addOnCompleteListener {
                                if (active.get()) fail("Google 인증 갱신이 필요합니다. 다시 인증 후 동기화하세요.")
                            }
                        return@launch
                    } catch (_: Exception) {
                        clearing = false
                        message = "Google 인증 갱신 필요. 다시 인증하세요."
                    }
                } catch (e: Exception) {
                    message = if (e is IllegalArgumentException || e is IllegalStateException) e.message ?: "동기화 실패" else "연결 실패. 계정, 권한 및 네트워크를 확인하세요."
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
                    accept(client.getAuthorizationResultFromIntent(result.data))
                } catch (_: Exception) {
                    fail("Google 인증 실패. Cloud 프로젝트 및 Android OAuth 등록을 확인하세요.")
                }
            }
        }

        fun authorize(interactive: Boolean, preview: Boolean = false, applyInitial: Boolean = false, manual: Boolean = false) {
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
                            accept(result, preview, applyInitial, manual)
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

        // KMK -->
        LaunchedEffect(Unit) {
            try {
                pinned = AtoonUserData.manualSyncBinding(context)
                pinned?.let { syncCode = AtoonPreviewPacket.Binding(it.namespace, it.folder).toString() }
                imported = importedFor(syncCode)
                if (enabled) message = context.stringResource(KMR.strings.komora_sync_auth_ready)
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = context.stringResource(KMR.strings.komora_sync_load_failed)
            }
        }

        Scaffold(topBar = { AppBar(title = context.stringResource(KMR.strings.komora_sync_settings_title), navigateUp = { navigator.pop() }) }) { padding ->
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SyncSection(
                    context.stringResource(
                        if (pinned != null) KMR.strings.komora_sync_ui_ready else KMR.strings.komora_sync_ui_initial,
                    ),
                ) {
                    Text(
                        context.stringResource(KMR.strings.komora_sync_ui_policy),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (pinned != null) {
                        Text(context.stringResource(KMR.strings.komora_sync_connected))
                        Text(
                            if (lastSuccess == 0L) context.stringResource(KMR.strings.komora_sync_no_success)
                            else context.stringResource(KMR.strings.komora_sync_last_success, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(lastSuccess))),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            enabled = loaded && !busy && enabled,
                            onClick = {
                                approvalToken = null
                                authorize(interactive = false, manual = true)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(context.stringResource(KMR.strings.komora_sync_manual_start)) }
                    }
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                }
                conflict?.let { blocked ->
                    SyncSection(context.stringResource(KMR.strings.komora_sync_conflict_title)) {
                        Text(blocked.message.orEmpty().take(6000), color = MaterialTheme.colorScheme.error)
                        if (blocked.mode == "data") {
                            Text("선택한 값은 새 변경 이력으로 양쪽에 반영됩니다. 선택 전에는 덮어쓰지 않습니다.")
                            Button(enabled = !busy && enabled, onClick = {
                                approvalToken = blocked.approvalToken + ":local"
                                authorize(interactive = false, manual = true)
                            }) { Text("모바일 값 유지") }
                            Button(enabled = !busy && enabled, onClick = {
                                approvalToken = blocked.approvalToken + ":remote"
                                authorize(interactive = false, manual = true)
                            }) { Text("PC 값 적용") }
                            TextButton(onClick = { conflict = null }) { Text("나중에 선택") }
                        } else {
                        Text(context.stringResource(if (blocked.mode == "blocked") KMR.strings.komora_sync_conflict_blocked else if (blocked.mode == "pc-existing") KMR.strings.komora_sync_conflict_pc_existing else if (blocked.mode == "pc-overlap") KMR.strings.komora_sync_conflict_pc_overlap else if (blocked.mode == "pc-merge") KMR.strings.komora_sync_conflict_pc_merge else if (blocked.mode == "pc") KMR.strings.komora_sync_conflict_pc else KMR.strings.komora_sync_conflict_same))
                        if (blocked.mode != "blocked") {
                            Button(enabled = !busy && enabled, onClick = { confirmConflict = true }) {
                                Text(context.stringResource(KMR.strings.komora_sync_conflict_confirm))
                            }
                        }
                        }
                    }
                    if (confirmConflict) {
                        AlertDialog(
                            onDismissRequest = { confirmConflict = false },
                            title = { Text(context.stringResource(KMR.strings.komora_sync_conflict_title)) },
                            text = { Text(context.stringResource(if (blocked.mode == "pc-existing") KMR.strings.komora_sync_conflict_pc_existing else if (blocked.mode == "pc-overlap") KMR.strings.komora_sync_conflict_pc_overlap else if (blocked.mode == "pc-merge") KMR.strings.komora_sync_conflict_pc_merge else if (blocked.mode == "pc") KMR.strings.komora_sync_conflict_pc else KMR.strings.komora_sync_conflict_same)) },
                            confirmButton = {
                                TextButton(onClick = {
                                    confirmConflict = false
                                    approvalToken = blocked.approvalToken
                                    authorize(interactive = false, manual = true)
                                }) { Text(context.stringResource(KMR.strings.komora_sync_conflict_confirm)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmConflict = false }) { Text(context.stringResource(KMR.strings.komora_sync_initial_cancel)) }
                            },
                        )
                    }
                }
                SyncSection(context.stringResource(KMR.strings.komora_sync_ui_account)) {
                    Text(
                        context.stringResource(if (enabled) KMR.strings.komora_sync_auth_ready else KMR.strings.komora_sync_ui_auth_needed),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (enabled) {
                        OutlinedButton(enabled = loaded && !busy, onClick = { authorize(interactive = true) }, modifier = Modifier.fillMaxWidth()) {
                            Text(context.stringResource(KMR.strings.komora_sync_auth))
                        }
                    } else {
                        Button(enabled = loaded && !busy, onClick = { authorize(interactive = true) }, modifier = Modifier.fillMaxWidth()) {
                            Text(context.stringResource(KMR.strings.komora_sync_auth))
                        }
                    }
                    TextButton(enabled = !busy && enabled, onClick = {
                        prefs.edit().remove("auth-enabled").remove("account").apply()
                        approvalToken = null
                        enabled = false
                        approved = null
                        message = "이 기기의 연결 설정 제거 완료. Google 계정 전체 권한은 유지됩니다."
                    }) { Text(context.stringResource(KMR.strings.komora_sync_ui_unlink)) }
                }
                SyncSection(context.stringResource(KMR.strings.komora_sync_ui_binding)) {
                    OutlinedTextField(
                        value = syncCode,
                        onValueChange = {
                            syncCode = it
                            approved = null
                            imported = importedFor(it)
                            message = context.stringResource(if (enabled) KMR.strings.komora_sync_auth_ready else KMR.strings.komora_sync_ui_auth_needed)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = pinned != null,
                        enabled = loaded && !busy,
                        label = { Text(context.stringResource(KMR.strings.komora_sync_preview_code)) },
                        singleLine = true,
                    )
                }
                if (pinned == null) {
                    SyncSection(context.stringResource(KMR.strings.komora_sync_preview_title)) {
                        Text(
                            context.stringResource(
                                when {
                                    imported -> KMR.strings.komora_sync_ui_step_setup
                                    approved != null -> KMR.strings.komora_sync_ui_step_apply
                                    else -> KMR.strings.komora_sync_ui_step_preview
                                },
                            ),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(context.stringResource(KMR.strings.komora_sync_preview_consent), style = MaterialTheme.typography.bodySmall)
                        if (approved == null && !imported) {
                            Button(
                                enabled = loaded && !busy && enabled && syncCode.isNotBlank(),
                                onClick = { authorize(interactive = false, preview = true) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(context.stringResource(KMR.strings.komora_sync_preview_start)) }
                        } else {
                            OutlinedButton(
                                enabled = loaded && !busy && enabled && syncCode.isNotBlank(),
                                onClick = { authorize(interactive = false, preview = true) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(context.stringResource(KMR.strings.komora_sync_preview_start)) }
                        }
                        approved?.overview?.let { overview ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SyncCount(context.stringResource(KMR.strings.komora_sync_ui_pc), overview.pcOnly.size, Modifier.weight(1f))
                                SyncCount(context.stringResource(KMR.strings.komora_sync_ui_mobile), overview.androidOnly.size, Modifier.weight(1f))
                                SyncCount(context.stringResource(KMR.strings.komora_sync_ui_shared), overview.shared.size, Modifier.weight(1f))
                            }
                            Text(
                                context.stringResource(
                                    KMR.strings.komora_sync_ui_preview_details,
                                    overview.structureConflicts.size,
                                    overview.metadataDifferences.size,
                                    overview.pcPending,
                                    overview.androidPending,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (overview.structureConflicts.isNotEmpty()) {
                                Text(
                                    context.stringResource(KMR.strings.komora_sync_preview_conflicts, overview.structureConflicts.take(20).joinToString(", ")),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (!imported) {
                            Button(
                                enabled = loaded && !busy && enabled && approved != null && approvedCode == syncCode.trim(),
                                onClick = { confirmApply = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(context.stringResource(KMR.strings.komora_sync_initial_apply)) }
                        }
                        Text("기준점 설정 시 누락된 단편을 자동 등록합니다. 양쪽에서 기준점 설정을 실행하세요. 별점·선호 차이는 이후 동기화에서 처리하며 다운로드 파일은 공유하지 않습니다.", style = MaterialTheme.typography.bodySmall)
                        Button(
                            enabled = loaded && !busy && enabled && imported && syncCode.isNotBlank(),
                            onClick = { authorize(interactive = false, manual = true) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(context.stringResource(KMR.strings.komora_sync_setup)) }
                    }
                }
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
            }
        }
        // KMK <--
    }
}
