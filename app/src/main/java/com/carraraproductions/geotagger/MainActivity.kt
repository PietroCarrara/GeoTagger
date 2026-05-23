package com.carraraproductions.geotagger

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.carraraproductions.geotagger.ui.theme.GeoTaggerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Data class representing a photo's metadata.
 */
data class PhotoInfo(
    val uri: Uri,
    val name: String,
    val dateTaken: Long?,
    val latitude: Double?,
    val longitude: Double?
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GeoTaggerTheme {
                GeoTaggerApp()
            }
        }
    }
}

@Composable
fun GeoTaggerApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var photosWithGps by remember { mutableStateOf<List<PhotoInfo>>(emptyList()) }
    var photosWithoutGps by remember { mutableStateOf<List<PhotoInfo>>(emptyList()) }
    var matches by remember { mutableStateOf<List<Pair<PhotoInfo, PhotoInfo>>>(emptyList()) }
    var isScanning by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("Tap Scan to begin.") }

    // Required permissions based on OS version
    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            scope.launch {
                statusMessage = "Scanning storage..."
                isScanning = true
                val allPhotos = scanPhotos(context)
                photosWithGps = allPhotos.filter { it.latitude != null }
                photosWithoutGps = allPhotos.filter { it.latitude == null }
                isScanning = false
                statusMessage = "Found ${allPhotos.size} images."
            }
        } else {
            statusMessage = "Permissions denied. Cannot access gallery."
        }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .padding(16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("GeoTagger", style = MaterialTheme.typography.headlineMedium)

            Button(
                onClick = {
                    val allGranted = permissions.all {
                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                    }
                    if (allGranted) {
                        scope.launch {
                            statusMessage = "Scanning storage..."
                            isScanning = true
                            val allPhotos = scanPhotos(context)
                            photosWithGps = allPhotos.filter { it.latitude != null }
                            photosWithoutGps = allPhotos.filter { it.latitude == null }
                            isScanning = false
                            statusMessage = "Scan complete."
                        }
                    } else {
                        permissionLauncher.launch(permissions)
                    }
                },
                enabled = !isScanning
            ) {
                Text("Scan and Separate Images")
            }

            if (isScanning) {
                CircularProgressIndicator()
            }

            Text(statusMessage, style = MaterialTheme.typography.bodyMedium)

            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${photosWithGps.size}", style = MaterialTheme.typography.titleLarge)
                        Text("With GPS", style = MaterialTheme.typography.bodySmall)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${photosWithoutGps.size}", style = MaterialTheme.typography.titleLarge)
                        Text("Missing GPS", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (photosWithoutGps.isNotEmpty() && photosWithGps.isNotEmpty()) {
                Button(
                    onClick = {
                        matches = findMatches(photosWithGps, photosWithoutGps)
                        statusMessage = "Found ${matches.size} potential matches!"
                    }
                ) {
                    Text("Find Matches by Time")
                }
            }

            HorizontalDivider()

            Text("Images Missing GPS", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Start))
            
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(photosWithoutGps) { photo ->
                    val match = matches.find { it.first.uri == photo.uri }?.second
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(photo.name, style = MaterialTheme.typography.bodySmall)
                            if (match != null) {
                                Text("Match found! Suggested GPS from: ${match.name}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

suspend fun scanPhotos(context: Context): List<PhotoInfo> = withContext(Dispatchers.IO) {
    val photoList = mutableListOf<PhotoInfo>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.DATE_TAKEN
    )

    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    context.contentResolver.query(
        collection,
        projection,
        null,
        null,
        "${MediaStore.Images.Media.DATE_TAKEN} DESC"
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
        val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idColumn)
            val name = cursor.getString(nameColumn)
            val dateTaken = cursor.getLong(dateColumn)
            val uri = ContentUris.withAppendedId(collection, id)

            var lat: Double? = null
            var lon: Double? = null

            try {
                // To read GPS metadata on Android 10+, we must request the original URI
                val photoUri = MediaStore.setRequireOriginal(uri)
                context.contentResolver.openInputStream(photoUri)?.use { input ->
                    val exif = ExifInterface(input)
                    val latLong = exif.latLong
                    if (latLong != null && latLong.size >= 2) {
                        lat = latLong[0]
                        lon = latLong[1]
                    }
                }
            } catch (e: Exception) {
                // If setRequireOriginal fails or file is not accessible, 
                // we try reading without GPS if possible, but here we just leave lat/lon null
            }

            photoList.add(PhotoInfo(uri, name, if (dateTaken > 0) dateTaken else null, lat, lon))
        }
    }
    photoList
}

/**
 * Logic to find untagged photos that were taken near a tagged photo in time.
 */
fun findMatches(tagged: List<PhotoInfo>, untagged: List<PhotoInfo>): List<Pair<PhotoInfo, PhotoInfo>> {
    val matches = mutableListOf<Pair<PhotoInfo, PhotoInfo>>()
    val thresholdMs = 15 * 60 * 1000 // 15 minutes

    for (un in untagged) {
        val unTime = un.dateTaken ?: continue
        // Find the tagged photo closest in time
        val bestMatch = tagged
            .filter { it.dateTaken != null }
            .minByOrNull { abs(it.dateTaken!! - unTime) }

        if (bestMatch != null && abs(bestMatch.dateTaken!! - unTime) < thresholdMs) {
            matches.add(un to bestMatch)
        }
    }
    return matches
}
