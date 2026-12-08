package com.mizz.player

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.documentfile.provider.DocumentFile
import com.mizz.player.library.model.Playlist
import com.mizz.player.ui.MainViewModel
import com.mizz.player.ui.navigation.MizzAppShell
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var pendingCoverPlaylist: Playlist? = null

    private val standardPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            viewModel.rescanLibrary()
        }
    }

    private val safFolderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                try {
                    contentResolver.takePersistableUriPermission(
                        treeUri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                }
            }
            val displayName = DocumentFile.fromTreeUri(this, treeUri)?.name ?: treeUri.lastPathSegment ?: "Music Folder"
            viewModel.addSafFolder(treeUri.toString(), displayName)
        }
    }

    private val playlistCoverPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { imageUri: Uri? ->
        val target = pendingCoverPlaylist
        pendingCoverPlaylist = null
        if (imageUri != null && target != null) {
            viewModel.setPlaylistCustomCover(target, imageUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )

        requestStandardAndroidPermissions()

        setContent {
            MizzAppShell(
                viewModel = viewModel,
                onRequestStandardPermissions = ::requestStandardAndroidPermissions,
                onPickSafFolder = { safFolderPickerLauncher.launch(null) },
                onPickPlaylistCover = { playlist ->
                    pendingCoverPlaylist = playlist
                    playlistCoverPickerLauncher.launch("image/*")
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshHardwareTelemetry()
    }

    private fun requestStandardAndroidPermissions() {
        val toRequest = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        standardPermissionsLauncher.launch(toRequest.toTypedArray())
    }
}
