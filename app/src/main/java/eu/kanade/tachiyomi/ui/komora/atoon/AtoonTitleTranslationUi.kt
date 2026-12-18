package eu.kanade.tachiyomi.ui.komora.atoon

// KMK -->
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.kmk.KMR

@Composable
internal fun AtoonTranslationSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(AtoonTitleTranslations.model(context)) }
    var hasKey by remember { mutableStateOf(AtoonTitleTranslations.hasKey(context)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    Text(context.stringResource(KMR.strings.komora_translate_settings), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Text(context.stringResource(KMR.strings.komora_translate_privacy), style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        value = key,
        onValueChange = { key = it; message = "" },
        label = { Text(context.stringResource(KMR.strings.komora_translate_api_key)) },
        placeholder = { Text(context.stringResource(if (hasKey) KMR.strings.komora_translate_key_saved else KMR.strings.komora_translate_key_missing)) },
        visualTransformation = PasswordVisualTransformation(),
        enabled = !busy,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = model,
        onValueChange = { model = it; message = "" },
        label = { Text(context.stringResource(KMR.strings.komora_translate_model)) },
        enabled = !busy,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    AtoonTitleTranslations.saveSettings(context, key.trim(), model.trim())
                    key = ""
                    model = AtoonTitleTranslations.model(context)
                    hasKey = AtoonTitleTranslations.hasKey(context)
                    message = context.stringResource(KMR.strings.komora_translate_saved)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AtoonTitleTranslations.TranslationFailure) {
                    message = context.stringResource(
                        when (e.kind) {
                            "key_format" -> KMR.strings.komora_translate_key_format_error
                            "model_format" -> KMR.strings.komora_translate_model_format_error
                            else -> KMR.strings.komora_translate_settings_error
                        },
                    )
                } catch (_: Exception) {
                    message = context.stringResource(KMR.strings.komora_translate_settings_error)
                } finally {
                    busy = false
                }
            }
        }) { Text(context.stringResource(KMR.strings.komora_sync_custom_save)) }
        TextButton(enabled = hasKey && !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    AtoonTitleTranslations.removeKey(context)
                    key = ""
                    message = context.stringResource(KMR.strings.komora_translate_key_missing)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    message = context.stringResource(KMR.strings.komora_translate_settings_error)
                } finally {
                    hasKey = AtoonTitleTranslations.hasKey(context)
                    busy = false
                }
            }
        }) { Text(context.stringResource(KMR.strings.komora_translate_remove_key)) }
    }
    if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun AtoonTitleTranslationButton(id: String, original: String, styled: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val titles by AtoonTitleTranslations.titles.collectAsState()
    val saved = titles[id]?.takeIf { it.original == original }
    var busy by remember(id, original) { mutableStateOf(false) }
    var pending by remember(id, original) { mutableStateOf<String?>(null) }
    var error by remember(id, original) { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { AtoonTitleTranslations.load(context) }
    val translateAction: () -> Unit = {
            busy = true
            error = null
            scope.launch {
                try {
                    pending = AtoonTitleTranslations.translate(context, original)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AtoonTitleTranslations.TranslationFailure) {
                    error = context.stringResource(
                        when (e.kind) {
                            "key" -> KMR.strings.komora_translate_key_error
                            "model" -> KMR.strings.komora_translate_model_error
                            "quota" -> KMR.strings.komora_translate_quota
                            "blocked" -> KMR.strings.komora_translate_blocked
                            else -> KMR.strings.komora_translate_error
                        },
                    )
                } catch (_: Exception) {
                    error = context.stringResource(KMR.strings.komora_translate_error)
                } finally {
                    busy = false
                }
            }
    }
    val label = context.stringResource(when {
        busy -> KMR.strings.komora_translate_busy
        saved != null -> KMR.strings.komora_translate_again
        else -> KMR.strings.komora_translate_action
    })
    val resetAction: @Composable () -> Unit = {
        if (saved != null) TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    AtoonTitleTranslations.save(context, id, original, null)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error = context.stringResource(KMR.strings.komora_translate_error)
                } finally {
                    busy = false
                }
            }
        }) { Text(context.stringResource(KMR.strings.komora_translate_reset)) }
    }
    if (styled) {
        Column {
            FilledTonalButton(
                onClick = translateAction,
                enabled = !busy && original.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(label, Modifier.padding(start = 6.dp))
            }
            resetAction()
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = !busy && original.isNotBlank(), onClick = translateAction) { Text(label) }
            resetAction()
        }
    }
    if (saved != null) Text(original, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    pending?.let { value ->
        AlertDialog(
            onDismissRequest = { if (!busy) pending = null },
            title = { Text(context.stringResource(KMR.strings.komora_translate_preview)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(original, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.titleMedium)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            AtoonTitleTranslations.save(context, id, original, value)
                            pending = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            pending = null
                            error = context.stringResource(KMR.strings.komora_translate_error)
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(context.stringResource(KMR.strings.komora_sync_custom_save)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pending = null }) { Text(context.stringResource(KMR.strings.komora_sync_initial_cancel)) }
            },
        )
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}
// KMK <--
