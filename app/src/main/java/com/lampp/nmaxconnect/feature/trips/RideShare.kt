package com.lampp.nmaxconnect.feature.trips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.trips.Trip
import com.lampp.nmaxconnect.ui.theme.NmaxConnectTheme
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The shared image's width:height; the labels are the same in every language. */
private enum class ShareRatio(val value: Float, val label: String) {
    Story(9f / 16f, "9:16"),
    Portrait(4f / 5f, "4:5"),
    Square(1f, "1:1"),
}

/**
 * Full-screen share editor: the ride's numbers over its map (the default when it has a path), one of its photos or the
 * theme colour. The picture is pinched and dragged into place, the ratio and style picked from chips and previews.
 * The card is laid out at [DESIGN_WIDTH] whatever the screen and scaled to fit, so the image shared is the card at
 * that size (about 1,200 px wide) in every ratio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RideShareDialog(
    trip: Trip,
    path: List<GeoPoint>,
    loadPhoto: suspend (String, Int) -> ImageBitmap?,
    onAddPhotos: () -> Unit,
    onShare: (ImageBitmap) -> Unit,
    onDismiss: () -> Unit,
    /** True when saved, false when it failed, null when nothing happened yet (e.g. a permission was asked). */
    onSave: suspend (ImageBitmap) -> Boolean? = { null },
) {
    val hasMap = path.size >= 2
    var style by rememberSaveable { mutableStateOf(ShareStyle.Stats) }
    var ratio by rememberSaveable { mutableStateOf(ShareRatio.Portrait) }
    // MAP, NO_PHOTO or a photo's file name
    var choice by rememberSaveable { mutableStateOf(if (hasMap) MAP else trip.photos.firstOrNull() ?: NO_PHOTO) }
    // A photo added from here is the one the rider wants on the card.
    var photoCount by rememberSaveable { mutableIntStateOf(trip.photos.size) }
    LaunchedEffect(trip.photos.size) {
        if (trip.photos.size > photoCount) choice = trip.photos.last()
        photoCount = trip.photos.size
    }
    var crop by remember { mutableStateOf(ShareCrop()) }
    LaunchedEffect(choice) { crop = ShareCrop() }
    // The live map can't be captured with the card: its latest snapshot (taken each time it settles) stands in for the
    // previews, and covers it for the moment of the capture. A new ratio builds and frames the map anew.
    var mapShot by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(ratio) { mapShot = null }
    var capturing by remember { mutableStateOf(false) }
    val photo by produceState<ImageBitmap?>(null, choice) { value = choice.takeIf { it in trip.photos }?.let { loadPhoto(it, SHARE_PX) } }
    val background = if (choice == MAP) mapShot else photo
    val onMap = choice == MAP
    // The Route layout draws the ride as a line, but not over the map, which shows it already.
    val route = path.takeIf { !onMap }.orEmpty()
    val design = DpSize(DESIGN_WIDTH, DESIGN_WIDTH / ratio.value)
    val layer = rememberGraphicsLayer()
    val snackbarHostState = remember { SnackbarHostState() }

    suspend fun capture(): ImageBitmap {
        capturing = true
        withFrameNanos { } // the snapshot is drawn over the map
        withFrameNanos { }
        return layer.toImageBitmap().also { capturing = false }
    }

    // Full screen, not a sheet: dragging the picture would fight a sheet's swipe-to-close.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.trip_share)) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                )
            },
        ) { innerPadding ->
            Column(Modifier.fillMaxSize().padding(innerPadding).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                BoxWithConstraints(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val scale = min(maxWidth / design.width, maxHeight / design.height)
                    ShareCard(
                        trip,
                        style,
                        if (onMap) mapShot.takeIf { capturing } else photo,
                        crop,
                        Modifier.requiredSize(design)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                shape = RoundedCornerShape(CARD_CORNER / scale)
                                clip = true
                            }
                            // Inside the scale and the clip: the shared image is the card at full size, square-cornered.
                            .drawWithContent {
                                layer.record { this@drawWithContent.drawContent() }
                                drawLayer(layer)
                            }
                            // The map takes its own drag and pinch; a photo is framed here.
                            .photoGestures(photo.takeUnless { onMap }) { pan, zoom, picture, frame ->
                                crop = crop.transformed(pan, zoom, picture, frame)
                            },
                        route = route,
                        livePath = path.takeIf { hasMap },
                        showMap = onMap,
                        mapKey = ratio,
                        onMapShot = { mapShot = it },
                    )
                }
                if (background != null || onMap) {
                    Text(
                        stringResource(R.string.trip_share_crop_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                ) {
                    ShareRatio.entries.forEach { option ->
                        FilterChip(selected = option == ratio, onClick = { ratio = option }, label = { Text(option.label) })
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                ) {
                    ShareStyle.entries.forEach { option ->
                        StylePreview(trip, option, background, crop, route, design, selected = option == style) { style = option }
                    }
                }
                BackgroundChoices(
                    photos = trip.photos,
                    choice = choice,
                    map = mapShot,
                    hasMap = hasMap,
                    loadPhoto = loadPhoto,
                    onChoose = { choice = it },
                    onAddPhotos = onAddPhotos,
                )
                ShareButtons(
                    enabled = !onMap || mapShot != null, // the map's snapshot isn't in yet
                    snackbarHostState = snackbarHostState,
                    save = { onSave(capture()) },
                    share = { onShare(capture()) },
                )
            }
        }
    }
}

/**
 * The card at the size [modifier] gives it: [photo] (a photo, or the map's snapshot while captured) framed by [crop]
 * behind the numbers; under it the live map along [livePath], framed clear of the [style]'s text, shown when [showMap].
 */
@Composable
private fun ShareCard(
    trip: Trip,
    style: ShareStyle,
    photo: ImageBitmap?,
    crop: ShareCrop,
    modifier: Modifier = Modifier,
    route: List<GeoPoint> = emptyList(),
    livePath: List<GeoPoint>? = null,
    showMap: Boolean = false,
    mapKey: Any? = null,
    onMapShot: (ImageBitmap) -> Unit = {},
) {
    val pictured = photo != null || (livePath != null && showMap)
    // Over a picture the numbers are white on a dark scrim whatever the theme; the picture sets the colours, not the app.
    val content = if (pictured) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
    Box(modifier.background(MaterialTheme.colorScheme.primaryContainer)) {
        CardBackground(style, photo, crop, livePath, showMap, mapKey, onMapShot)
        CompositionLocalProvider(LocalContentColor provides content) {
            ShareOverlay(style, trip, route)
        }
    }
}

/** [ShareCard]'s layers under the numbers: the live map, the photo or plain cover over it, the style's scrim. */
@Composable
private fun BoxScope.CardBackground(
    style: ShareStyle,
    photo: ImageBitmap?,
    crop: ShareCrop,
    livePath: List<GeoPoint>?,
    showMap: Boolean,
    mapKey: Any?,
    onMapShot: (ImageBitmap) -> Unit,
) {
    if (livePath != null) {
        // A new [mapKey] (the card's ratio) is a new size: a fresh map, framed for it.
        key(mapKey) {
            RideMap(livePath, Modifier.matchParentSize(), clear = style.mapClear, interactive = true, onSnapshot = onMapShot)
        }
    }
    // The map stays loaded under another background, so coming back finds it as the rider left it; the cover takes
    // its touches. Over the map itself only while the card is captured: its snapshot, as the rider moved it.
    if (photo != null || (livePath != null && !showMap)) {
        Box(
            Modifier.matchParentSize()
                .background(MaterialTheme.colorScheme.primaryContainer)
                .pointerInput(Unit) { } // the topmost sibling gets the touch: not the map below
                .drawBehind { photo?.let { drawCropped(it, crop) } },
        )
    }
    if (photo != null || (livePath != null && showMap)) Box(Modifier.matchParentSize().background(style.scrim(SCRIM_ALPHA)))
}

/** The part of [image] that [crop] frames, stretched over the whole area. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCropped(image: ImageBitmap, crop: ShareCrop) {
    val src = crop.source(Size(image.width.toFloat(), image.height.toFloat()), size)
    val x = src.left.toInt().coerceIn(0, image.width - 1)
    val y = src.top.toInt().coerceIn(0, image.height - 1)
    drawImage(
        image,
        srcOffset = IntOffset(x, y),
        srcSize = IntSize(src.width.roundToInt().coerceIn(1, image.width - x), src.height.roundToInt().coerceIn(1, image.height - y)),
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
    )
}

/** The card in [style] at the [design] size, scaled to [PREVIEW_HEIGHT], so the preview is the real layout. */
@Composable
private fun StylePreview(
    trip: Trip,
    style: ShareStyle,
    background: ImageBitmap?,
    crop: ShareCrop,
    route: List<GeoPoint>,
    design: DpSize,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(style.label)
    val scale = PREVIEW_HEIGHT / design.height
    Surface(
        onClick = onClick,
        selected = selected,
        shape = MaterialTheme.shapes.medium,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.size(design * scale).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            ShareCard(
                trip,
                style,
                background,
                crop,
                Modifier.requiredSize(design).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
                route = route,
            )
        }
    }
}

/** Pinch and drag reframe [photo] ([onCrop] gets each change); none when null, so the map below keeps its gestures. */
private fun Modifier.photoGestures(photo: ImageBitmap?, onCrop: (pan: Offset, zoom: Float, picture: Size, frame: Size) -> Unit) =
    if (photo == null) {
        this
    } else {
        pointerInput(photo) {
            val picture = Size(photo.width.toFloat(), photo.height.toFloat())
            detectTransformGestures { _, pan, zoom, _ -> onCrop(pan, zoom, picture, size.toSize()) }
        }
    }

/** Save to the gallery (secondary, tonal) beside Share (primary); the save's outcome shows in a snackbar. */
@Composable
private fun ShareButtons(enabled: Boolean, snackbarHostState: SnackbarHostState, save: suspend () -> Boolean?, share: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 16.dp)) {
        FilledTonalButton(
            onClick = {
                scope.launch {
                    val saved = save() ?: return@launch // a permission was asked instead
                    val message = if (saved) R.string.trip_share_saved else R.string.trip_share_save_failed
                    snackbarHostState.showSnackbar(resources.getString(message))
                }
            },
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            Icon(Icons.Filled.Download, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.trip_share_save))
        }
        Button(onClick = { scope.launch { share() } }, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Icon(Icons.Filled.Share, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.trip_share_action))
        }
    }
}

/** No photo, the ride map (its snapshot once drawn), each photo, then a button to add more. */
@Composable
private fun BackgroundChoices(
    photos: List<String>,
    choice: String,
    map: ImageBitmap?,
    hasMap: Boolean,
    loadPhoto: suspend (String, Int) -> ImageBitmap?,
    onChoose: (String) -> Unit,
    onAddPhotos: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 12.dp),
    ) {
        PhotoChoice(selected = choice == NO_PHOTO, onClick = { onChoose(NO_PHOTO) }) {
            Icon(Icons.Filled.HideImage, contentDescription = stringResource(R.string.trip_share_no_photo))
        }
        if (hasMap) {
            val label = stringResource(R.string.trip_share_map)
            PhotoChoice(selected = choice == MAP, onClick = { onChoose(MAP) }) {
                map?.let { Image(it, label, Modifier.size(CHOICE_SIZE), contentScale = ContentScale.Crop) }
                    ?: Icon(Icons.Filled.Map, contentDescription = label)
            }
        }
        photos.forEach { name ->
            PhotoChoice(selected = choice == name, onClick = { onChoose(name) }) {
                PhotoImage(name, loadPhoto, THUMB_PX, Modifier.size(CHOICE_SIZE))
            }
        }
        PhotoChoice(selected = false, onClick = onAddPhotos) {
            Icon(
                Icons.Filled.AddPhotoAlternate,
                contentDescription = stringResource(R.string.trip_add_photos),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun PhotoChoice(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        selected = selected,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.size(CHOICE_SIZE),
    ) { Box(contentAlignment = Alignment.Center) { content() } }
}

/** A ride photo, cropped to [modifier]'s size; blank while it loads. */
@Composable
internal fun PhotoImage(name: String, loadPhoto: suspend (String, Int) -> ImageBitmap?, maxPx: Int, modifier: Modifier = Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, name) { value = loadPhoto(name, maxPx) }
    bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier) }
}

internal const val THUMB_PX = 384
private const val SHARE_PX = 2_048
private const val SCRIM_ALPHA = 0.6f
private const val MAP = "\u0000map" // no photo file name starts with NUL
private const val NO_PHOTO = "\u0000none"
private val DESIGN_WIDTH = 360.dp
private val CARD_CORNER = 16.dp
private val PREVIEW_HEIGHT = 104.dp
private val CHOICE_SIZE = 56.dp

@PreviewLightDark
@Composable
private fun ShareCardPreview() {
    NmaxConnectTheme {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShareStyle.entries.forEach { ShareCard(SAMPLE_TRIPS[0], it, photo = null, ShareCrop(), Modifier.requiredSize(240.dp, 300.dp)) }
        }
    }
}
