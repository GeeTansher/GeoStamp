package app.geostamp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.geostamp.access.FeatureAccess
import app.geostamp.editor.EditorViewModel
import app.geostamp.editor.Point
import app.geostamp.location.DeviceGeocoder
import app.geostamp.location.MapQuota
import app.geostamp.location.PlacesDatabase
import app.geostamp.location.StaticMaps
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoExporter
import app.geostamp.photo.photoDetails
import app.geostamp.project.ProjectHooks
import app.geostamp.project.ProjectStore
import app.geostamp.report.PhotoReport
import app.geostamp.stamp.ImportedFont
import app.geostamp.stamp.PresetStore
import app.geostamp.stamp.StampTypefaces
import app.geostamp.stamp.geoStampLogo
import app.geostamp.ui.EditorScreen
import app.geostamp.ui.DebugPlan
import app.geostamp.ui.PhotoSourcePicker
import app.geostamp.ui.GeoStampTheme
import app.geostamp.ui.LocalAddressLookup

class MainActivity : ComponentActivity() {
    private val decoder by lazy { PhotoDecoder(application.contentResolver) }
    private val addresses by lazy { DeviceGeocoder(application) }
    private val editor by viewModels<EditorViewModel> {
        viewModelFactory {
            initializer {
                val app = application
                val exporter = PhotoExporter(
                    app.contentResolver, decoder, app.resources.geoStampLogo(), StampTypefaces.bundled(app.assets),
                )
                val maps = StaticMaps.worker(app.cacheDir, BuildConfig.MAP_ORIGIN)
                val projects = ProjectStore(app.filesDir, object : ProjectHooks {
                    override fun thumbnail(uri: Uri) = decoder.thumbnail(uri)

                    override fun keepAccess(uri: Uri) {
                        runCatching {
                            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }

                    override fun cachedMap(point: Point) = maps.cached(point)
                })
                EditorViewModel(
                    createSavedStateHandle(), exporter, PresetStore(app.filesDir),
                    PlacesDatabase.get(app).places(), projects, maps, MapQuota(File(app.filesDir, "map-quota.txt")), addresses,
                    // Until billing is connected, debug builds are Premium (unless testing the free plan) and release builds are free.
                    access = FeatureAccess { BuildConfig.DEBUG && !app.debugPlan().getBoolean(FREE_PLAN, false) },
                    reports = PhotoReport(app, decoder),
                    readPhotoDetails = app.contentResolver::photoDetails,
                ) { uri ->
                    requireNotNull(app.contentResolver.openInputStream(uri)).use { ImportedFont.read(it, app.cacheDir) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        editor.refreshAccess()
    }

    override fun onStop() {
        editor.flushProject()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val picker = rememberLauncherForActivityResult(PickVisualMedia(), editor::select)
            val batchPicker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), editor::selectBatch)
            val document = rememberLauncherForActivityResult(CreateDocument("image/jpeg")) {
                if (it != null) editor.save(it)
            }
            var testingFree by remember { mutableStateOf(BuildConfig.DEBUG && application.debugPlan().getBoolean(FREE_PLAN, false)) }
            val debugPlan = if (BuildConfig.DEBUG) {
                DebugPlan(testingFree) { free ->
                    application.debugPlan().edit { putBoolean(FREE_PLAN, free) }
                    testingFree = free
                    editor.refreshAccess()
                }
            } else null
            GeoStampTheme {
                CompositionLocalProvider(LocalAddressLookup provides addresses) {
                    PhotoSourcePicker(
                        onGallery = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                        onBatch = {
                            if (editor.requestBatchAccess()) {
                                batchPicker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                            }
                        },
                        onCapture = editor::captured,
                    ) { choose ->
                        EditorScreen(
                            state = editor.state.collectAsStateWithLifecycle().value,
                            decoder = decoder,
                            onPick = choose,
                            onAction = editor::action,
                            onSave = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) editor.save()
                                else document.launch(PhotoExporter.filename())
                            },
                            onDismissNotice = editor::dismissNotice,
                            debugPlan = debugPlan,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val FREE_PLAN = "free"

        // Debug builds only: lets the free-plan limits be tried on a device before billing exists.
        fun Context.debugPlan() = getSharedPreferences("debug-plan", Context.MODE_PRIVATE)
    }
}
