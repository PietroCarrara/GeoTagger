package com.carraraproductions.geotagger

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import coil3.compose.AsyncImage
import com.carraraproductions.geotagger.ui.theme.GeoTaggerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class PhotoInfo(
    val uri: Uri,
    val name: String, // User-friendly name of the image
    val dateTaken: LocalDateTime,
)

data class PhotoInfoWithGPS(
    val uri: Uri,
    val name: String, // User-friendly name of the image
    val dateTaken: LocalDateTime,
    val latLon: Pair<Double, Double>,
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

    var photosWithGps by remember { mutableStateOf<List<PhotoInfoWithGPS>>(emptyList()) }
    var photosWithoutGps by remember { mutableStateOf<List<PhotoInfo>>(emptyList()) }
    var matches by remember { mutableStateOf<List<Pair<PhotoInfo, PhotoInfoWithGPS>>>(emptyList()) }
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
                photosWithGps = allPhotos.first
                photosWithoutGps = allPhotos.second
                isScanning = false
                statusMessage = "Found ${photosWithGps.size + photosWithoutGps.size} images."
            }
        } else {
            statusMessage = "Permissions denied. Cannot access gallery."
        }
    }

    // Launcher for Scoped Storage write permission request (Android 11+)
    val writeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            scope.launch {
                statusMessage = "Applying GPS updates..."
                isScanning = true
                val updatedCount = applyGpsUpdates(context, matches.take(2000))
                matches = matches.drop(2000)
                isScanning = false
                statusMessage = "Successfully updated $updatedCount images!"
            }
        } else {
            statusMessage = "Write permission was denied."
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
                            photosWithGps = allPhotos.first
                            photosWithoutGps = allPhotos.second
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
                        scope.launch {
                            statusMessage = "Finding matches..."
                            isScanning = true
                            matches = findMatches(photosWithGps, photosWithoutGps)
                            isScanning = false
                            statusMessage = "Found ${matches.size} potential matches!"

                        }
                    },
                    enabled = !isScanning
                ) {
                    Text("Find Matches by Time")
                }
            }

            if (matches.isNotEmpty()) {
                Button(
                    onClick = {
                        // Request user permission to modify files
                        val urisToModify = matches.take(2000).map { it.first.uri }
                        val pendingIntent = MediaStore.createWriteRequest(context.contentResolver, urisToModify)
                        writeLauncher.launch(IntentSenderRequest.Builder(pendingIntent).build())
                    },
                    enabled = !isScanning
                ) {
                    Text("Apply GPS to ${if (matches.size <= 2000) matches.size else "the first 2000"} Photos")
                }
            }

            HorizontalDivider()

            Text("Matches Found", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Start))
            
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(matches) { pair ->
                    val (photo, match) = pair
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(modifier = Modifier.height(256.dp).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AsyncImage(model = photo.uri, contentDescription = null, modifier = Modifier.weight(1f), contentScale = ContentScale.Crop)
                            AsyncImage(model = match.uri, contentDescription = null, modifier = Modifier.weight(1f), contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
    }
}

suspend fun scanPhotos(context: Context): Pair<List<PhotoInfoWithGPS>, List<PhotoInfo>> = withContext(Dispatchers.IO) {
    val photosWithGPS = mutableListOf<PhotoInfoWithGPS>()
    val photosWithoutGPS = mutableListOf<PhotoInfo>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME
    )

    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    context.contentResolver.query(
        collection,
        projection,
        null,
        null,
        "${MediaStore.Images.Media.DATE_TAKEN} ASC" // IMPORTANT: We must guarantee ordered insertion in the resulting lists
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idColumn)
            val name = cursor.getString(nameColumn)
            val uri = ContentUris.withAppendedId(collection, id)

            try {
                // To read GPS metadata on Android 10+, we must request the original URI
                val photoUri = MediaStore.setRequireOriginal(uri)
                context.contentResolver.openInputStream(photoUri)?.use { input ->
                    val exif = ExifInterface(input)
                    val exifDateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: return@use
                    val dateTime = LocalDateTime.parse(exifDateTime, DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))

                    val latLong = exif.latLong
                    if (latLong != null && latLong.size >= 2) {
                        photosWithGPS.add(PhotoInfoWithGPS(uri, name, dateTime, Pair(latLong[0], latLong[1])))
                    } else {
                        photosWithoutGPS.add(PhotoInfo(uri, name, dateTime))
                    }
                }
            } catch (e: Exception) {
                Log.e("scanPhotos", "Error reading metadata for $uri", e)
            }
        }
    }
    Pair(photosWithGPS, photosWithoutGPS)
}

suspend fun findMatches(photosWithGPS: List<PhotoInfoWithGPS>, photosWithoutGPS: List<PhotoInfo>): List<Pair<PhotoInfo, PhotoInfoWithGPS>> = withContext(Dispatchers.Default) {
    val matches = mutableListOf<Pair<PhotoInfo, PhotoInfoWithGPS>>()
    for (nonGps in photosWithoutGPS) {
        val rule1Match = photosWithGPS.minByOrNull { Duration.between(it.dateTaken, nonGps.dateTaken).abs() }
        if (rule1Match != null && Duration.between(rule1Match.dateTaken, nonGps.dateTaken).abs() <= Duration.ofHours(2)) {
            matches.add(Pair(nonGps, rule1Match))
        }
    }
    matches
}

/**
 * Commits the GPS data from the matched photos to the target image files.
 */
suspend fun applyGpsUpdates(context: Context, matches: List<Pair<PhotoInfo, PhotoInfoWithGPS>>): Int = withContext(Dispatchers.IO) {
    var count = 0
    for ((target, source) in matches) {
        try {
            // Open for read-write access
            context.contentResolver.openFileDescriptor(target.uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                exif.setLatLong(source.latLon.first, source.latLon.second)
                exif.saveAttributes()
                count++
            }
        } catch (e: Exception) {
            Log.e("applyGpsUpdates", "Failed to update GPS for ${target.uri}", e)
        }
    }
    count
}
