package com.example.tippdf

import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class PenStyle(val label: String) {
    BALLPOINT("Tükenmez"),
    FOUNTAIN("Dolma"),
    PENCIL("Kurşun"),
    DASHED("Kesikli");

    companion object {
        fun fromName(name: String?): PenStyle =
            entries.firstOrNull { it.name == name } ?: BALLPOINT
    }
}

enum class EraserMode(val label: String) {
    STROKE("Çizgi Silgisi"),
    AREA("Alan Silgisi");

    companion object {
        fun fromName(name: String?): EraserMode =
            entries.firstOrNull { it.name == name } ?: STROKE
    }
}

enum class ContentLayer(val label: String, val badge: String) {
    IMAGE("Görseller", "🖼"),
    INK("Kalem & Fosforlu", "✎"),
    TEXT("Metin Kutuları", "T");

    companion object {
        fun fromName(name: String?): ContentLayer? =
            entries.firstOrNull { it.name == name }
    }
}

object DefaultDrawingPresets {
    val penColors = listOf(
        0xFFE53935.toInt(), // Kırmızı
        0xFF1E88E5.toInt(), // Mavi
        0xFF151518.toInt(), // Siyah
        0xFFF5F5F7.toInt(), // Beyaz
        0xFF2E9E6F.toInt(), // Yeşil
        0xFF9C27B0.toInt()  // Mor
    )

    val highlighterColors = listOf(
        0xFFFFEB3B.toInt(), // Sarı
        0xFF69F0AE.toInt(), // Yeşil
        0xFFFF80AB.toInt(), // Pembe
        0xFF40C4FF.toInt(), // Mavi
        0xFFFFAB40.toInt()  // Turuncu
    )

    val penWidths = listOf(0.0020f, 0.0038f, 0.0068f)
    val highlighterWidths = listOf(0.015f, 0.026f, 0.040f)

    // Render sırası: 0 = En Altta, son eleman = En Üstte
    val defaultLayerOrder = listOf(
        ContentLayer.IMAGE,
        ContentLayer.INK,
        ContentLayer.TEXT
    )

    const val MIN_PEN_WIDTH = 0.0010f
    const val MAX_PEN_WIDTH = 0.0150f
    const val MIN_HIGHLIGHTER_WIDTH = 0.0080f
    const val MAX_HIGHLIGHTER_WIDTH = 0.0650f
    const val DEFAULT_ERASER_RADIUS = 0.024f
    const val MIN_ERASER_RADIUS = 0.010f
    const val MAX_ERASER_RADIUS = 0.065f
}

data class DrawingConfig(
    val penColors: List<Int> = DefaultDrawingPresets.penColors,
    val highlighterColors: List<Int> = DefaultDrawingPresets.highlighterColors,
    val penWidths: List<Float> = DefaultDrawingPresets.penWidths,
    val highlighterWidths: List<Float> = DefaultDrawingPresets.highlighterWidths,
    val penStyle: PenStyle = PenStyle.BALLPOINT,
    val shapeSnapEnabled: Boolean = true,
    val eraserMode: EraserMode = EraserMode.STROKE,
    val eraserRadiusNorm: Float = DefaultDrawingPresets.DEFAULT_ERASER_RADIUS,
    val layerOrder: List<ContentLayer> = DefaultDrawingPresets.defaultLayerOrder
)

object DrawingConfigStore {
    private const val PREFS_NAME = "tip_pdf_drawing_config"
    private const val KEY_JSON = "config_v1"

    fun load(context: Context): DrawingConfig {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_JSON, null) ?: return DrawingConfig()
        return runCatching {
            val obj = JSONObject(raw)
            val penColors = readIntList(obj.optJSONArray("penColors"), DefaultDrawingPresets.penColors)
            val hlColors = readIntList(obj.optJSONArray("hlColors"), DefaultDrawingPresets.highlighterColors)
            val penWidths = readFloatList(
                obj.optJSONArray("penWidths"),
                DefaultDrawingPresets.penWidths,
                DefaultDrawingPresets.MIN_PEN_WIDTH,
                DefaultDrawingPresets.MAX_PEN_WIDTH
            )
            val hlWidths = readFloatList(
                obj.optJSONArray("hlWidths"),
                DefaultDrawingPresets.highlighterWidths,
                DefaultDrawingPresets.MIN_HIGHLIGHTER_WIDTH,
                DefaultDrawingPresets.MAX_HIGHLIGHTER_WIDTH
            )
            val layers = readLayerOrder(obj.optJSONArray("layerOrder"))
            DrawingConfig(
                penColors = penColors,
                highlighterColors = hlColors,
                penWidths = penWidths,
                highlighterWidths = hlWidths,
                penStyle = PenStyle.fromName(obj.optString("penStyle", null)),
                shapeSnapEnabled = obj.optBoolean("shapeSnapEnabled", true),
                eraserMode = EraserMode.fromName(obj.optString("eraserMode", null)),
                eraserRadiusNorm = obj.optDouble(
                    "eraserRadiusNorm",
                    DefaultDrawingPresets.DEFAULT_ERASER_RADIUS.toDouble()
                ).toFloat().coerceIn(
                    DefaultDrawingPresets.MIN_ERASER_RADIUS,
                    DefaultDrawingPresets.MAX_ERASER_RADIUS
                ),
                layerOrder = layers
            )
        }.getOrDefault(DrawingConfig())
    }

    fun save(context: Context, config: DrawingConfig) {
        val obj = JSONObject().apply {
            put("penColors", JSONArray().apply { config.penColors.forEach { put(it) } })
            put("hlColors", JSONArray().apply { config.highlighterColors.forEach { put(it) } })
            put("penWidths", JSONArray().apply { config.penWidths.forEach { put(it.toDouble()) } })
            put("hlWidths", JSONArray().apply { config.highlighterWidths.forEach { put(it.toDouble()) } })
            put("penStyle", config.penStyle.name)
            put("shapeSnapEnabled", config.shapeSnapEnabled)
            put("eraserMode", config.eraserMode.name)
            put("eraserRadiusNorm", config.eraserRadiusNorm.toDouble())
            put("layerOrder", JSONArray().apply { config.layerOrder.forEach { put(it.name) } })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, obj.toString())
            .apply()
    }

    private fun readIntList(arr: JSONArray?, fallback: List<Int>): List<Int> {
        if (arr == null || arr.length() != fallback.size) return fallback
        return List(fallback.size) { i -> arr.optInt(i, fallback[i]) }
    }

    private fun readFloatList(
        arr: JSONArray?,
        fallback: List<Float>,
        minVal: Float,
        maxVal: Float
    ): List<Float> {
        if (arr == null || arr.length() != fallback.size) return fallback
        return List(fallback.size) { i ->
            arr.optDouble(i, fallback[i].toDouble()).toFloat().coerceIn(minVal, maxVal)
        }
    }

    private fun readLayerOrder(arr: JSONArray?): List<ContentLayer> {
        if (arr == null) return DefaultDrawingPresets.defaultLayerOrder
        val parsed = LinkedHashSet<ContentLayer>()
        for (i in 0 until arr.length()) {
            ContentLayer.fromName(arr.optString(i))?.let { parsed.add(it) }
        }
        DefaultDrawingPresets.defaultLayerOrder.forEach { parsed.add(it) }
        return parsed.toList()
    }
}

@Composable
fun LayerOrderDialog(
    layerOrder: List<ContentLayer>,
    onUpdateOrder: (List<ContentLayer>) -> Unit,
    onDismiss: () -> Unit
) {
    // Ekranda üstten alta (En Üstteki Katman -> En Alttaki Katman) göster
    val topDown = layerOrder.asReversed()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Column {
                Text("Katman Sırası", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = "Üstteki katman diğerlerinin önünde görünür",
                    fontSize = 12.sp,
                    color = Color(0xFF9E9EA8)
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                topDown.forEachIndexed { displayIdx, layer ->
                    val roleLabel = when (displayIdx) {
                        0 -> "En Üstte"
                        topDown.lastIndex -> "En Altta"
                        else -> "Orta Katman"
                    }
                    Surface(
                        color = Color(0xFF262834),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(layer.badge, fontSize = 18.sp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(layer.label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(roleLabel, color = Color(0xFF9E9EA8), fontSize = 11.sp)
                            }
                            TextButton(
                                enabled = displayIdx > 0,
                                onClick = {
                                    val mutable = topDown.toMutableList()
                                    val moved = mutable.removeAt(displayIdx)
                                    mutable.add(displayIdx - 1, moved)
                                    onUpdateOrder(mutable.asReversed())
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.widthIn(min = 34.dp)
                            ) { Text("↑", fontSize = 17.sp) }
                            TextButton(
                                enabled = displayIdx < topDown.lastIndex,
                                onClick = {
                                    val mutable = topDown.toMutableList()
                                    val moved = mutable.removeAt(displayIdx)
                                    mutable.add(displayIdx + 1, moved)
                                    onUpdateOrder(mutable.asReversed())
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                modifier = Modifier.widthIn(min = 34.dp)
                            ) { Text("↓", fontSize = 17.sp) }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "İpucu: Görselleri 'Kalem & Fosforlu' altına alırsan eklediğin anatomi görsellerinin üzerine doğrudan çizim yapabilirsin.",
                    fontSize = 11.sp,
                    color = Color(0xFF9E9EA8)
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Tamam") }
        },
        dismissButton = {
            TextButton(onClick = { onUpdateOrder(DefaultDrawingPresets.defaultLayerOrder) }) {
                Text("Varsayılan")
            }
        }
    )
}

@Composable
fun ColorWheelDialog(
    slotIndex: Int,
    initialArgb: Int,
    defaultArgb: Int,
    isHighlighter: Boolean,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    val initHsv = remember(initialArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialArgb, it) }
    }
    var hue by remember(initialArgb) { mutableFloatStateOf(initHsv[0]) }
    var sat by remember(initialArgb) { mutableFloatStateOf(initHsv[1]) }
    var value by remember(initialArgb) { mutableFloatStateOf(initHsv[2]) }

    val selectedArgb = remember(hue, sat, value) {
        AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
    }
    val hexText = remember(selectedArgb) {
        String.format(Locale.US, "#%06X", selectedArgb and 0xFFFFFF)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (isHighlighter) "Fosforlu Renk Yuvası ${slotIndex + 1}" else "Kalem Renk Yuvası ${slotIndex + 1}",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Renk çemberinden seçip bu yuvaya kaydet",
                        fontSize = 12.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(selectedArgb))
                        .border(2.dp, Color.White, CircleShape)
                )
            }
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                HsvColorWheel(
                    hue = hue,
                    sat = sat,
                    value = value,
                    onHueSatChange = { newH, newS ->
                        hue = newH
                        sat = newS
                    },
                    modifier = Modifier.size(220.dp)
                )

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Parlaklık", fontSize = 13.sp, color = Color(0xFFD0D0DA))
                    Text(hexText, fontSize = 12.sp, color = Color(0xFF9E9EA8))
                }
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    valueRange = 0.05f..1f,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(selectedArgb) }) {
                Text("Kaydet")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val defHsv = FloatArray(3)
                        AndroidColor.colorToHSV(defaultArgb, defHsv)
                        hue = defHsv[0]
                        sat = defHsv[1]
                        value = defHsv[2]
                    }
                ) {
                    Text("Varsayılan")
                }
                TextButton(onClick = onDismiss) {
                    Text("İptal")
                }
            }
        }
    )
}

@Composable
private fun HsvColorWheel(
    hue: Float,
    sat: Float,
    value: Float,
    onHueSatChange: (hue: Float, sat: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val hueColors = remember {
        listOf(
            Color(0xFFFF0000),
            Color(0xFFFFFF00),
            Color(0xFF00FF00),
            Color(0xFF00FFFF),
            Color(0xFF0000FF),
            Color(0xFFFF00FF),
            Color(0xFFFF0000)
        )
    }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            fun updateFromOffset(pos: Offset) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val radius = min(cx, cy).coerceAtLeast(1f)
                val dx = pos.x - cx
                val dy = pos.y - cy
                val dist = hypot(dx, dy)
                val newSat = (dist / radius).coerceIn(0f, 1f)
                var deg = (atan2(dy.toDouble(), dx.toDouble()) * (180.0 / PI)).toFloat()
                if (deg < 0f) deg += 360f
                onHueSatChange(deg % 360f, newSat)
            }

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                updateFromOffset(down.position)
                do {
                    val event = awaitPointerEvent()
                    val ch = event.changes.firstOrNull { it.id == down.id }
                    if (ch != null && ch.pressed) {
                        updateFromOffset(ch.position)
                        ch.consume()
                    }
                } while (event.changes.any { it.id == down.id && it.pressed })
            }
        }
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = min(size.width, size.height) / 2f

        drawCircle(
            brush = Brush.sweepGradient(colors = hueColors, center = center),
            radius = radius,
            center = center
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White, Color.Transparent),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
        if (value < 0.995f) {
            drawCircle(
                color = Color.Black.copy(alpha = (1f - value).coerceIn(0f, 0.95f)),
                radius = radius,
                center = center
            )
        }
        drawCircle(
            color = Color.White.copy(alpha = 0.28f),
            radius = radius,
            center = center,
            style = Stroke(width = 2f)
        )

        val angleRad = hue * (PI / 180.0)
        val thumbX = center.x + (cos(angleRad) * sat * radius).toFloat()
        val thumbY = center.y + (sin(angleRad) * sat * radius).toFloat()
        val thumbCenter = Offset(thumbX, thumbY)

        drawCircle(
            color = Color(AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))),
            radius = 13f,
            center = thumbCenter
        )
        drawCircle(
            color = Color.White,
            radius = 13f,
            center = thumbCenter,
            style = Stroke(width = 3.5f)
        )
        drawCircle(
            color = Color.Black.copy(alpha = 0.55f),
            radius = 15.5f,
            center = thumbCenter,
            style = Stroke(width = 1.5f)
        )
    }
}

@Composable
fun StrokeSizeDialog(
    slotIndex: Int,
    initialWidthNorm: Float,
    defaultWidthNorm: Float,
    previewColorArgb: Int,
    isHighlighter: Boolean,
    onDismiss: () -> Unit,
    onSave: (Float) -> Unit
) {
    val minW = if (isHighlighter) DefaultDrawingPresets.MIN_HIGHLIGHTER_WIDTH else DefaultDrawingPresets.MIN_PEN_WIDTH
    val maxW = if (isHighlighter) DefaultDrawingPresets.MAX_HIGHLIGHTER_WIDTH else DefaultDrawingPresets.MAX_PEN_WIDTH
    var widthNorm by remember(initialWidthNorm) { mutableFloatStateOf(initialWidthNorm.coerceIn(minW, maxW)) }

    val displayPt = remember(widthNorm) {
        ((widthNorm * 1000f) * 10f).roundToInt() / 10f
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Column {
                Text(
                    text = if (isHighlighter) "Fosforlu Boyut Yuvası ${slotIndex + 1}" else "Kalem Boyut Yuvası ${slotIndex + 1}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Kalınlığı ayarla ve bu yuvaya kaydet",
                    fontSize = 12.sp,
                    color = Color(0xFF9E9EA8)
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    color = if (previewColorArgb == 0xFFF5F5F7.toInt()) Color(0xFF141418) else Color(0xFFF7F7FA),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = (widthNorm * size.width * 1.45f).coerceIn(2f, size.height * 0.72f)
                        drawLine(
                            color = Color(previewColorArgb).copy(alpha = if (isHighlighter) 0.65f else 1f),
                            start = Offset(28f, size.height / 2f),
                            end = Offset(size.width - 28f, size.height / 2f),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Round
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Kalınlık", fontSize = 13.sp, color = Color(0xFFD0D0DA))
                    Text("$displayPt pt", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
                Slider(
                    value = widthNorm,
                    onValueChange = { widthNorm = it },
                    valueRange = minW..maxW,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(widthNorm) }) {
                Text("Kaydet")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { widthNorm = defaultWidthNorm }) {
                    Text("Varsayılan")
                }
                TextButton(onClick = onDismiss) {
                    Text("İptal")
                }
            }
        }
    )
}