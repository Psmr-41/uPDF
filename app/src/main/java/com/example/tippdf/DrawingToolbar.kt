package com.example.tippdf

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DrawingToolbar(
    activeTool: DrawingTool,
    drawingConfig: DrawingConfig,
    stylusOnly: Boolean,
    penColorIdx: Int,
    highlighterColorIdx: Int,
    penSizeIdx: Int,
    highlighterSizeIdx: Int,
    activeTapeColorArgb: Int,
    activeTapeOpacity: Float = 1f,
    isTapeSelected: Boolean = false,
    canUndo: Boolean,
    canRedo: Boolean,
    hasStrokesOnCurrentPage: Boolean,
    hasAnyAnnotations: Boolean,
    hasAnyTapes: Boolean = false,
    allTapesRevealed: Boolean = false,
    currentPageIndex: Int,
    pageCount: Int,
    onSelectTool: (DrawingTool) -> Unit,
    onSelectPenStyle: (PenStyle) -> Unit,
    onToggleShapeSnap: () -> Unit,
    onSelectEraserMode: (EraserMode) -> Unit,
    onChangeEraserRadius: (Float) -> Unit,
    onOpenLayerOrder: () -> Unit,
    onToggleStylusOnly: () -> Unit,
    onSelectPenColorSlot: (Int) -> Unit,
    onEditPenColorSlot: (Int) -> Unit,
    onSelectHighlighterColorSlot: (Int) -> Unit,
    onEditHighlighterColorSlot: (Int) -> Unit,
    onSelectPenSizeSlot: (Int) -> Unit,
    onEditPenSizeSlot: (Int) -> Unit,
    onSelectHighlighterSizeSlot: (Int) -> Unit,
    onEditHighlighterSizeSlot: (Int) -> Unit,
    onSelectTapeColor: (Int) -> Unit,
    onChangeTapeOpacity: (Float) -> Unit = {},
    onToggleAllTapes: () -> Unit = {},
    onAddTextCenter: () -> Unit,
    onPickImageForPage: () -> Unit,
    onAddTapeCenter: () -> Unit,
    onRequestExportPdf: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRequestClearPage: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onExitDrawing: () -> Unit,
    exitLabel: String = "Bitti",
    showTapeTool: Boolean = true,
    alwaysShowExport: Boolean = false,
    pageLabelOverride: String? = null,
    canPrevPage: Boolean = currentPageIndex > 0,
    canNextPage: Boolean = currentPageIndex < pageCount - 1,
    onOpenPageGrid: (() -> Unit)? = null,
    onAddSlideCard: (() -> Unit)? = null,
    onOpenGhostSheet: (() -> Unit)? = null,
    hasGhostSheetOnCurrentPage: Boolean = false,
    onOpenPageMargins: (() -> Unit)? = null,
    hasMarginOnCurrentPage: Boolean = false,
    onCollapse: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val row1Scroll = rememberScrollState()
    val row2Scroll = rememberScrollState()

    Surface(
        color = Color(0xF21C1D24),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 8.dp,
        modifier = modifier
            .statusBarsPadding()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .widthIn(max = 980.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 10.dp,
                        end = 10.dp,
                        top = 8.dp,
                        bottom = if (onCollapse != null) 4.dp else 8.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
            // 1. Satır: Sol taraf yumuşak kenar geçişli yatay kaydırma + Sağda SABİT Bitti butonu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(row1Scroll),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ToolChipButton(
                            label = "✎ Kalem",
                            selected = activeTool == DrawingTool.PEN,
                            onClick = { onSelectTool(DrawingTool.PEN) }
                        )
                        ToolChipButton(
                            label = "🖍 Fosforlu",
                            selected = activeTool == DrawingTool.HIGHLIGHTER,
                            onClick = { onSelectTool(DrawingTool.HIGHLIGHTER) }
                        )
                        ToolChipButton(
                            label = "⌫ Silgi",
                            selected = activeTool == DrawingTool.ERASER,
                            onClick = { onSelectTool(DrawingTool.ERASER) }
                        )
                        ToolChipButton(
                            label = "T Metin",
                            selected = activeTool == DrawingTool.TEXT,
                            activeColor = Color(0xFF00897B),
                            onClick = { onSelectTool(DrawingTool.TEXT) }
                        )
                        ToolChipButton(
                            label = "🖼 Görsel",
                            selected = activeTool == DrawingTool.IMAGE,
                            activeColor = Color(0xFF5E35B1),
                            onClick = { onSelectTool(DrawingTool.IMAGE) }
                        )
                        if (showTapeTool) {
                            ToolChipButton(
                                label = "▬ Bant",
                                selected = activeTool == DrawingTool.TAPE,
                                activeColor = Color(0xFFE65100),
                                onClick = { onSelectTool(DrawingTool.TAPE) }
                            )
                        }

                        ToolbarVerticalDivider()

                        SmallIconPill(label = "↶", enabled = canUndo, onClick = onUndo)
                        SmallIconPill(label = "↷", enabled = canRedo, onClick = onRedo)

                        ToolbarVerticalDivider()

                        if (onAddSlideCard != null) {
                            ToolChipButton(
                                label = "▦ +Slayt",
                                selected = false,
                                activeColor = Color(0xFF1565C0),
                                onClick = onAddSlideCard
                            )
                        }

                        if (onOpenGhostSheet != null) {
                            Surface(
                                color = if (hasGhostSheetOnCurrentPage) Color(0x3340C4FF) else Color.White.copy(alpha = 0.08f),
                                border = if (hasGhostSheetOnCurrentPage) BorderStroke(1.dp, Color(0x8840C4FF)) else null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onOpenGhostSheet)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = "👻 Yaprak",
                                        color = if (hasGhostSheetOnCurrentPage) Color(0xFFE3F2FD) else Color(0xFFDADAE4),
                                        fontSize = 12.sp,
                                        fontWeight = if (hasGhostSheetOnCurrentPage) FontWeight.Bold else FontWeight.Medium
                                    )
                                    if (hasGhostSheetOnCurrentPage) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF40C4FF))
                                        )
                                    }
                                }
                            }
                        }

                        if (onOpenPageMargins != null) {
                            Surface(
                                color = if (hasMarginOnCurrentPage) Color(0x3340C4FF) else Color.White.copy(alpha = 0.08f),
                                border = if (hasMarginOnCurrentPage) BorderStroke(1.dp, Color(0x8840C4FF)) else null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onOpenPageMargins)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = "⬚ Kenar",
                                        color = if (hasMarginOnCurrentPage) Color(0xFFE3F2FD) else Color(0xFFDADAE4),
                                        fontSize = 12.sp,
                                        fontWeight = if (hasMarginOnCurrentPage) FontWeight.Bold else FontWeight.Medium
                                    )
                                    if (hasMarginOnCurrentPage) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF40C4FF))
                                        )
                                    }
                                }
                            }
                        }

                        ToolChipButton(
                            label = "☰ Katman",
                            selected = false,
                            onClick = onOpenLayerOrder
                        )

                        if (activeTool.isInkTool) {
                            ToolChipButton(
                                label = if (stylusOnly) "S-Pen: Açık" else "Parmak: Açık",
                                selected = stylusOnly,
                                activeColor = Color(0xFF2E9E6F),
                                onClick = onToggleStylusOnly
                            )
                        }

                        if (alwaysShowExport || hasAnyAnnotations) {
                            ToolChipButton(
                                label = "⬇ PDF",
                                selected = false,
                                onClick = onRequestExportPdf
                            )
                        }

                        if (hasStrokesOnCurrentPage) {
                            TextButton(
                                onClick = onRequestClearPage,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("Temizle", fontSize = 12.sp, color = Color(0xFFE57373))
                            }
                        }
                    }

                    ScrollEdgeIndicators(
                        canScrollBackward = row1Scroll.canScrollBackward,
                        canScrollForward = row1Scroll.canScrollForward,
                        modifier = Modifier.matchParentSize()
                    )
                }

                ToolbarVerticalDivider()

                if (onOpenPageGrid != null) {
                    SmallIconPill(label = "⊞", enabled = true, onClick = onOpenPageGrid)
                }

                FilledTonalButton(
                    onClick = onExitDrawing,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(exitLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // 2. Satır: Seçili araca özel seçenekler + hızlı sayfa geçişi
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(row2Scroll),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (activeTool) {
                        DrawingTool.PEN, DrawingTool.HIGHLIGHTER -> {
                            val isHl = activeTool == DrawingTool.HIGHLIGHTER

                            if (!isHl) {
                                PenStyle.entries.forEach { style ->
                                    ToolChipButton(
                                        label = style.label,
                                        selected = drawingConfig.penStyle == style,
                                        activeColor = Color(0xFF3949AB),
                                        onClick = { onSelectPenStyle(style) }
                                    )
                                }
                                ToolbarVerticalDivider()
                            }

                            ToolChipButton(
                                label = if (drawingConfig.shapeSnapEnabled) "⬡ Şekil: Açık" else "⬡ Şekil: Kapalı",
                                selected = drawingConfig.shapeSnapEnabled,
                                activeColor = Color(0xFF5C6BC0),
                                onClick = onToggleShapeSnap
                            )

                            ToolbarVerticalDivider()

                            val colors = if (isHl) drawingConfig.highlighterColors else drawingConfig.penColors
                            val selectedColorIdx = if (isHl) highlighterColorIdx else penColorIdx
                            val widths = if (isHl) drawingConfig.highlighterWidths else drawingConfig.penWidths
                            val selectedSizeIdx = if (isHl) highlighterSizeIdx else penSizeIdx
                            val minW = if (isHl) DefaultDrawingPresets.MIN_HIGHLIGHTER_WIDTH else DefaultDrawingPresets.MIN_PEN_WIDTH
                            val maxW = if (isHl) DefaultDrawingPresets.MAX_HIGHLIGHTER_WIDTH else DefaultDrawingPresets.MAX_PEN_WIDTH

                            colors.forEachIndexed { idx, argb ->
                                val isSelected = idx == selectedColorIdx
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(if (isSelected) 30.dp else 25.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .border(
                                            width = if (isSelected) 2.5.dp else 1.dp,
                                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.35f),
                                            shape = CircleShape
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                if (isSelected) {
                                                    if (isHl) onEditHighlighterColorSlot(idx) else onEditPenColorSlot(idx)
                                                } else {
                                                    if (isHl) onSelectHighlighterColorSlot(idx) else onSelectPenColorSlot(idx)
                                                }
                                            },
                                            onLongClick = {
                                                if (isHl) onEditHighlighterColorSlot(idx) else onEditPenColorSlot(idx)
                                            }
                                        )
                                ) {
                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (argb == 0xFFF5F5F7.toInt() || argb == 0xFFFFEB3B.toInt()) {
                                                        Color.Black.copy(alpha = 0.6f)
                                                    } else {
                                                        Color.White.copy(alpha = 0.85f)
                                                    }
                                                )
                                        )
                                    }
                                }
                            }

                            ToolbarVerticalDivider()

                            widths.forEachIndexed { idx, wNorm ->
                                val sel = idx == selectedSizeIdx
                                val frac = ((wNorm - minW) / (maxW - minW)).coerceIn(0f, 1f)
                                val dotDp = (6f + frac * 11f).dp
                                Surface(
                                    color = if (sel) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f),
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier
                                        .height(30.dp)
                                        .widthIn(min = 34.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (sel) {
                                                    if (isHl) onEditHighlighterSizeSlot(idx) else onEditPenSizeSlot(idx)
                                                } else {
                                                    if (isHl) onSelectHighlighterSizeSlot(idx) else onSelectPenSizeSlot(idx)
                                                }
                                            },
                                            onLongClick = {
                                                if (isHl) onEditHighlighterSizeSlot(idx) else onEditPenSizeSlot(idx)
                                            }
                                        )
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(dotDp)
                                                .clip(CircleShape)
                                                .background(if (sel) MaterialTheme.colorScheme.onPrimary else Color.White)
                                        )
                                    }
                                }
                            }
                        }

                        DrawingTool.ERASER -> {
                            EraserMode.entries.forEach { mode ->
                                ToolChipButton(
                                    label = mode.label,
                                    selected = drawingConfig.eraserMode == mode,
                                    activeColor = if (mode == EraserMode.AREA) Color(0xFF0288D1) else Color(0xFFD32F2F),
                                    onClick = { onSelectEraserMode(mode) }
                                )
                            }

                            ToolbarVerticalDivider()

                            val radiusFrac = (
                                    (drawingConfig.eraserRadiusNorm - DefaultDrawingPresets.MIN_ERASER_RADIUS) /
                                            (DefaultDrawingPresets.MAX_ERASER_RADIUS - DefaultDrawingPresets.MIN_ERASER_RADIUS)
                                    ).coerceIn(0f, 1f)
                            val previewDot = (7f + radiusFrac * 13f).dp

                            Text("Çap", color = Color(0xFFB4B4BE), fontSize = 12.sp)
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(22.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(previewDot)
                                        .clip(CircleShape)
                                        .background(
                                            if (drawingConfig.eraserMode == EraserMode.AREA) Color(0xFF40C4FF)
                                            else Color(0xFFFF5252)
                                        )
                                )
                            }
                            Slider(
                                value = drawingConfig.eraserRadiusNorm,
                                onValueChange = onChangeEraserRadius,
                                valueRange = DefaultDrawingPresets.MIN_ERASER_RADIUS..DefaultDrawingPresets.MAX_ERASER_RADIUS,
                                modifier = Modifier
                                    .width(136.dp)
                                    .height(28.dp)
                            )
                        }

                        DrawingTool.TEXT -> {
                            FilledTonalButton(
                                onClick = onAddTextCenter,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("+ Metin Ekle", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                text = "Gördüğün alanın ortasına eklenir • 2 parmakla büyüt/döndür • Kenara çekip bırakarak sayfa değiştir",
                                color = Color(0xFFB4B4BE),
                                fontSize = 12.sp
                            )
                        }

                        DrawingTool.IMAGE -> {
                            FilledTonalButton(
                                onClick = onPickImageForPage,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("+ Fotoğraf Ekle", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                text = "2 parmakla büyüt/döndür • ✂ Kırp & saydamlık • Kenara çekip bırakarak sayfa değiştir",
                                color = Color(0xFFB4B4BE),
                                fontSize = 12.sp
                            )
                        }

                        DrawingTool.TAPE -> {
                            FilledTonalButton(
                                onClick = onAddTapeCenter,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text("+ Bant Ekle", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (hasAnyTapes) {
                                ToolChipButton(
                                    label = if (allTapesRevealed) "Tümünü Kapat" else "Tümünü Aç",
                                    selected = allTapesRevealed,
                                    activeColor = Color(0xFF00897B),
                                    onClick = onToggleAllTapes
                                )
                            }
                            OverlayPalettes.tapeColors.forEach { c ->
                                val sel = c == activeTapeColorArgb
                                Box(
                                    modifier = Modifier
                                        .size(if (sel) 27.dp else 22.dp)
                                        .clip(CircleShape)
                                        .background(Color(c))
                                        .border(
                                            width = if (sel) 2.5.dp else 1.dp,
                                            color = if (sel) Color.White else Color.White.copy(alpha = 0.35f),
                                            shape = CircleShape
                                        )
                                        .clickable { onSelectTapeColor(c) }
                                )
                            }

                            ToolbarVerticalDivider()

                            val clampedOp = activeTapeOpacity.coerceIn(0.35f, 1f)
                            val opacityPct = (clampedOp * 100f).roundToInt()
                            Text(
                                text = if (isTapeSelected) "Seçili: %$opacityPct" else "Opaklık: %$opacityPct",
                                color = Color(0xFFDADAE4),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Slider(
                                value = clampedOp,
                                onValueChange = onChangeTapeOpacity,
                                valueRange = 0.35f..1f,
                                modifier = Modifier
                                    .width(124.dp)
                                    .height(28.dp)
                            )
                        }

                        DrawingTool.NONE -> Unit
                    }

                    if (pageCount > 1) {
                        ToolbarVerticalDivider()
                        SmallIconPill(label = "‹", enabled = canPrevPage, onClick = onPrevPage)
                        Text(
                            text = pageLabelOverride ?: "${currentPageIndex + 1}/$pageCount",
                            color = Color(0xFFD6D6E0),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        SmallIconPill(label = "›", enabled = canNextPage, onClick = onNextPage)
                    }
                }

                ScrollEdgeIndicators(
                    canScrollBackward = row2Scroll.canScrollBackward,
                    canScrollForward = row2Scroll.canScrollForward,
                    modifier = Modifier.matchParentSize()
                )
            }
        }

            if (onCollapse != null) {
                ToolbarCollapseHandle(onCollapse = onCollapse)
            }
        }
    }
}

@Composable
private fun ToolbarCollapseHandle(
    onCollapse: () -> Unit
) {
    val currentOnCollapse by rememberUpdatedState(onCollapse)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(Unit) {
                val swipeThresholdPx = 14.dp.toPx()
                val tapSlopPx = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startPos = down.position
                    var maxDist = 0f
                    var lastDy = 0f
                    var triggered = false
                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        val dy = ch.position.y - startPos.y
                        lastDy = dy
                        val dist = (ch.position - startPos).getDistance()
                        if (dist > maxDist) maxDist = dist
                        if (!triggered && dy <= -swipeThresholdPx) {
                            triggered = true
                            currentOnCollapse()
                        }
                        ch.consume()
                    } while (ev.changes.any { it.id == down.id && it.pressed })

                    if (!triggered && (maxDist <= tapSlopPx || lastDy <= -tapSlopPx * 0.75f)) {
                        currentOnCollapse()
                    }
                }
            }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f))
            )
            Canvas(modifier = Modifier.size(width = 10.dp, height = 6.dp)) {
                val p = Path().apply {
                    moveTo(1.dp.toPx(), size.height - 1.dp.toPx())
                    lineTo(size.width * 0.5f, 1.dp.toPx())
                    lineTo(size.width - 1.dp.toPx(), size.height - 1.dp.toPx())
                }
                drawPath(
                    path = p,
                    color = Color.White.copy(alpha = 0.52f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}

@Composable
fun DrawingToolbarRestoreTab(
    activeTool: DrawingTool,
    activeColorArgb: Int? = null,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnExpand by rememberUpdatedState(onExpand)
    val toolGlyph = when (activeTool) {
        DrawingTool.PEN -> "✎"
        DrawingTool.HIGHLIGHTER -> "🖍"
        DrawingTool.ERASER -> "⌫"
        DrawingTool.TEXT -> "T"
        DrawingTool.IMAGE -> "🖼"
        DrawingTool.TAPE -> "▬"
        DrawingTool.NONE -> "✎"
    }

    Surface(
        color = Color(0xB81C1D24),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 4.dp,
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 14.dp, end = 12.dp)
            .clip(RoundedCornerShape(18.dp))
            .pointerInput(Unit) {
                val swipeThresholdPx = 14.dp.toPx()
                val tapSlopPx = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startPos = down.position
                    var maxDist = 0f
                    var lastDy = 0f
                    var triggered = false
                    do {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        val dy = ch.position.y - startPos.y
                        lastDy = dy
                        val dist = (ch.position - startPos).getDistance()
                        if (dist > maxDist) maxDist = dist
                        if (!triggered && dy >= swipeThresholdPx) {
                            triggered = true
                            currentOnExpand()
                        }
                        ch.consume()
                    } while (ev.changes.any { it.id == down.id && it.pressed })

                    if (!triggered && (maxDist <= tapSlopPx || lastDy >= tapSlopPx * 0.75f)) {
                        currentOnExpand()
                    }
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = toolGlyph,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (activeColorArgb != null &&
                (activeTool == DrawingTool.PEN || activeTool == DrawingTool.HIGHLIGHTER || activeTool == DrawingTool.TAPE)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(activeColorArgb))
                        .border(0.8.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                )
            }
            Canvas(modifier = Modifier.size(width = 10.dp, height = 6.dp)) {
                val p = Path().apply {
                    moveTo(1.dp.toPx(), 1.dp.toPx())
                    lineTo(size.width * 0.5f, size.height - 1.dp.toPx())
                    lineTo(size.width - 1.dp.toPx(), 1.dp.toPx())
                }
                drawPath(
                    path = p,
                    color = Color(0xFF80D8FF),
                    style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}

@Composable
private fun ScrollEdgeIndicators(
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    modifier: Modifier = Modifier
) {
    if (!canScrollBackward && !canScrollForward) return
    Canvas(modifier = modifier) {
        val fadeW = 28.dp.toPx().coerceAtMost(size.width * 0.24f)
        val cy = size.height * 0.5f
        val chevHalfH = 4.5.dp.toPx()
        val chevW = 3.8.dp.toPx()
        val barBg = Color(0xF51C1D24)
        val chevColor = Color(0xFF80D8FF)

        if (canScrollBackward) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(barBg, barBg.copy(alpha = 0.78f), Color.Transparent),
                    startX = 0f,
                    endX = fadeW
                ),
                topLeft = Offset.Zero,
                size = Size(fadeW, size.height)
            )
            val tipX = 5.dp.toPx()
            val p = Path().apply {
                moveTo(tipX + chevW, cy - chevHalfH)
                lineTo(tipX, cy)
                lineTo(tipX + chevW, cy + chevHalfH)
            }
            drawPath(
                path = p,
                color = chevColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        if (canScrollForward) {
            val startX = size.width - fadeW
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, barBg.copy(alpha = 0.78f), barBg),
                    startX = startX,
                    endX = size.width
                ),
                topLeft = Offset(startX, 0f),
                size = Size(fadeW, size.height)
            )
            val tipX = size.width - 5.dp.toPx()
            val p = Path().apply {
                moveTo(tipX - chevW, cy - chevHalfH)
                lineTo(tipX, cy)
                lineTo(tipX - chevW, cy + chevHalfH)
            }
            drawPath(
                path = p,
                color = chevColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
fun ExportAnnotatedPdfDialog(
    sourceUri: Uri,
    sourceTitle: String,
    annotations: DocumentAnnotations,
    layerOrder: List<ContentLayer>,
    ghostSheets: DocumentGhostSheets? = null,
    pageMargins: DocumentPageMargins? = null,
    pageCount: Int = 0,
    onOpenNotePackage: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onOpenExportedPdf: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val hasTapes = remember(annotations) {
        annotations.studyTapesByPage.values.any { it.isNotEmpty() }
    }
    val hasGhostSheets = remember(ghostSheets) {
        ghostSheets?.hasAnyContent() == true
    }
    val ghostSheetCount = remember(ghostSheets) {
        ghostSheets?.populatedPageIndicesSorted()?.size ?: 0
    }
    val hasActiveMargins = remember(pageMargins) {
        pageMargins?.hasAnyExpansion() == true
    }
    val expandedPageCount = remember(pageMargins, pageCount) {
        if (pageMargins != null && pageCount > 0) pageMargins.expandedPageCount(pageCount) else 0
    }
    var includeTapes by remember { mutableStateOf(false) }
    var includePageMargins by remember(hasActiveMargins) { mutableStateOf(hasActiveMargins) }
    var ghostExportMode by remember(hasGhostSheets) {
        mutableStateOf(
            if (hasGhostSheets) GhostSheetExportMode.APPEND_AFTER_PAGE else GhostSheetExportMode.NONE
        )
    }
    var includeGhostPdfReference by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var progressRatio by remember { mutableFloatStateOf(0f) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ToolResult?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        containerColor = Color(0xFF1C1D24),
        titleContentColor = Color.White,
        title = {
            Text(
                text = "Notlu PDF Olarak Dışa Aktar",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                val finished = result
                if (finished != null) {
                    Text(
                        text = finished.summary,
                        color = Color(0xFF7CE2A6),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Konum: ${finished.displayLocation}",
                        color = Color(0xFFB4B4BE),
                        fontSize = 12.sp
                    )
                } else {
                    Text(
                        text = "Kalem çizimleri, fosforlu vurgular, metin notları ve eklenen görseller seçtiğin katman sırasıyla PDF'e gömülüp İndirilenler/uPDF klasörüne kaydedilir.",
                        color = Color(0xFFB4B4BE),
                        fontSize = 13.sp
                    )
                    if (hasActiveMargins && ghostExportMode != GhostSheetExportMode.ONLY_GHOST_SHEETS) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isExporting) { includePageMargins = !includePageMargins },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                val titleLabel = if (expandedPageCount > 0) {
                                    "Kenar boşluklarını dahil et ($expandedPageCount sayfa)"
                                } else {
                                    "Kenar boşluklarını dahil et"
                                }
                                Text(titleLabel, color = Color.White, fontSize = 13.sp)
                                Text(
                                    text = "Kapatırsan orijinal PDF boyutunda yalnızca slayt içi notlar çıkar",
                                    color = Color(0xFF9E9EA8),
                                    fontSize = 11.sp
                                )
                            }
                            Switch(
                                checked = includePageMargins,
                                enabled = !isExporting,
                                onCheckedChange = { includePageMargins = it }
                            )
                        }
                    }

                    if (hasTapes && ghostExportMode != GhostSheetExportMode.ONLY_GHOST_SHEETS) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isExporting) { includeTapes = !includeTapes },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Çalışma bantlarını da dahil et", color = Color.White, fontSize = 13.sp)
                                Text("Kapalı bırakırsan temiz notlu PDF çıkar", color = Color(0xFF9E9EA8), fontSize = 11.sp)
                            }
                            Switch(
                                checked = includeTapes,
                                enabled = !isExporting,
                                onCheckedChange = { includeTapes = it }
                            )
                        }
                    }

                    if (hasGhostSheets) {
                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Hayalet Not Yaprakları ($ghostSheetCount sayfa)",
                            color = Color(0xFF80D8FF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            GhostSheetExportMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = ghostExportMode == mode,
                                    enabled = !isExporting,
                                    onClick = { ghostExportMode = mode },
                                    label = { Text(mode.label, fontSize = 11.sp) }
                                )
                            }
                        }
                        Text(
                            text = ghostExportMode.description,
                            color = Color(0xFF9E9EA8),
                            fontSize = 11.sp
                        )
                        if (ghostExportMode != GhostSheetExportMode.NONE) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isExporting) {
                                        includeGhostPdfReference = !includeGhostPdfReference
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = includeGhostPdfReference,
                                    enabled = !isExporting,
                                    onCheckedChange = { includeGhostPdfReference = it }
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "PDF referansını arka planda göster",
                                    color = Color(0xFFDADAE4),
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    if (errorText != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(errorText!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }

                    if (isExporting) {
                        Spacer(modifier = Modifier.height(14.dp))
                        LinearProgressIndicator(
                            progress = { progressRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Sayfalar işleniyor...", color = Color(0xFFB4B4BE), fontSize = 12.sp)
                    }

                    if (onOpenNotePackage != null && !isExporting) {
                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            color = Color.White.copy(alpha = 0.05f),
                            border = BorderStroke(1.dp, Color(0xFF40C4FF).copy(alpha = 0.35f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onOpenNotePackage)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "📦 Not Paketi (Yedekle / İçe Aktar)",
                                        color = Color(0xFF80D8FF),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "Tüm katmanları düzenlenebilir .updfpkg.zip olarak yedekle veya paylaş",
                                        color = Color(0xFF9E9EA8),
                                        fontSize = 11.sp
                                    )
                                }
                                Text("→", color = Color(0xFF80D8FF), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val finished = result
            if (finished != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (finished.uri != null && finished.uri.scheme == "content") {
                        TextButton(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = finished.mimeType
                                        putExtra(Intent.EXTRA_STREAM, finished.uri)
                                        putExtra(Intent.EXTRA_SUBJECT, finished.title)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, "Notlu PDF Paylaş"))
                                }
                            }
                        ) {
                            Text("Paylaş")
                        }
                    }
                    if (finished.uri != null) {
                        Button(onClick = { onOpenExportedPdf(finished.uri, finished.title) }) {
                            Text("Hemen Aç")
                        }
                    }
                }
            } else {
                Button(
                    enabled = !isExporting,
                    onClick = {
                        errorText = null
                        isExporting = true
                        progressRatio = 0f
                        scope.launch {
                            runCatching {
                                AnnotatedPdfExporter.export(
                                    context = context,
                                    sourceUri = sourceUri,
                                    sourceTitle = sourceTitle,
                                    annotations = annotations,
                                    layerOrder = layerOrder,
                                    includeStudyTapes = includeTapes,
                                    ghostSheets = ghostSheets,
                                    ghostSheetExportMode = ghostExportMode,
                                    includeGhostPdfReference = includeGhostPdfReference,
                                    pageMargins = pageMargins,
                                    includePageMargins = includePageMargins
                                ) { done, total ->
                                    progressRatio = if (total > 0) done.toFloat() / total else 0f
                                }
                            }.onSuccess { res ->
                                isExporting = false
                                result = res
                            }.onFailure { err ->
                                isExporting = false
                                errorText = err.localizedMessage ?: "Dışa aktarma başarısız oldu."
                            }
                        }
                    }
                ) {
                    Text("PDF Oluştur")
                }
            }
        },
        dismissButton = {
            if (!isExporting) {
                TextButton(onClick = onDismiss) { Text("Kapat") }
            }
        }
    )
}

@Composable
private fun ToolChipButton(
    label: String,
    selected: Boolean,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) activeColor else Color.White.copy(alpha = 0.08f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color(0xFFDADAE4),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun SmallIconPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = if (enabled) 0.10f else 0.04f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = if (enabled) 1f else 0.35f),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ToolbarVerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(22.dp)
            .background(Color.White.copy(alpha = 0.14f))
    )
}