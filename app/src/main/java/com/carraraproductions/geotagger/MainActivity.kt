package com.carraraproductions.geotagger

import android.Manifest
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
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.*

data class PhotoInfo(
    val uri: Uri,
    val name: String, // User-friendly name of the image (usually the filename without any directories)
    val dateTaken: LocalDateTime,
)

data class PhotoInfoWithGPS(
    val uri: Uri,
    val name: String, // User-friendly name of the image (usually the filename without any directories)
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
                statusMessage = "Found ${photosWithGps.size+photosWithoutGps.size} images."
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
                        matches = findMatches(photosWithGps, photosWithoutGps)
                        statusMessage = "Found ${matches.size} potential matches!"
                    }
                ) {
                    Text("Find Matches by Time")
                }
            }

            HorizontalDivider()

            Text("Matches Found", style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.Start))
            
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(matches) { pair ->
                    val (photo, match) = pair
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(photo.name, style = MaterialTheme.typography.bodySmall)
                            Text("Match found! Suggested GPS from: ${match.name}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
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

                    val exifDateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: continue
                    val dateTimeNullable = LocalDateTime.parse(exifDateTime, DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
                    val dateTime = dateTimeNullable ?: continue

                    val latLong = exif.latLong
                    if (latLong != null && latLong.size >= 2) {
                        val lat = latLong[0]
                        val lon = latLong[1]

                        photosWithGPS.add(PhotoInfoWithGPS(uri, name, dateTime, Pair(lat, lon)))
                    } else {
                        photosWithoutGPS.add(PhotoInfo(uri, name, dateTime))
                    }

                }
            } catch (e: Exception) {
                Log.e("scanPhotos", "Something went wrong when reading the image's metadata (uri: ${uri})", e)
            }
        }
    }

    Pair(photosWithGPS, photosWithoutGPS)
}

/**
 * NonGPS with GPS match rules:
 * - If a nonGPS picture is taken within 2 hours of a GPS picture, it's a match
 * - If a nonGPS picture is taken between two other CONSECUTIVE GPS pictures that are 1 kilometer apart from each other (irrespective of time), it's a match with the first one
 */
fun findMatches(photosWithGPS: List<PhotoInfoWithGPS>, photosWithoutGPS: List<PhotoInfo>): List<Pair<PhotoInfo, PhotoInfoWithGPS>> {
    val MAX_TEMPORAL_DISTANCE = Duration.ofHours(2)
    val MAX_DISTANCE_METERS = 1000.0

    val matches = mutableListOf<Pair<PhotoInfo, PhotoInfoWithGPS>>()
    val withGPSIterator = photosWithGPS.listIterator()
    val withoutGPSIterator = photosWithoutGPS.listIterator()

    var prevWithGPS: PhotoInfoWithGPS? = null
    var withGPS = withGPSIterator.next()
    var withoutGPS = withoutGPSIterator.next()

    while (true) {
        // Matching rule 1
        val picsTemporalDistance = Duration.between(withoutGPS.dateTaken, withGPS.dateTaken)
        if (picsTemporalDistance.abs() < MAX_TEMPORAL_DISTANCE) {
            matches.add(Pair(withoutGPS, withGPS))
        }
        // Matching rule 2
        else if (prevWithGPS != null && latLonDistanceMeters(withGPS.latLon, prevWithGPS.latLon) < MAX_DISTANCE_METERS && withoutGPS.dateTaken >= prevWithGPS.dateTaken && withoutGPS.dateTaken <= withGPS.dateTaken) {
            matches.add(Pair(withoutGPS, prevWithGPS))
        }

        // Advancing iterators
        if (withoutGPS.dateTaken < withGPS.dateTaken) {
            // If noGPS is behind, advance until it's close enough or ahead
            val nextWithoutGPS = advanceUntilTimeOrMore(withoutGPSIterator, withGPS.dateTaken.minus(MAX_TEMPORAL_DISTANCE))
            if (nextWithoutGPS != null) {
                withoutGPS = nextWithoutGPS
            } else {
                // No more nonGPS pictures that can go close to the pictures with GPS, give up
                break
            }
        } else if (withGPSIterator.hasNext()) {
            if (prevWithGPS != null) {
                val nextWithGPS = advanceUntilMaxDistance(withGPSIterator, prevWithGPS.latLon, MAX_DISTANCE_METERS)
                // Maybe we can advance the second GPS picture, but not the first, to broaden the 2nd rule matching area
                if (nextWithGPS != null) {
                    withGPS = nextWithGPS
                } else {
                    prevWithGPS = withGPS
                    withGPS = withGPSIterator.next()
                }
            } else {
                prevWithGPS = withGPS
                withGPS = withGPSIterator.next()
            }
        } else {
            break
        }
    }

    return matches
}


fun advanceUntilTimeOrMore(
    withoutGPSIterator: ListIterator<PhotoInfo>,
    dateTaken: LocalDateTime
): PhotoInfo? {
    while (withoutGPSIterator.hasNext()) {
        val next = withoutGPSIterator.next()
        if (next.dateTaken >= dateTaken) {
            return next
        }
    }

    return null
}

fun advanceUntilMaxDistance(
    withGPSIterator: ListIterator<PhotoInfoWithGPS>,
    origin: Pair<Double, Double>,
    maxDistanceMeters: Double
): PhotoInfoWithGPS? {
    var best: PhotoInfoWithGPS? = null

    while (withGPSIterator.hasNext()) {
        val next = withGPSIterator.next()
        if (latLonDistanceMeters(origin, next.latLon) < maxDistanceMeters) {
            best = next
        } else {
            // Return it to the correct state, since we can't advance (this is because this iterator lacks a peek method)
            withGPSIterator.previous()
            return best
        }
    }

    return best
}

fun latLonDistanceMeters(latLon: Pair<Double, Double>, latLon2: Pair<Double, Double>): Double {
    val r = 6371e3 // Earth radius in meters
    val phi1 = latLon.first * PI / 180
    val phi2 = latLon2.first * PI / 180
    val deltaPhi = (latLon2.first - latLon.first) * PI / 180
    val deltaLambda = (latLon2.second - latLon.second) * PI / 180

    val a = sin(deltaPhi / 2) * sin(deltaPhi / 2) +
            cos(phi1) * cos(phi2) *
            sin(deltaLambda / 2) * sin(deltaLambda / 2)
    val c = 2 * atan2(sqrt(a), sqrt(1 - a))

    return r * c // distance in meters
}
