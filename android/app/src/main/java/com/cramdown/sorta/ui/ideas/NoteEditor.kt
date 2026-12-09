package com.cramdown.sorta.ui.ideas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cramdown.sorta.R
import com.cramdown.sorta.data.Note
import com.cramdown.sorta.ideas.IdeaBook
import com.cramdown.sorta.ideas.IdeaStops
import com.cramdown.sorta.ideas.NoteEditing
import com.cramdown.sorta.ideas.NoteMarkdown
import com.cramdown.sorta.ui.sources.ReaderDoneButton
import com.cramdown.sorta.ui.sources.ReaderNavBar
import com.cramdown.sorta.ui.sources.wardRowTile
import com.cramdown.sorta.ui.ward.*
import com.cramdown.sorta.ui.wardColor
import kotlinx.coroutines.delay

// The editor (S05): one idea, its title, its folder, its details (written, or read laid out as
// Markdown), what it links to and what links to it. Typing `[[` offers the ideas it could mean.
// Changes save half a second after the last key and on leaving. Shown in place of the list, with
// the system's Back; following a link opens that idea here, Back returning along the trail.
// Copied from Stethoscore (reference/stethoscore-aec2af1c/android/app/src/main/java/com/stethoscore/
// app/ui/ideas/NoteEditor.kt): NoteEditor and its trail (:68-81), the page (:84-237) with its save
// (:98-111), the title and details fields, the `[[` suggestions, the link sections and the delete
// confirm, LinkRow (:243-252), MarkdownReader and inline (:295-337) and LinkPicker (:339-373).
// Cut: the kind chip (:255-267) and Turn into cards with its alert (:214-224, :233-236), which
// were study's; the folder chip's menu (:270-283), which is the folder chooser now; the kind
// glyphs and folder colours; and every literal size. The words are in strings.xml.

/** The test tag on the editor's page. */
const val EDITOR_TAG = "idea-editor"
/** The test tag on the link picker's content. */
const val LINK_PICKER_TAG = "link-picker"
/** The editor's Back along the trail and its Link to an idea…, as iOS's identifiers. */
const val EDITOR_BACK_TAG = "editor-back"
const val EDITOR_LINK_TAG = "editor-link"

/**
 * The editor on [noteId]. [resume]: opened from "You were saying…" (S06a), so the details take the
 * caret where the person stopped.
 */
@Composable fun NoteEditor(model: IdeasModel, settings: IdeasSettings, noteId: String, bottom: Dp,
                           choose: (String) -> Unit, delete: (String) -> Unit, resume: Boolean = false,
                           notice: @Composable () -> Unit = {}, onClose: () -> Unit) {
    var trail by rememberSaveable { mutableStateOf(listOf<String>()) }
    var currentId by rememberSaveable { mutableStateOf(noteId) }
    val book = model.book
    val note = book.note(currentId)
    if (note == null) { LaunchedEffect(currentId) { if (trail.isEmpty()) onClose() else { currentId = trail.last(); trail = trail.dropLast(1) } }; return }

    key(currentId) {
        NoteEditorPage(model, settings, note, bottom, notice, resume = resume && currentId == noteId, backTitle = trail.lastOrNull()?.let { book.note(it) }?.let { ideaLine(it) },
            go = { id -> if (id != currentId) { trail = trail + currentId; currentId = id } },
            back = { if (trail.isEmpty()) onClose() else { currentId = trail.last(); trail = trail.dropLast(1) } },
            choose = choose, delete = { delete(it); onClose() }, done = onClose)
    }
}

@Composable private fun NoteEditorPage(
    model: IdeasModel, settings: IdeasSettings, note: Note, bottom: Dp, notice: @Composable () -> Unit, resume: Boolean, backTitle: String?,
    go: (String) -> Unit, back: () -> Unit, choose: (String) -> Unit, delete: (String) -> Unit, done: () -> Unit,
) {
    val id = note.id
    val shapes = LocalIdeaShapes.current
    // S06c: a split or a join of this idea (or its Undo) changes its words from outside: read afresh then,
    // so the next save never puts the old words back (the menu items save before they ask)
    val reshaped = shapes?.reshaped ?: 0
    var title by rememberSaveable(id, reshaped) { mutableStateOf(model.book.note(id)?.title ?: note.title) }
    // the details with their caret (S06a): a marked idea opens with it where the person stopped
    var bodyField by rememberSaveable(id, reshaped, stateSaver = TextFieldValue.Saver) {
        val now = model.book.note(id) ?: note
        mutableStateOf(TextFieldValue(now.body, TextRange((now.stoppedAt ?: now.body.length).coerceIn(0, now.body.length))))
    }
    val body = bodyField.text
    val bodyFocus = remember { FocusRequester() }
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val book = model.book
    val reading = settings.reading
    val ax = wardAccessibilitySize()

    fun save() {
        val now = model.book.note(id) ?: return
        // the field's state as it is now: a save from the page's going (onDispose) runs long after this composition
        model.book.update(now.copy(title = NoteEditing.storedTitle(title), body = bodyField.text))
    }
    // half a second after the last key, and whenever the page goes
    LaunchedEffect(title, body) { delay(500); save() }
    // opened (S06a): its frost goes; left mid-sentence, it is marked with the caret's place, and a finished sentence clears it
    LaunchedEffect(id) {
        model.book.markOpened(id, IdeaClock.now())
        if (resume && !reading) runCatching { bodyFocus.requestFocus() }
    }
    val leftAt by rememberUpdatedState(bodyField)
    // the save of the latest composition (S06c): after a split or a join the words are new state, and the
    // first composition's save would put the old words back as the page goes
    val saveLatest by rememberUpdatedState { save() }
    DisposableEffect(id) { onDispose { saveLatest(); model.book.setStopped(id, IdeaStops.stoppedAt(leftAt.text, leftAt.selection.end)) } }
    fun leave(then: () -> Unit) { save(); then() }
    /** A hand-made link removed, with Undo in the banner over the bar, as a link from the echoes has. */
    fun unlink(other: String) { if (shapes != null) shapes.unlink(id, other) else model.book.unlink(id, other) }
    fun openTitle(name: String) {
        save()
        val found = model.book.resolve("[[$name]]").firstOrNull()
        go(found ?: model.book.create(name, folderId = note.folderId).id)
    }
    BackHandler { leave(back) }

    Column(Modifier.fillMaxSize().semantics { testTag = EDITOR_TAG }) {
        ReaderNavBar("",
            leading = {
                // Back along the trail: the kit's circle, as iOS's wardCircle, saying where it goes
                // ("Back to Buy brushes"). ReaderBackButton is that circle with the words "Back"
                // fixed, which would lose the idea's name iOS says, so the circle is used as it is.
                if (backTitle != null) {
                    WardCircleButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.up_row_spoken, backTitle), { leave(back) },
                        Modifier.semantics { testTag = EDITOR_BACK_TAG })
                }
            },
            trailing = {
                Box {
                    WardCircleButton(Icons.Rounded.MoreHoriz, stringResource(R.string.sort_more), { menu = true })
                    DropdownMenu(menu, { menu = false }, containerColor = wardColor(WardToken.background)) {
                        // S06c: Split…, Join with… and Collide with…, the plain ways to the map's gestures
                        if (shapes != null) {
                            MenuItem(stringResource(R.string.shape_split), tag = IdeaShapeTags.MENU_SPLIT) { menu = false; save(); shapes.askSplit(id) }
                            MenuItem(stringResource(R.string.shape_join), tag = IdeaShapeTags.MENU_JOIN) { menu = false; save(); shapes.askJoin(id) }
                            MenuItem(stringResource(R.string.shape_collide), tag = IdeaShapeTags.MENU_COLLIDE) { menu = false; save(); shapes.askCollide(id) }
                        }
                        MenuItem(stringResource(R.string.editor_delete), destructive = true) { menu = false; deleting = true }
                    }
                }
                ReaderDoneButton { leave(done) }
            })

        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = WardSpace.gutter.wardDp),
            verticalArrangement = Arrangement.spacedBy(WardSpace.m.wardDp)) {
            // the title, in a well
            EditorField(title, { title = it }, stringResource(R.string.editor_title), WardType.title, Modifier.fillMaxWidth(), well = true)
            FolderChip(book, note) { save(); choose(id) }
            // S06b: where a shared idea came from, under its folder
            note.sharedFrom?.let { SharedFromMark(it) }

            EditorSection(stringResource(R.string.editor_body))
            if (reading) MarkdownReader(body, Modifier.fillMaxWidth().wardRowTile(), openTitle = ::openTitle)
            else {
                Box(Modifier.fillMaxWidth().wardRowTile()) {
                    EditorBodyField(bodyField, { bodyField = it }, stringResource(R.string.editor_body),
                        Modifier.fillMaxWidth().heightIn(min = IdeasLayout.bodyMinHeight.dp).focusRequester(bodyFocus))
                }
                val suggestions = NoteEditing.suggestions(body, book.notes, id)
                if (suggestions.isNotEmpty()) FlowRowOf(suggestions.map { it.title }) { name -> NoteEditing.complete(body, name).let { bodyField = TextFieldValue(it, TextRange(it.length)) } }
            }
            Text(stringResource(R.string.editor_hint), style = WardTextStyle.footnote.textStyle(), color = wardColor(WardToken.inkSecondary))
            // S06c: the older ideas that share a rare word with this one; a tap links it. Under the details'
            // hint, which is about the field, and over the links, which it adds to
            EchoesStrip(book, model.version, note, title, body, shapes)

            // the ideas this one links to, shown once there is one; "Link to an idea…" is offered once,
            // in the bar with Write / Read, never as a row here as well (S05's next step, item 8; as iOS)
            val outgoing = NoteEditing.outgoing(book, id, body)
            val missing = NoteEditing.unresolved(book, body)
            if (outgoing.isNotEmpty() || missing.isNotEmpty()) EditorSection(stringResource(R.string.editor_linked))
            val byHand = book.note(id)?.links?.toSet() ?: emptySet()
            val hand = stringResource(R.string.editor_how_hand)
            val outText = stringResource(R.string.editor_how_text_out)
            // each row keyed by its idea, so a row's swipe state stays with that idea when another is unlinked
            outgoing.forEach { other ->
                key("out-$other") {
                    book.note(other)?.let {
                        LinkRow(it, if (other in byHand) hand else outText, unlink = if (other in byHand) ({ unlink(other) }) else null) { save(); go(other) }
                    }
                }
            }
            missing.forEach { name ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { openTitle(name) }.wardRowTile(),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WardSpace.m.wardDp)) {
                    Icon(Icons.Rounded.AddCircleOutline, null, tint = wardColor(WardToken.primaryInk), modifier = Modifier.size(wardGlyph(20.0)))
                    Column(Modifier.weight(1f)) {
                        Text(name, style = WardType.body.textStyle(), color = wardColor(WardToken.ink))
                        Text(stringResource(R.string.editor_missing), style = WardTextStyle.footnote.textStyle(), color = wardColor(WardToken.inkSecondary))
                    }
                }
            }

            val incoming = NoteEditing.backlinks(book, id, body)
            if (incoming.isNotEmpty()) {
                EditorSection(stringResource(R.string.editor_linked_here))
                val inText = stringResource(R.string.editor_how_text_in)
                incoming.forEach { other ->
                    key("in-$other") {
                        book.note(other)?.let { from ->
                            val manual = id in from.links
                            LinkRow(from, if (manual) hand else inText, unlink = if (manual) ({ unlink(other) }) else null) { save(); go(other) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(WardSpace.l.wardDp))
        }

        // the action bar, above the navigation bar and the keyboard: Write / Read, and Link to an idea…
        // [segment] sizes Write / Read: the full width when stacked, else its width, given up before the Link button is squeezed
        val bar: @Composable (segment: Modifier) -> Unit = { segment ->
            val write = stringResource(R.string.editor_write)
            val read = stringResource(R.string.editor_read)
            WardSegmented(reading, listOf(false, true), { save(); settings.setReading(it) }, segment) { r, text, ink ->
                Text(if (r) read else write, style = text, color = ink)
            }
            // Link to an idea…, in words, as iOS's wardCompact button
            WardTextButton(stringResource(R.string.editor_link_to), { save(); picking = true },
                Modifier.semantics { testTag = EDITOR_LINK_TAG }, kind = WardButtonKind.compact, fills = false)
        }
        // the app's banner ("Ideas joined.", Undo) over the bar, as the Sort screen has it over the Sort / Map
        // switch and iOS's editor over its bar (IdeasView's Foot leaves it out while the editor is open)
        notice()
        if (ax) Column(Modifier.fillMaxWidth().padding(horizontal = WardSpace.gutter.wardDp).padding(top = WardSpace.s.wardDp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(WardSpace.s.wardDp), horizontalAlignment = Alignment.CenterHorizontally) { bar(Modifier.fillMaxWidth()) }
        else Row(Modifier.fillMaxWidth().padding(horizontal = WardSpace.gutter.wardDp).padding(top = WardSpace.s.wardDp, bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(WardSpace.m.wardDp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            bar(Modifier.weight(1f, fill = false).widthIn(min = IdeasLayout.segmentedWidth.dp))
        }
    }

    if (picking) LinkPicker(book, model.version, id) { picking = false }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, containerColor = wardColor(WardToken.background),
        title = { Text(stringResource(R.string.editor_delete_title), color = wardColor(WardToken.ink)) },
        text = { Text(stringResource(R.string.editor_delete_body), color = wardColor(WardToken.ink)) },
        confirmButton = { TextButton(onClick = { deleting = false; delete(id) }) { Text(stringResource(R.string.editor_delete_confirm), color = wardColor(WardToken.danger)) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.sheet_cancel), color = wardColor(WardToken.primaryInk)) } })
}

/** The `[[` suggestions, as compact buttons that wrap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FlowRowOf(names: List<String>, pick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(WardSpace.s.wardDp), verticalArrangement = Arrangement.spacedBy(WardSpace.xs.wardDp)) {
        names.forEach { name -> WardTextButton(name, { pick(name) }, kind = WardButtonKind.compact, fills = false) }
    }
}

/**
 * A text field of the editor's, wrapping: the title in a well ([well], wardField) with the focus
 * ring, the details flat on their tile. The placeholder is Biro Grey, the caret the accent's ink.
 */
@Composable private fun EditorField(value: String, onValue: (String) -> Unit, label: String, type: WardTypeSpec, modifier: Modifier, well: Boolean) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(WardRadius.field.wardDp)
    BasicTextField(value, onValue,
        modifier.heightIn(min = WardControlSize.target.wardDp)
            .then(if (well) Modifier.wardFocusRing(shape, focused, wardColor(WardControlStates.focusInk)) else Modifier)
            .semantics { contentDescription = label },
        interactionSource = source,
        textStyle = type.textStyle().copy(color = wardColor(WardToken.ink)),
        cursorBrush = SolidColor(wardColor(WardToken.primaryInk)),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { inner ->
            Box(if (well) Modifier.fillMaxWidth().wardField() else Modifier.fillMaxWidth(), contentAlignment = Alignment.TopStart) {
                if (value.isEmpty()) Text(label, style = type.textStyle(), color = wardDisabledInk())
                inner()
            }
        })
}

/** The details as EditorField writes them, flat on their tile, holding the caret's place (S06a). */
@Composable private fun EditorBodyField(value: TextFieldValue, onValue: (TextFieldValue) -> Unit, label: String, modifier: Modifier) {
    BasicTextField(value, onValue,
        modifier.heightIn(min = WardControlSize.target.wardDp).semantics { contentDescription = label },
        textStyle = WardType.body.textStyle().copy(color = wardColor(WardToken.ink)),
        cursorBrush = SolidColor(wardColor(WardToken.primaryInk)),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopStart) {
                if (value.text.isEmpty()) Text(label, style = WardType.body.textStyle(), color = wardDisabledInk())
                inner()
            }
        })
}

@Composable private fun EditorSection(text: String) {
    WardSectionLabel(text, Modifier.padding(top = WardSpace.s.wardDp))
}

/** The idea's folder, as the kit's chip: its name, or To sort; it opens the folder chooser. Its glyph is the accent, as iOS's (`Color.wardGlyph`). */
@Composable private fun FolderChip(book: IdeaBook, note: Note, onClick: () -> Unit) {
    val name = book.folder(note.folderId)?.name ?: stringResource(R.string.sort_title)
    val spoken = stringResource(R.string.editor_chip_spoken, name)
    WardChipButton(name, onClick, Modifier.semantics { contentDescription = spoken }, icon = Icons.Outlined.Folder,
        role = Role.Button, iconTint = wardColor(WardToken.accent))
}

/** A linked idea: its first line, and how it is linked; a hand-made one can be unlinked (swipe, menu, action). */
@OptIn(ExperimentalFoundationApi::class)
@Composable private fun LinkRow(note: Note, caption: String, unlink: (() -> Unit)?, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val unlinkWords = stringResource(R.string.editor_unlink)
    val row: @Composable () -> Unit = {
        Box {
            Column(Modifier.fillMaxWidth()
                .combinedClickable(role = Role.Button, onLongClick = if (unlink != null) ({ menu = true }) else null, onClick = onClick)
                .wardRowTile()
                .semantics { if (unlink != null) customActions = listOf(CustomAccessibilityAction(unlinkWords) { unlink(); true }) }) {
                Text(ideaLine(note), style = WardType.body.textStyle(), color = wardColor(WardToken.ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(caption, style = WardTextStyle.footnote.textStyle(), color = wardColor(WardToken.inkSecondary))
            }
            if (unlink != null) DropdownMenu(menu, { menu = false }, containerColor = wardColor(WardToken.background)) {
                MenuItem(unlinkWords, destructive = true) { menu = false; unlink() }
            }
        }
    }
    if (unlink != null) SwipeRow(lead = null, trail = unlinkWords to unlink) { row() } else row()
}

/** The idea laid out (NoteMarkdownView): headings, bullets, quotes, code, rules; `[[links]]` open ideas. */
@Composable private fun MarkdownReader(text: String, modifier: Modifier, openTitle: (String) -> Unit) {
    val blocks = NoteMarkdown.blocks(text)
    val ink = wardColor(WardToken.ink)
    val soft = wardColor(WardToken.inkSecondary)
    val link = wardColor(WardToken.primaryInk)
    val hairline = wardColor(WardToken.hairline)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(WardSpace.s.wardDp)) {
        if (blocks.isEmpty()) Text(stringResource(R.string.editor_body), style = WardType.body.textStyle(), color = wardDisabledInk())
        blocks.forEach { block ->
            when (block) {
                is NoteMarkdown.Block.Heading -> Text(inline(block.text, link, openTitle), Modifier.semantics { heading() },
                    style = when (block.level) { 1 -> WardTextStyle.title2; 2 -> WardTextStyle.title3; else -> WardTextStyle.headline }.textStyle(WardWeight.bold), color = ink)
                is NoteMarkdown.Block.Bullet -> Row(Modifier.padding(start = (block.depth * WardSpace.l).dp), horizontalArrangement = Arrangement.spacedBy(WardSpace.s.wardDp)) {
                    Text(if (block.marker.firstOrNull()?.isDigit() == true) block.marker else "•", style = WardType.body.textStyle(), color = soft)
                    Text(inline(block.text, link, openTitle), style = WardType.body.textStyle(), color = ink)
                }
                is NoteMarkdown.Block.Quote -> Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(WardSpace.m.wardDp)) {
                    Box(Modifier.width(WardSpace.xs.wardDp).fillMaxHeight().wardInset(CircleShape))
                    Text(inline(block.text, link, openTitle), style = WardType.body.textStyle().copy(fontStyle = FontStyle.Italic), color = soft)
                }
                is NoteMarkdown.Block.Code -> Text(block.text, Modifier.fillMaxWidth().wardField(), style = WardTextStyle.callout.textStyle(mono = true), color = ink)
                NoteMarkdown.Block.Rule -> HorizontalDivider(color = hairline)
                is NoteMarkdown.Block.Paragraph -> Text(inline(block.text, link, openTitle), style = WardType.body.textStyle(), color = ink)
            }
        }
    }
}

private fun inline(line: String, link: Color, openTitle: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    for (span in NoteMarkdown.inline(line)) {
        val style = SpanStyle(
            fontWeight = if (span.bold) FontWeight.Bold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
            fontFamily = if (span.code) FontFamily.Monospace else null,
            textDecoration = if (span.strike) TextDecoration.LineThrough else null,
        )
        val links = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
        when {
            span.noteLink != null -> withLink(LinkAnnotation.Clickable(span.noteLink, links) { openTitle(span.noteLink) }) { withStyle(style) { append(span.text) } }
            span.url != null -> withLink(LinkAnnotation.Url(span.url, links)) { withStyle(style) { append(span.text) } }
            else -> withStyle(style) { append(span.text) }
        }
    }
}

/**
 * Link to an idea (NoteLinkPicker): every other idea, found by title; a tick joins or parts. [version] as FolderChooser's.
 * [overMap] keeps the bar's icons light over a 3D look (the map's Link to…).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun LinkPicker(book: IdeaBook, version: Int, id: String, overMap: Boolean = false, onDone: () -> Unit) {
    var query by remember { mutableStateOf("") }
    // read again whenever the book changes: the book is changed in place, so [version] is what moves
    val others = remember(book, version, id) { book.notes.filter { it.id != id }.sortedByDescending { it.updatedAt } }
    val linkedIds = remember(book, version, id) { others.filter { book.isLinked(id, it.id) }.map { it.id }.toSet() }
    // every word, anywhere in the title, details or tags (IdeaBook.search, as iOS's picker)
    val shown = remember(book, version, id, query) { book.searchOthers(query, id) }
    ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = wardColor(WardToken.background)) {
        if (overMap) LightIconsOverTheMap()
        Column(Modifier.fillMaxWidth().semantics { testTag = LINK_PICKER_TAG }) {
            // each tick joins or parts at once, so the sheet has Done and no Cancel, as the reference's
            ReaderNavBar(stringResource(R.string.picker_title), trailing = { ReaderDoneButton(onClick = onDone) })
            val search = stringResource(R.string.picker_search)
            Box(Modifier.padding(horizontal = WardSpace.gutter.wardDp)) {
                WardTextField(query, { query = it }, Modifier.fillMaxWidth().semantics { contentDescription = search }, placeholder = search)
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = IdeasLayout.chooserMaxHeight.dp), contentPadding = PaddingValues(WardSpace.s.wardDp)) {
                if (shown.isEmpty() && query.isNotBlank()) item {
                    Text(stringResource(R.string.picker_none, query.trim()), Modifier.fillMaxWidth().padding(WardSpace.s.wardDp),
                        style = WardTextStyle.subheadline.textStyle(), color = wardColor(WardToken.inkSecondary))
                }
                items(shown, key = { it.id }) { other ->
                    val linked = other.id in linkedIds
                    val line = ideaLine(other)
                    Row(Modifier.fillMaxWidth().toggleable(linked, role = Role.Checkbox) { if (linked) book.unlink(id, other.id) else book.link(id, other.id) }
                        .wardRowTile().semantics(mergeDescendants = true) { contentDescription = line },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(WardSpace.m.wardDp)) {
                        Text(line, Modifier.weight(1f), style = WardType.body.textStyle(), color = wardColor(WardToken.ink), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (linked) Icon(Icons.Rounded.Check, null, tint = wardColor(WardToken.primaryInk), modifier = Modifier.size(wardGlyph(20.0)))
                    }
                }
            }
            Spacer(Modifier.height(WardSpace.l.wardDp))
        }
    }
}
