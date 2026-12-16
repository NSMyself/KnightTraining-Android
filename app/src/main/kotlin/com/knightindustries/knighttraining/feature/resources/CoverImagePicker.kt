package com.knightindustries.knighttraining.feature.resources

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.knightindustries.knighttraining.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * A tappable cover (iOS `CoverImagePicker`): Take Photo (with a camera), Choose from Library and,
 * once there is one, Remove Image, in a bottom sheet; straight to the photo picker when that would
 * be the only choice. A new image replaces the old one, whose local file is deleted; cancelling
 * changes nothing. With an [accessory] (the Add forms' "Add cover image" row) the whole row is the
 * tap target.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverImagePicker(
    imageUrl: String?,
    kindCode: String,
    onChange: (String?) -> Unit,
    thumbnailWidth: Int = 56,
    accessory: (@Composable RowScope.() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var captureFile by rememberSaveable { mutableStateOf<String?>(null) }

    fun replace(newUrl: String?) {
        val previous = imageUrl
        onChange(newUrl)
        CoverImages.deleteIfLocal(context, previous)
    }

    val library = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        saving = true
        scope.launch {
            CoverImages.saveFromLibrary(context, picked)?.let(::replace)
            saving = false
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = captureFile?.let(::File) ?: return@rememberLauncherForActivityResult
        captureFile = null
        if (!taken) {
            file.delete()
            return@rememberLauncherForActivityResult
        }
        saving = true
        scope.launch {
            CoverImages.saveCaptured(context, file)?.let(::replace)
            saving = false
        }
    }

    fun openLibrary() = library.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    Row(
        Modifier.fillMaxWidth().clickable(enabled = !saving) { if (hasCamera || imageUrl != null) choosing = true else openLibrary() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            CoverThumbnail(imageUrl, kindCode, Modifier.width(thumbnailWidth.dp))
            if (saving) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        accessory?.invoke(this)
    }

    if (choosing) {
        ModalBottomSheet(onDismissRequest = { choosing = false }) {
            Column(Modifier.navigationBarsPadding()) {
                @Composable
                fun Option(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) = ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(icon, contentDescription = null, tint = tint) },
                    headlineContent = { Text(stringResource(label), color = tint) },
                    modifier = Modifier.clickable { choosing = false; onClick() },
                )
                if (hasCamera) {
                    Option(Icons.Rounded.PhotoCamera, R.string.take_photo) {
                        val (file, uri) = CoverImages.newCapture(context)
                        captureFile = file.absolutePath
                        try {
                            camera.launch(uri)
                        } catch (missing: ActivityNotFoundException) {
                            captureFile = null
                            file.delete()
                            openLibrary()
                        }
                    }
                }
                Option(Icons.Rounded.PhotoLibrary, R.string.choose_from_library) { openLibrary() }
                if (imageUrl != null) Option(Icons.Rounded.Delete, R.string.remove_image, MaterialTheme.colorScheme.error) { replace(null) }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** Covers the user picked or photographed: app storage, as `file://` URIs. */
object CoverImages {
    /** A full camera frame is ~12 MP; a cover shows a few hundred dp wide at most (iOS: 1600 px, JPEG 0.85). */
    private const val MAX_DIMENSION = 1600
    private const val JPEG_QUALITY = 85

    private fun coversDir(context: Context) = File(context.filesDir, "covers").apply { mkdirs() }

    /** A file for the camera to write into, shared through the app's FileProvider. */
    fun newCapture(context: Context): Pair<File, Uri> {
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        return file to FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /** The library's image, copied as-is: the picker's URI only lasts this session. */
    suspend fun saveFromLibrary(context: Context, picked: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(coversDir(context), "${UUID.randomUUID()}.jpg")
            context.contentResolver.openInputStream(picked)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    /** A camera shot, upright, scaled to [MAX_DIMENSION] on its longest side and re-encoded; the capture is deleted. */
    suspend fun saveCaptured(context: Context, capture: File): String? = withContext(Dispatchers.IO) {
        try {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(capture.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_DIMENSION) sample *= 2
                val decoded = BitmapFactory.decodeFile(capture.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
                val upright = rotated(decoded, ExifInterface(capture.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
                val scaled = downscaled(upright)
                val file = File(coversDir(context), "${UUID.randomUUID()}.jpg")
                file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                Uri.fromFile(file).toString()
            }.getOrNull()
        } finally {
            capture.delete()
        }
    }

    private fun rotated(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }

    private fun downscaled(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_DIMENSION) return bitmap
        val scale = MAX_DIMENSION.toFloat() / longest
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
    }

    /** Deletes a cover this app stored; remote URLs and anything outside `covers/` are left alone. */
    fun deleteIfLocal(context: Context, url: String?) {
        val path = url?.let { runCatching { Uri.parse(it) }.getOrNull() }?.takeIf { it.scheme == "file" }?.path ?: return
        val file = File(path)
        if (file.parentFile?.canonicalPath == coversDir(context).canonicalPath) file.delete()
    }
}
