package com.cramdown.sorta.ui.ideas

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.platform.testTag
import com.cramdown.sorta.R
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.cramdown.sorta.ui.LocalWardDark
import com.cramdown.sorta.data.Note
import com.cramdown.sorta.ideas.BoardPoint
import com.cramdown.sorta.ideas.IdeaBoardDrop
import com.cramdown.sorta.ideas.IdeaBoardFit
import com.cramdown.sorta.ideas.IdeaBoardPeek
import com.cramdown.sorta.ideas.IdeaBoardSpread
import com.cramdown.sorta.ideas.IdeaBook
import com.cramdown.sorta.ideas.IdeaLinkShape
import com.cramdown.sorta.ideas.NoteKind
import com.cramdown.sorta.ideas.noteKind
import com.cramdown.sorta.map.MapFilterView
import com.cramdown.sorta.ui.ward.*
import com.cramdown.sorta.ui.wardColor
import kotlin.math.max

// A port of IdeaBoardView (Features/Notes, fed0105): every note a card on an open board,
// joined by its links. Drag the board to pan, pinch to zoom (0.3 to 2.5). Tap a card to
// open it; hold one, or tap Connect, to start a connection and tap another to join or part
// them. Drag a card to move it, saved where it lands. Double-tap anywhere to put an idea
// there. Board units are points, drawn here as dp.

private const val CARD_WIDTH = IdeaBoardDrop.CARD_WIDTH
private const val CARD_HEIGHT = IdeaBoardDrop.CARD_HEIGHT

/** The board's test tags (S05m): every card, its kind's symbol (`board-kind-idea`, `board-kind-page`) and the whole title over a card. */
const val BOARD_CARD_TAG = "board-card"
const val BOARD_KIND_TAG = "board-kind-"
const val BOARD_PEEK_TAG = "board-peek"
/** S06b: a card outside the lit day (iOS IdeaBoardView.unlit). */
const val UNLIT = 0.5f

/** The title's style on a card and over it. */
@Composable private fun boardTitleStyle() = WardTextStyle.subheadline.textStyle().copy(fontWeight = FontWeight.Medium)

/**
 * [lit] (S06b): a lit day's ideas, the rest's cards dimmed to [UNLIT]; null for none.
 * [lens]: the upper-case ids the lenses on let through (S06d), null with none on. A card it leaves out
 * fades to the filter's ghost (MapFilterView.GHOST_ALPHA), takes no touch and is not read out, and
 * its links fade with it; the change is at once, so Reduce Motion has nothing to stop.
 */
@Composable fun IdeaBoard(book: IdeaBook, settings: IdeasSettings, hidden: Dp, open: (String) -> Unit, top: Dp = 0.dp, version: Int = 0,
                         lit: Set<String>? = null, lens: Set<String>? = null, still: BoardStill? = null) {
    val density = LocalDensity.current
    val shapes = LocalIdeaShapes.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableDoubleStateOf(still?.zoom ?: 1.0) }
    var panX by remember { mutableDoubleStateOf(still?.panX ?: 0.0) }
    var panY by remember { mutableDoubleStateOf(still?.panY ?: 0.0) }
    var moved by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragX by remember { mutableDoubleStateOf(0.0) }
    var dragY by remember { mutableDoubleStateOf(0.0) }
    var adding by remember { mutableStateOf<BoardPoint?>(null) }
    // the card whose whole title shows over it: a pointer over it, or a finger resting on it (S05m item 5)
    var peek by remember { mutableStateOf<String?>(null) }
    var peekHeight by remember { mutableDoubleStateOf(0.0) }
    // [version] is the book's (IdeasModel.version): the book changes in place, so a change reaches the
    // board by it, and its cards (a folder renamed beside them) with it
    val notes = book.notes
    val edges = remember(notes, version) { book.allEdges() }
    val straight = still?.straight ?: settings.lineStyle.isStraight
    val hiddenDp = hidden.value.toDouble()
    // a board of one kind keeps each card's symbol but drops the kind's word (S05m item 4)
    val oneKind = notes.map { it.noteKind }.toSet().size <= 1
    // a title's line is at most 20 letters of its font wide; every card is as wide as that holds,
    // and never under 150 (S05m item 5)
    val titleStyle = boardTitleStyle()
    val cardWidth = boardCardWidth()
    // the tool cluster's box, in the gutter (IdeaToolCluster): Look, Connect and Recentre, and Collide where it shows
    val tools = IdeaBoardFit.Tools(WardControlSize.target + 2 * WardSpace.gutter,
        IdeaBoardFit.columnHeight(if (shapes != null) 4 else 3, WardControlSize.target, WardSpace.l, WardSpace.gutter), currentWindowShape().isBroad)

    // held still, the picture's size, known before the first layout
    val widthDp = still?.widthDp ?: (size.width / density.density.toDouble())
    val heightDp = still?.heightDp ?: (size.height / density.density.toDouble())
    val midY = (heightDp - hiddenDp) / 2

    // each card's drawn size as it lays out, in px; the places the cards are drawn at, worked out
    // again only when a stored place, a card or a size changes (S05c)
    val sizes = remember { mutableStateMapOf<String, IntSize>() }
    val cards = notes.map { note ->
        // held still, every card at the least size the picture's frame was worked out by (capsuleFrame)
        val seen = if (still == null) sizes[note.id] else null
        val w = if (seen == null) cardWidth else seen.width / density.density.toDouble()
        val h = if (seen == null) CARD_HEIGHT else seen.height / density.density.toDouble()
        IdeaBoardSpread.Card(note.id, BoardPoint(note.boardX, note.boardY), max(w, cardWidth), max(h, CARD_HEIGHT))
    }
    val drawn = remember(cards) { IdeaBoardSpread.places(cards) }
    // the drag's end runs in a gesture started earlier: it reads these as they are now
    val cardsNow by rememberUpdatedState(cards)
    val drawnNow by rememberUpdatedState(drawn)

    fun drawnAt(note: Note): BoardPoint = drawn[note.id] ?: BoardPoint(note.boardX, note.boardY)
    fun position(note: Note): BoardPoint {
        val at = drawnAt(note)
        return if (note.id == dragging) BoardPoint(at.x + dragX, at.y + dragY) else at
    }
    fun onScreen(p: BoardPoint) = BoardPoint(widthDp / 2 + panX + p.x * zoom, midY + panY + p.y * zoom)
    fun onBoard(x: Double, y: Double) = BoardPoint((x - widthDp / 2 - panX) / zoom, (y - midY - panY) / zoom)

    fun fitAll() {
        if (size == IntSize.Zero) return
        // the cards as drawn: their spread centres and their own sizes, which at the largest
        // text sizes are far taller than the least card; the whole room, 16 in, below the top
        // strip ([top]), with no card under the tools; never so far out that the shortest card is
        // shorter than a target (S05m item 1)
        val camera = IdeaBoardFit.firstView(notes.map { drawnAt(it) }, cards.map { IdeaBoardFit.Size(it.width, it.height) },
            IdeaBoardFit.Size(cardWidth, CARD_HEIGHT), IdeaBoardFit.Size(widthDp, heightDp), hiddenDp,
            top.value.toDouble(), tools, WardControlSize.target)
        zoom = camera.zoom; panX = camera.panX; panY = camera.panY
    }
    // the first view frames every card, until the board is moved by hand; again as the drawn
    // places change, since sizes arrive after the first layout
    LaunchedEffect(size, notes.size, hidden, top, drawn) { if (!moved && still == null) fitAll() }

    fun tapCard(id: String) {
        val from = source
        when {
            // S06c: a card edged as like the idea open in the editor links the two, with Undo
            from == null && !connecting && shapes?.editing != null && shapes.glows(id) -> shapes.link(id)
            from == null && connecting -> source = id
            from == null -> open(id)
            from == id -> { source = null }
            else -> {
                // a [[Title]] line is parted too, not doubled by a hand-made link
                if (book.isConnected(from, id)) book.disconnect(from, id) else book.link(from, id)
                source = null
            }
        }
    }

    // clipped, as iOS's board is: a card moved past the edge goes under it, not over the bars
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }) {
        val ink = wardColor(WardToken.inkSecondary)
        val chosenInk = wardColor(WardToken.primaryInk)
        // the board itself: pan, pinch, double-tap
        Canvas(Modifier.fillMaxSize()
            .pointerInput(size, hidden) {
                detectTransformGestures { centroid, pan, gesture, _ ->
                    moved = true; peek = null
                    val d = density.density.toDouble()
                    val next = (zoom * gesture).coerceIn(0.3, 2.5)
                    val cx = centroid.x / d; val cy = centroid.y / d
                    // keep the point under the fingers where it is
                    val bx = (cx - widthDp / 2 - panX) / zoom; val by = (cy - midY - panY) / zoom
                    zoom = next
                    panX = cx - widthDp / 2 - bx * zoom + pan.x / d
                    panY = cy - midY - by * zoom + pan.y / d
                }
            }
            .pointerInput(size, hidden) {
                detectTapGestures(onDoubleTap = { at ->
                    val d = density.density.toDouble()
                    adding = onBoard(at.x / d, at.y / d)
                }, onTap = { if (source != null && !connecting) source = null })
            }) {
            val d = density.density
            val byId = notes.associateBy { it.id }
            val keys = edges.map { (a, b) -> "$a|$b" }
            val lanes = IdeaLinkShape.lanes(keys)
            edges.forEachIndexed { k, (a, b) ->
                val na = byId[a] ?: return@forEachIndexed
                val nb = byId[b] ?: return@forEachIndexed
                val p = onScreen(position(na)); val q = onScreen(position(nb))
                val (lane, count) = lanes[k]
                fun px(v: Double) = (v * d).toFloat()
                // as iOS's IdeaBoardView.line: Straight one segment, Curved one quadratic
                val path = Path()
                if (straight) {
                    val (from, to) = IdeaLinkShape.straightEnds(p, q, lane, count)
                    path.moveTo(px(from.x), px(from.y))
                    path.lineTo(px(to.x), px(to.y))
                } else {
                    val curve = IdeaLinkShape.curve(p, q, lane, count)
                    path.moveTo(px(curve.start.x), px(curve.start.y))
                    path.quadraticTo(px(curve.control.x), px(curve.control.y), px(curve.end.x), px(curve.end.y))
                }
                val faded = lens != null && (a.uppercase() !in lens || b.uppercase() !in lens)
                drawPath(path, if (faded) ink.copy(alpha = ink.alpha * MapFilterView.GHOST_ALPHA) else ink, style = Stroke(width = max(1.0, 1.5 * zoom).toFloat() * d, cap = StrokeCap.Round))
            }
        }

        // S06c: TalkBack's words for a tap on a card edged as like the open idea, which links it to that
        // idea, named; and for Open, kept as an action of its own there
        val linkWord = stringResource(R.string.echoes_board_link, shapes?.editingLine() ?: "")
        val openWord = stringResource(R.string.map_peek_open)
        // what a tap on a card does now, as tapCard decides it, and its hold
        val startWord = stringResource(R.string.board_start_connection)
        val cancelWord = stringResource(R.string.sheet_cancel)
        val connectWord = stringResource(R.string.board_connect)
        val disconnectWord = stringResource(R.string.board_disconnect)
        // the cards, each centred on its spot and scaled with the board
        Layout(content = {
            notes.forEach { note ->
                key(note.id) {
                    val faded = lens != null && note.id.uppercase() !in lens
                    BoardCard(book, version, note, chosen = note.id == source, lifted = note.id == dragging, zoom = zoom, chosenInk = chosenInk,
                        // no edge while connecting: there a tap connects, and the edge would read as chosen
                        width = cardWidth, oneKind = oneKind, glows = !connecting && shapes?.glows(note.id) == true,
                        modifier = Modifier.layoutId(note.id)
                            // S06b: outside a lit day, dimmed as iOS's (IdeaBoardView.unlit)
                            .alpha(if (lit == null || note.id in lit) 1f else UNLIT)
                            // its size before the board's zoom (BoardCard's graphicsLayer), in px
                            .onSizeChanged { sizes[note.id] = it }
                            // a card the lenses leave out: faded, untouchable, not read out (S06d)
                            .then(if (faded) Modifier.alpha(MapFilterView.GHOST_ALPHA).clearAndSetSemantics { } else Modifier
                            // the whole title: shown while a mouse or stylus is over the card, or a finger
                            // rests on it; gone as it leaves or lifts (read before the gestures below)
                            .pointerInput(note.id) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val touch = event.changes.firstOrNull()?.type == PointerType.Touch
                                        when (event.type) {
                                            PointerEventType.Enter -> if (!touch) peek = note.id
                                            PointerEventType.Exit -> if (!touch && peek == note.id) peek = null
                                            PointerEventType.Press -> if (touch) peek = note.id
                                            PointerEventType.Release -> if (touch && peek == note.id) peek = null
                                        }
                                    }
                                }
                            }
                            .pointerInput(note.id) {
                                detectTapGestures(onTap = { tapCard(note.id) }, onLongPress = { peek = null; source = note.id })
                            }
                            .pointerInput(note.id) {
                                detectDragGestures(
                                    onDragStart = { peek = null; dragging = note.id; dragX = 0.0; dragY = 0.0 },
                                    onDragEnd = {
                                        val id = dragging
                                        // let go on another card, it settles in the nearest free place, among the
                                        // cards as they are drawn
                                        if (id != null) book.note(id)?.let {
                                            val own = cardsNow.firstOrNull { c -> c.id == id }
                                            val from = drawnNow[id] ?: BoardPoint(it.boardX, it.boardY)
                                            val others = cardsNow.filter { c -> c.id != id }.map { c -> c.copy(centre = drawnNow[c.id] ?: c.centre) }
                                            val at = IdeaBoardSpread.settle(BoardPoint(from.x + dragX, from.y + dragY),
                                                own?.width ?: CARD_WIDTH, own?.height ?: CARD_HEIGHT, others)
                                            book.setPosition(id, at.x, at.y)
                                        }
                                        dragging = null; dragX = 0.0; dragY = 0.0
                                    },
                                    onDragCancel = { dragging = null; dragX = 0.0; dragY = 0.0 },
                                ) { change, amount ->
                                    change.consume()
                                    dragX += amount.x / density.density / zoom
                                    dragY += amount.y / density.density / zoom
                                }
                            }
                            .semantics {
                                role = Role.Button
                                selected = note.id == source
                                // what this tap does, as tapCard decides it
                                val from = source
                                val links = from == null && !connecting && shapes?.editing != null && shapes.glows(note.id)
                                val action = when {
                                    // S06c: like the open idea, a tap links it; Open stays an action of its own
                                    links -> linkWord
                                    from == null -> if (connecting) startWord else openWord
                                    from == note.id -> cancelWord
                                    book.isConnected(from, note.id) -> disconnectWord
                                    else -> connectWord
                                }
                                onClick(action) { tapCard(note.id); true }
                                onLongClick(startWord) { source = note.id; true }
                                if (links) customActions = listOf(CustomAccessibilityAction(openWord) { open(note.id); true })
                            }))
                }
            }
        }, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val placeables = measurables.map { it to it.measure(loose) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeables.forEach { (m, placeable) ->
                    val note = book.note(m.layoutId as? String) ?: return@forEach
                    val c = onScreen(position(note))
                    placeable.place((c.x * density.density - placeable.width / 2.0).toInt(), (c.y * density.density - placeable.height / 2.0).toInt())
                }
            }
        }

        // the whole title over its card, above every card, clear of the tools; it takes no touch
        peek?.let { id -> book.note(id) }?.let { note ->
            val at = onScreen(position(note))
            val own = cards.firstOrNull { it.id == note.id }
            val w = own?.width ?: cardWidth; val h = own?.height ?: CARD_HEIGHT
            val peekWidth = IdeaBoardPeek.width(w * zoom, widthDp)
            val corner = IdeaBoardPeek.place(at.x - w * zoom / 2, at.y - h * zoom / 2, peekWidth, peekHeight,
                IdeaBoardFit.Size(widthDp, heightDp), hiddenDp, top.value.toDouble(), tools)
            Text(note.title.ifEmpty { stringResource(R.string.idea_untitled) }, style = titleStyle, color = wardColor(WardToken.ink),
                modifier = Modifier.offset(corner.x.dp, corner.y.dp).width(peekWidth.dp)
                    .onSizeChanged { peekHeight = it.height / density.density.toDouble() }
                    .semantics { testTag = BOARD_PEEK_TAG }
                    .wardRaised(WardRadius.card, WardLift.high, fill = WardToken.raised)
                    .padding(WardSpace.m.wardDp))
        }

        // no idea passes the lenses: the map's empty line, as over Space (S06d)
        if (lens != null && notes.isNotEmpty() && notes.none { it.id.uppercase() in lens }) Text(stringResource(R.string.map_lens_empty),
            Modifier.align(Alignment.Center).padding(bottom = hidden).padding(horizontal = WardSpace.xl.wardDp).semantics { testTag = MapPanelTags.FILTER_EMPTY },
            style = WardTextStyle.footnote.textStyle(), color = wardColor(WardToken.inkSecondary), textAlign = TextAlign.Center)

        if (notes.isEmpty()) {
            // the kit's empty state's gap and message type (WardEmptyState); iOS's outlined hand.tap at Title 2
            Column(Modifier.align(Alignment.Center).padding(bottom = hidden).padding(WardSpace.xl.wardDp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(WardSpace.m.wardDp)) {
                Icon(Icons.Outlined.TouchApp, null, tint = wardColor(WardToken.inkSecondary), modifier = Modifier.size(wardGlyph(26.0)))
                Text(stringResource(R.string.board_empty), style = WardTextStyle.subheadline.textStyle(),
                    color = wardColor(WardToken.inkSecondary), textAlign = TextAlign.Center)
            }
        }

        if (connecting || source != null) {
            // one height with Cancel or without it, so the capsule doesn't jump when a card is picked;
            // Cancel drops the pick, and the Connect tool ends connecting (as on iOS)
            Row(Modifier.align(Alignment.TopCenter).padding(top = WardSpace.m.wardDp).padding(horizontal = WardSpace.gutter.wardDp)
                .wardRelief(RoundedCornerShape(50), WardLift.high, wardColor(WardToken.raised))
                .padding(start = WardSpace.gutter.wardDp, end = (if (source == null) WardSpace.gutter else WardSpace.xs).wardDp,
                    top = WardSpace.xs.wardDp, bottom = WardSpace.xs.wardDp)
                .heightIn(min = WardControlSize.target.wardDp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WardSpace.s.wardDp)) {
                Icon(Icons.Outlined.Route, null, tint = wardColor(WardToken.primaryInk), modifier = Modifier.size(wardGlyph(18.0)))
                Text(stringResource(if (source == null) R.string.board_hint_first else R.string.board_hint_second),
                    Modifier.weight(1f, fill = false), style = WardTextStyle.subheadline.textStyle(), color = wardColor(WardToken.ink))
                if (source != null) WardTextButton(stringResource(R.string.sheet_cancel), { source = null }, kind = WardButtonKind.quiet, fills = false)
            }
        }

        // bottom-trailing; on the trailing edge, centred, in a broad window (iOS IdeaToolsPlacement);
        // none in the capsule's picture
        val toolsSpot = if (currentWindowShape().isBroad) Alignment.CenterEnd else Alignment.BottomEnd
        if (still == null) Box(Modifier.align(toolsSpot).padding(bottom = hidden)) {
            IdeaToolCluster {
                IdeaBoardLookTool(settings)
                IdeaToolButton(Icons.Outlined.Link, stringResource(if (connecting) R.string.board_stop_connecting else R.string.board_connect), active = connecting) {
                    connecting = !connecting; source = null
                }
                // S06c: Collide, two far-apart ideas face to face
                if (shapes != null) IdeaToolButton(Icons.Outlined.Bolt, stringResource(R.string.collide_tool),
                    modifier = Modifier.testTag(IdeaShapeTags.COLLIDE_TOOL)) { shapes.collideAny() }
                // iOS's smallcircle.filled.circle, on every Recentre
                IdeaToolButton(Icons.Outlined.RadioButtonChecked, stringResource(R.string.tool_recentre)) { fitAll() }
            }
        }
    }

    adding?.let { spot ->
        NameSheet(stringResource(R.string.new_idea_title), stringResource(R.string.new_idea_field), "", stringResource(R.string.new_idea_add), { adding = null }) { name -> book.create(name.trim(), kind = NoteKind.IDEA, at = spot) }
    }
}

/**
 * The board held still for the capsule's picture (S06d A4): its zoom and pan, the picture's size in
 * dp, and the lines' style. As iOS's IdeaBoardStill.
 */
data class BoardStill(val zoom: Double, val panX: Double, val panY: Double, val widthDp: Double, val heightDp: Double, val straight: Boolean)

/** Every card's least width: 20 letters of its title's font, never under 150 (S05m item 5). */
@Composable internal fun boardCardWidth(): Double {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val titleWidth = with(density) { measurer.measure(IdeaBoardDrop.TITLE_SAMPLE, boardTitleStyle(), maxLines = 1).size.width.toDp().value.toDouble() }
    return max(CARD_WIDTH, kotlin.math.ceil(titleWidth) + 2 * WardSpace.m)
}

/**
 * One card: its kind and folder in small type, the title, washed in its folder's colour. [version] is
 * the book's, read by no line here: a folder renamed in place reaches the card by it.
 */
@Composable private fun BoardCard(book: IdeaBook, @Suppress("UNUSED_PARAMETER") version: Int, note: Note, chosen: Boolean, lifted: Boolean, zoom: Double,
                                  chosenInk: androidx.compose.ui.graphics.Color, width: Double, oneKind: Boolean, modifier: Modifier, glows: Boolean = false) {
    val shape = RoundedCornerShape(WardRadius.card.wardDp)
    val tone = toneColor(note.folderId, book)
    val kind = note.noteKind
    val folder = book.folder(note.folderId)?.name
    // the kind's word only where the board holds both kinds; the folder's name where it has one
    val caption = folder ?: if (oneKind) null else kind.label
    val title = note.title.ifEmpty { stringResource(R.string.idea_untitled) }
    // the frost (S06a A6): deeper with each step since it was last opened; opened, it melts, at once with animations off
    val frost = frostOf(note)
    val reduce = wardReduceMotion()
    // the page's colour washed over the card, deeper by step (IdeaFrostLook)
    val night = LocalWardDark.current
    val wash by animateFloatAsState(IdeaFrostLook.opacity(night)[frost], wardEaseOut(WardMotion.longest, reduce), label = "frost")
    val frostWords = if (frost > 0) stringResource(R.string.frost_spoken) else null
    // read as drawn, the whole title first
    val spoken = listOfNotNull(title, if (oneKind) null else kind.label, folder, frostWords).joinToString(", ")
    val scale = (zoom * if (lifted) 1.04 else 1.0).toFloat()
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .width(width.dp)
        // the height the first view fits by, so its floor keeps a one-line card a target tall
        .heightIn(min = CARD_HEIGHT.dp)
        .wardRaised(WardRadius.card, if (lifted) WardLift.high else WardLift.low, fill = WardToken.raised)
        .clip(shape).background(tone.copy(alpha = 0.14f))
        .background(IdeaFrostLook.wash(night).copy(alpha = wash))
        .then(if (chosen) Modifier.border(2.dp, chosenInk, shape)
            // S06c: like the idea open in the editor: the accent's edge, still, so Reduce Motion needs nothing more
            else if (glows) Modifier.border(3.dp, wardColor(WardToken.accent), shape) else Modifier)
        .padding(WardSpace.m.wardDp)
        .semantics { testTag = BOARD_CARD_TAG; contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(WardSpace.xs.wardDp)) {
        Row(if (glows) Modifier.fillMaxWidth() else Modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(WardSpace.xs.wardDp)) {
            // grows with the reader's font scale, as iOS's symbol follows the caption
            Icon(kind.icon, null, tint = tone, modifier = Modifier.size(wardGlyph(12.0)).semantics { testTag = BOARD_KIND_TAG + kind.rawValue })
            FrostGlyph(frost)
            // a folder's name takes two lines before it ends in "…" (S05m item 8)
            if (caption != null) Text(caption, if (glows) Modifier.weight(1f) else Modifier, style = WardTextStyle.caption2.textStyle(),
                color = wardColor(WardToken.inkSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            // S06c: like the open idea, the strip's link glyph at the card's top end: a tap links it
            if (glows) {
                if (caption == null) Spacer(Modifier.weight(1f))
                Icon(Icons.Outlined.Link, null, tint = wardColor(WardToken.accent), modifier = Modifier.size(wardGlyph(12.0)))
            }
        }
        // one line, at most 20 letters wide, then "…"; the whole title shows over the card (S05m item 5)
        Text(title, style = boardTitleStyle(), color = wardColor(WardToken.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

