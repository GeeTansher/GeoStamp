package app.geostamp

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.geostamp.editor.EditorViewModel
import app.geostamp.location.PlacesDatabase
import app.geostamp.location.StaticMaps
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoExporter
import app.geostamp.stamp.ImportedFont
import app.geostamp.stamp.PresetStore
import app.geostamp.ui.EditorScreen
import app.geostamp.ui.PhotoSourcePicker
import app.geostamp.ui.GeoStampTheme

class MainActivity : ComponentActivity() {
    private val decoder by lazy { PhotoDecoder(application.contentResolver) }
    private val editor by viewModels<EditorViewModel> {
        viewModelFactory {
            initializer {
                val exporter = PhotoExporter(application.contentResolver, decoder, getString(R.string.source_label))
                val app = application
                EditorViewModel(
                    createSavedStateHandle(), exporter, decoder, PresetStore(app.filesDir),
                    PlacesDatabase.get(app).places(), StaticMaps.worker(app.cacheDir, BuildConfig.MAP_ORIGIN),
                ) { uri ->
                    requireNotNull(app.contentResolver.openInputStream(uri)).use { ImportedFont.read(it, app.cacheDir) }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val picker = rememberLauncherForActivityResult(PickVisualMedia(), editor::select)
            val logoPicker = rememberLauncherForActivityResult(PickVisualMedia(), editor::selectLogo)
            val document = rememberLauncherForActivityResult(CreateDocument("image/jpeg")) {
                if (it != null) editor.save(it)
            }
            GeoStampTheme {
                PhotoSourcePicker(
                    onGallery = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                    onCapture = editor::captured,
                ) { choose ->
                    EditorScreen(
                        state = editor.state.collectAsStateWithLifecycle().value,
                        decoder = decoder,
                        onPick = choose,
                        onPickLogo = { logoPicker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                        onAction = editor::action,
                        onSave = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) editor.save()
                            else document.launch(PhotoExporter.filename())
                        },
                        onDismissNotice = editor::dismissNotice,
                    )
                }
            }
        }
    }
}
