package com.thermalscope.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermalscope.app.R
import com.thermalscope.app.thermal.CapturedPhoto
import com.thermalscope.app.ui.str
import com.thermalscope.app.ui.theme.ThermalBg
import com.thermalscope.app.ui.theme.ThermalHotRed
import com.thermalscope.app.ui.theme.ThermalSurface
import com.thermalscope.app.ui.theme.ThermalSurfaceVariant
import com.thermalscope.app.ui.theme.ThermalTextPrimary
import com.thermalscope.app.ui.theme.ThermalTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    photos: List<CapturedPhoto>,
    onBack: () -> Unit,
    onDelete: (CapturedPhoto, (IntentSender) -> Unit) -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    var selectedPhoto by remember { mutableStateOf<CapturedPhoto?>(null) }
    val shareTitle = str(R.string.share_chooser_title)

    val deleteApprovalLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            selectedPhoto = null
            onRefresh()
        }
    }

    BackHandler {
        if (selectedPhoto != null) selectedPhoto = null else onBack()
    }

    Scaffold(
        containerColor = ThermalBg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = selectedPhoto?.name ?: str(R.string.gallery_title, photos.size),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectedPhoto != null) selectedPhoto = null else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = str(R.string.cd_back))
                    }
                },
                actions = {
                    selectedPhoto?.let { photo ->
                        IconButton(onClick = {
                            runCatching {
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/jpeg"
                                    putExtra(Intent.EXTRA_STREAM, photo.uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, shareTitle))
                            }
                        }) {
                            Icon(Icons.Outlined.Share, contentDescription = str(R.string.cd_share))
                        }
                        IconButton(onClick = {
                            selectedPhoto = null
                            onDelete(photo) { intentSender ->
                                deleteApprovalLauncher.launch(
                                    IntentSenderRequest.Builder(intentSender).build()
                                )
                            }
                        }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = str(R.string.cd_delete), tint = ThermalHotRed)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ThermalSurface,
                    titleContentColor = ThermalTextPrimary,
                    navigationIconContentColor = ThermalTextPrimary,
                    actionIconContentColor = ThermalTextPrimary
                )
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = selectedPhoto,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            label = "gallery_detail_transition"
        ) { detail ->
            if (detail != null) {
                val fullImg by produceState<ImageBitmap?>(null, detail.uri) {
                    value = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openInputStream(detail.uri)?.use {
                                BitmapFactory.decodeStream(it)?.asImageBitmap()
                            }
                        }.getOrNull()
                    }
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (fullImg != null) {
                        Image(
                            bitmap = fullImg!!,
                            contentDescription = detail.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                    } else {
                        Text(str(R.string.gallery_loading), color = ThermalTextSecondary)
                    }
                }
            } else if (photos.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(str(R.string.gallery_empty), color = ThermalTextSecondary)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                ) {
                    items(photos, key = { it.id }) { photo ->
                        val thumb by produceState<ImageBitmap?>(null, photo.uri) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    context.contentResolver.openInputStream(photo.uri)?.use {
                                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                        BitmapFactory.decodeStream(it, null, opts)?.asImageBitmap()
                                    }
                                }.getOrNull()
                            }
                        }
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ThermalSurfaceVariant)
                                .clickable { selectedPhoto = photo },
                            contentAlignment = Alignment.Center
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb!!,
                                    contentDescription = photo.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
