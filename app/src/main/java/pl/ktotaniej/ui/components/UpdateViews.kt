package pl.ktotaniej.ui.components

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import pl.ktotaniej.BuildConfig
import pl.ktotaniej.R
import pl.ktotaniej.ui.LocalRepo
import pl.ktotaniej.ui.LocalSnackbar
import pl.ktotaniej.update.DownloadState
import pl.ktotaniej.update.LocalUpdates
import pl.ktotaniej.update.UpdateInfo
import pl.ktotaniej.update.UpdateInstaller
import pl.ktotaniej.update.UpdateNotifications
import pl.ktotaniej.update.UpdateProblem

/**
 * Baner „Dostępna nowa wersja” nad wyszukiwarką: lista zmian, pobieranie z paskiem postępu, błędy.
 * Bez własnego stanu – stan i akcje podaje [UpdateBannerHost] (albo test zrzutów ekranu).
 */
@Composable
fun UpdateBanner(
    info: UpdateInfo,
    download: DownloadState,
    installing: Boolean,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpenPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp)) {
            val onColor = MaterialTheme.colorScheme.onPrimaryContainer
            Text(stringResource(R.string.update_available, info.versionName), fontWeight = FontWeight.Bold, color = onColor)
            if (info.notes.isNotBlank()) {
                Spacer(Modifier.padding(top = 4.dp))
                Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.labelMedium, color = onColor)
                Text(
                    info.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = onColor,
                    maxLines = 6,
                    modifier = Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()),
                )
            }
            when (download) {
                is DownloadState.Running -> {
                    Spacer(Modifier.padding(top = 8.dp))
                    LinearProgressIndicator(progress = { download.progress }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.update_downloading, (download.progress * 100).toInt()),
                            style = MaterialTheme.typography.bodySmall,
                            color = onColor,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onCancel) { Text(stringResource(R.string.update_cancel)) }
                    }
                }
                is DownloadState.Ready -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (installing) {
                        Text(stringResource(R.string.update_installing), color = onColor, modifier = Modifier.padding(vertical = 12.dp))
                    } else {
                        TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) }
                        Button(onClick = onInstall) { Text(stringResource(R.string.update_install)) }
                    }
                }
                is DownloadState.Failed -> {
                    Spacer(Modifier.padding(top = 6.dp))
                    Text(
                        stringResource(problemText(download.problem)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) }
                        if (download.problem == UpdateProblem.WRONG_SIGNATURE) {
                            Button(onClick = onOpenPage) { Text(stringResource(R.string.update_open_page)) }
                        } else {
                            Button(onClick = onRetry) { Text(stringResource(R.string.update_retry)) }
                        }
                    }
                }
                DownloadState.Idle -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onSkip) { Text(stringResource(R.string.update_skip)) }
                    TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) }
                    Button(onClick = onUpdate) { Text(stringResource(R.string.update_now)) }
                }
            }
        }
    }
}

private fun problemText(p: UpdateProblem): Int = when (p) {
    UpdateProblem.NETWORK -> R.string.update_failed_network
    UpdateProblem.WIFI_ONLY -> R.string.update_failed_wifi
    UpdateProblem.WRONG_SIGNATURE -> R.string.update_wrong_key
    UpdateProblem.BAD_FILE, UpdateProblem.WRONG_PACKAGE, UpdateProblem.NOT_NEWER -> R.string.update_failed_file
}

/** Baner i okna aktualizacji (tylko gdy aplikacja sama się aktualizuje – [LocalUpdates]). */
@Composable
fun UpdateBannerHost(modifier: Modifier = Modifier) {
    val controller = LocalUpdates.current ?: return
    val repo = LocalRepo.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val data by repo.data.collectAsStateWithLifecycle()
    val available by controller.updater.available.collectAsStateWithLifecycle()
    val download by controller.updater.download.collectAsStateWithLifecycle()
    val postponed by controller.postponed.collectAsStateWithLifecycle()
    val installing by controller.installing.collectAsStateWithLifecycle()
    val installError by controller.installError.collectAsStateWithLifecycle()
    val justUpdated by controller.justUpdated.collectAsStateWithLifecycle()

    var wrongKey by remember { mutableStateOf(false) }
    var askPermission by remember { mutableStateOf(false) }
    var waitingForPermission by rememberSaveable { mutableStateOf(false) }
    // „Aktualizuj”: po pobraniu od razu instalujemy
    var installWhenReady by remember { mutableStateOf(false) }

    val openPage = {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.RELEASES_URL))) }
        Unit
    }
    fun install(file: java.io.File) {
        if (UpdateInstaller.canInstall(context)) controller.install(file) else askPermission = true
    }

    LaunchedEffect(download, installWhenReady) {
        val d = download
        if (installWhenReady && d is DownloadState.Ready) {
            installWhenReady = false
            install(d.file)
        } else if (d is DownloadState.Failed) installWhenReady = false
    }
    // powrót z ustawień „Instalowanie nieznanych aplikacji” – instalacja rusza sama
    LifecycleResumeEffect(waitingForPermission) {
        val d = download
        if (waitingForPermission && UpdateInstaller.canInstall(context) && d is DownloadState.Ready) {
            waitingForPermission = false
            controller.install(d.file)
        }
        onPauseOrDispose { }
    }
    val failedText = installError?.let { stringResource(R.string.update_failed_install, it) }
    LaunchedEffect(failedText) {
        if (failedText != null) {
            snackbar.showSnackbar(failedText)
            controller.dismissInstallError()
        }
    }

    val info = available
    val busy = download !is DownloadState.Idle
    if (info != null && info.versionCode != postponed && (busy || controller.updater.shouldOffer(info, data.settings.skippedUpdate))) {
        UpdateBanner(
            info = info,
            download = download,
            installing = installing,
            onUpdate = {
                if (controller.updater.signatureMatches(info) == false) {
                    wrongKey = true
                } else {
                    installWhenReady = true
                    controller.startDownload(info)
                }
            },
            onInstall = { (download as? DownloadState.Ready)?.let { install(it.file) } },
            onLater = {
                controller.postpone(info)
                controller.retry()
            },
            onSkip = { controller.skip(info) },
            onCancel = { controller.cancelDownload() },
            onRetry = { controller.retry() },
            onOpenPage = openPage,
            modifier = modifier,
        )
    }

    if (wrongKey) {
        AlertDialog(
            onDismissRequest = { wrongKey = false },
            title = { Text(stringResource(R.string.update_wrong_key_title)) },
            text = { Text(stringResource(R.string.update_wrong_key)) },
            confirmButton = { TextButton(onClick = { wrongKey = false; openPage() }) { Text(stringResource(R.string.update_open_page)) } },
            dismissButton = { TextButton(onClick = { wrongKey = false }) { Text(stringResource(R.string.update_close)) } },
        )
    }
    if (askPermission) {
        AlertDialog(
            onDismissRequest = { askPermission = false },
            title = { Text(stringResource(R.string.update_permission_title)) },
            text = { Text(stringResource(R.string.update_permission_text)) },
            confirmButton = {
                TextButton(onClick = {
                    askPermission = false
                    waitingForPermission = true
                    runCatching { context.startActivity(UpdateInstaller.permissionIntent(context)) }
                }) { Text(stringResource(R.string.update_permission_open)) }
            },
            dismissButton = { TextButton(onClick = { askPermission = false }) { Text(stringResource(R.string.update_cancel)) } },
        )
    }
    justUpdated?.let { notes ->
        AlertDialog(
            onDismissRequest = { controller.dismissJustUpdated() },
            title = { Text(stringResource(R.string.updated_to, BuildConfig.VERSION_NAME)) },
            text = if (notes.isNotBlank()) {
                { Text(notes, modifier = Modifier.verticalScroll(rememberScrollState())) }
            } else null,
            confirmButton = { TextButton(onClick = { controller.dismissJustUpdated() }) { Text(stringResource(R.string.update_ok)) } },
        )
    }
}

/** Zakładka Sklepy: wersja aplikacji i ustawienia aktualizacji. */
@Composable
fun UpdateSettingsSection() {
    SectionTitle(stringResource(R.string.update_section), Modifier.padding(top = 16.dp, bottom = 4.dp))
    Text(
        stringResource(R.string.update_version, BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val controller = LocalUpdates.current ?: return
    val repo = LocalRepo.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val data by repo.data.collectAsStateWithLifecycle()
    val s = data.settings
    // zgoda na powiadomienia (Android 13+) – dopiero gdy użytkownik je włącza
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) repo.updateSettings { it.copy(updateNotifications = true) }
    }
    val latest = stringResource(R.string.update_latest)
    val failed = stringResource(R.string.update_check_failed)

    SettingSwitch(stringResource(R.string.update_auto), s.autoUpdateCheck) { on ->
        repo.updateSettings { it.copy(autoUpdateCheck = on) }
        controller.schedule(on)
    }
    SettingSwitch(stringResource(R.string.update_wifi), s.updateWifiOnly) { on ->
        repo.updateSettings { it.copy(updateWifiOnly = on) }
    }
    SettingSwitch(stringResource(R.string.update_notify), s.updateNotifications && UpdateNotifications.allowed(context)) { on ->
        if (on && Build.VERSION.SDK_INT >= 33 && !UpdateNotifications.allowed(context)) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            repo.updateSettings { it.copy(updateNotifications = on) }
        }
    }
    OutlinedButton(onClick = {
        scope.launch {
            controller.checkNow()
                .onSuccess { info -> if (info == null) snackbar.showSnackbar(latest) }
                .onFailure { snackbar.showSnackbar(failed) }
        }
    }, modifier = Modifier.padding(top = 4.dp)) { Text(stringResource(R.string.update_check_now)) }
}

/** Wiersz ustawienia z przełącznikiem (cały wiersz klikalny). */
@Composable
fun SettingSwitch(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
