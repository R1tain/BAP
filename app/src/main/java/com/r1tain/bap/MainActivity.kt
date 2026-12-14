package com.r1tain.bap

import android.app.ActivityManager.TaskDescription
import android.graphics.BitmapFactory
import android.os.Build
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import com.r1tain.bap.player.service.PlaybackService
import com.r1tain.bap.ui.BapApp

class MainActivity : ComponentActivity(), ServiceConnection {
    private val service = mutableStateOf<PlaybackService?>(null)
    private var sharedText by mutableStateOf<String?>(null)
    private var bound = false
    private var exportKey: String? = null
    private var pendingExport: android.net.Uri? = null
    private val logDestination = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) dispatchExport(uri)
    }

    private var pendingBackup: android.net.Uri? = null
    private var pendingRestore: android.net.Uri? = null
    private val backupDestination = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        pendingBackup = it
        dispatchPlaylists()
    }
    private val restoreSource = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        pendingRestore = it
        dispatchPlaylists()
    }

    fun backupPlaylists() = backupDestination.launch("Bap-playlists.json")
    fun restorePlaylists() = restoreSource.launch(arrayOf("application/json", "text/plain"))

    private fun dispatchPlaylists() {
        val player = service.value ?: return
        pendingBackup?.let(player::backupPlaylists)
        pendingRestore?.let(player::restorePlaylists)
        pendingBackup = null
        pendingRestore = null
    }

    fun exportLog() {
        exportKey = null
        logDestination.launch("Bap.log.txt")
    }

    private fun dispatchExport(uri: android.net.Uri) {
        pendingExport = uri
        val player = service.value ?: return
        val key = exportKey
        if (key == null) player.exportLog(uri) else player.engine.downloads.export(key, uri)
        pendingExport = null
        exportKey = null
    }

    private fun audioDestination(mime: String) = registerForActivityResult(
        ActivityResultContracts.CreateDocument(mime)
    ) { uri ->
        if (uri != null && exportKey != null) dispatchExport(uri) else exportKey = null
    }

    private val destination = audioDestination("audio/mp4")
    private val flacDestination = audioDestination("audio/flac")

    fun exportAudio(key: String, extension: String) {
        exportKey = key
        (if (extension == "flac") flacDestination else destination).launch("$key.$extension")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("share", sharedText)
        outState.putString("export", exportKey)
        outState.putString("pending", pendingExport?.toString())
        outState.putString("backup", pendingBackup?.toString())
        outState.putString("restore", pendingRestore?.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportKey = savedInstanceState?.getString("export")
        pendingExport = savedInstanceState?.getString("pending")?.let(android.net.Uri::parse)
        pendingBackup = savedInstanceState?.getString("backup")?.let(android.net.Uri::parse)
        pendingRestore = savedInstanceState?.getString("restore")?.let(android.net.Uri::parse)
        sharedText = if (savedInstanceState == null) intent.shareText() else savedInstanceState.getString("share")
        setContent {
            service.value?.let { player ->
                BapApp(player, sharedText) { sharedText = null }
            }
        }
    }

    private fun Intent.shareText(): String? {
        if (action != Intent.ACTION_SEND || type != "text/plain" ||
            flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.shareText()?.let { sharedText = it }
    }

    override fun onResume() {
        super.onResume()
        service.value?.engine?.timer?.calibrate()
    }

    @Suppress("DEPRECATION")
    private fun taskIcon(): TaskDescription {
        val label = applicationInfo.loadLabel(packageManager).toString()
        return when {
            Build.VERSION.SDK_INT >= 33 -> TaskDescription.Builder()
                .setLabel(label).setIcon(R.drawable.bap_task).build()
            Build.VERSION.SDK_INT >= 28 -> TaskDescription(label, R.drawable.bap_task)
            else -> TaskDescription(label, BitmapFactory.decodeResource(resources, R.drawable.bap_task))
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        setTaskDescription(taskIcon())
        val intent = Intent(this, PlaybackService::class.java).setAction(PlaybackService.LOCAL)
        bound = bindService(intent, this, BIND_AUTO_CREATE)
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        service.value = (binder as PlaybackService.LocalBinder).service
        pendingExport?.let(::dispatchExport)
        dispatchPlaylists()
    }

    override fun onServiceDisconnected(name: ComponentName) {
        service.value = null
    }

    override fun onDestroy() {
        if (bound) unbindService(this)
        bound = false
        service.value = null
        super.onDestroy()
    }
}
