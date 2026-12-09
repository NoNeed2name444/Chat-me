package com.cramdown.sorta.ui.ward

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.cramdown.sorta.R
import com.cramdown.sorta.ui.sources.ReaderDoneButton
import com.cramdown.sorta.ui.sources.ReaderNavBar
import com.cramdown.sorta.ui.sources.wardRowTile
import com.cramdown.sorta.ui.wardColor

// The collapsible floating switcher (iOS Shared/Ward FloatingSwitcher, fed0105),
// shared by the lecture reader's bar (Document / Page) and Ideas' bottom
// container (List / Board / Space).

/**
 * One choice on the switcher: its value, word, glyph and test tag (the accessibility identifier),
 * and what TalkBack reads for its segment when that is more than the word (iOS's `spoken`).
 */
data class SwitcherItem<T>(val value: T, val title: String, val icon: ImageVector, val identifier: String, val spoken: String? = null)

/**
 * A soft strip raised high off the base with the chosen view pressed into it
 * and a chevron to fold it away; folded, one raised disc showing what is
 * chosen, opened with a tap, switched with a hold. At the accessibility text
 * sizes it stays the disc and a tap lists every choice in a sheet.
 */
@Composable fun <T> FloatingSwitcher(
    items: List<SwitcherItem<T>>,
    selection: T,
    onSelect: (T) -> Unit,
    collapsed: Boolean,
    setCollapsed: (Boolean) -> Unit,
    toggleTag: String,
) {
    val large = wardAccessibilitySize()
    var listing by remember { mutableStateOf(false) }
    // a light tick when the choice changes, as iOS's sensoryFeedback(.selection) (FloatingSwitcher.swift),
    // kept to the person's haptics setting; not at first show, nor when a rebuild keeps the choice
    val view = LocalView.current
    var felt by remember { mutableStateOf(selection) }
    LaunchedEffect(selection) {
        if (selection != felt) { felt = selection; view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }
    if (collapsed || large) SwitcherBubble(items, selection, onSelect, toggleTag) { if (large) listing = true else setCollapsed(false) }
    else SwitcherStrip(items, selection, onSelect, toggleTag) { setCollapsed(true) }
    if (listing) SwitcherListSheet(items, selection, { onSelect(it); listing = false }) { listing = false }
}

@Composable private fun <T> SwitcherStrip(items: List<SwitcherItem<T>>, selection: T, onSelect: (T) -> Unit, toggleTag: String, collapse: () -> Unit) {
    val tint = wardColor(WardToken.primaryInk)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(Modifier.wardRaised(26.0, WardLift.high, fill = WardToken.raised).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            items.forEach { item ->
                val chosen = item.value == selection
                val shape = RoundedCornerShape(21.dp)
                Column(Modifier.selectable(chosen, role = Role.Tab, interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(item.value) }
                    .semantics { testTag = item.identifier; item.spoken?.let { contentDescription = it } }
                    // the well the chosen segment is pressed into, with its 2-point edge in its ink
                    .then(if (chosen) Modifier.wardInset(shape).wardChosenEdge(shape, true, tint) else Modifier)
                    .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp).padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                    val ink = if (chosen) tint else wardColor(WardToken.ink)
                    Icon(item.icon, null, tint = ink, modifier = Modifier.size(wardGlyph(20.0)))
                    // read once, as the segment's spoken words when it has them
                    Text(item.title, (if (item.spoken != null) Modifier.clearAndSetSemantics {} else Modifier),
                        style = WardTextStyle.caption2.textStyle(WardWeight.bold), color = ink, maxLines = 1)
                }
            }
            IconButton(onClick = collapse, Modifier.semantics { testTag = toggleTag }) {
                Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.ward_switcher_hide), tint = wardColor(WardToken.ink), modifier = Modifier.size(wardGlyph(18.0)))
            }
        }
    }
}

/** The folded state: one disc raised off the base, showing what is chosen; held, it lists the choices. */
@OptIn(ExperimentalFoundationApi::class)
@Composable private fun <T> SwitcherBubble(items: List<SwitcherItem<T>>, selection: T, onSelect: (T) -> Unit, toggleTag: String, expand: () -> Unit) {
    val chosen = items.firstOrNull { it.value == selection } ?: items.first()
    var menu by remember { mutableStateOf(false) }
    val name = stringResource(R.string.ward_switcher_show, chosen.title)
    Box {
        // TalkBack says what a tap and a hold do, as iOS's hint does
        Box(Modifier.size(48.dp).combinedClickable(role = Role.Button, onClickLabel = stringResource(R.string.ward_switcher_tap),
            onLongClickLabel = stringResource(R.string.ward_switcher_hold), onLongClick = { menu = true }, onClick = expand)
            .semantics { contentDescription = name; testTag = toggleTag }
            .wardRaised(24.0, WardLift.high, fill = WardToken.raised), contentAlignment = Alignment.Center) {
            Icon(chosen.icon, null, tint = wardColor(WardToken.primaryInk), modifier = Modifier.size(wardGlyph(22.0)))
            // the small chevron at the top trailing corner, tucked 2 points in
            Box(Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 2.dp).wardRaised(8.0, WardLift.low).padding(3.dp)) {
                Icon(Icons.Outlined.KeyboardArrowUp, null, tint = wardColor(WardToken.inkSecondary), modifier = Modifier.size(wardGlyph(9.0)))
            }
        }
        DropdownMenu(menu, { menu = false }) {
            items.forEach { item ->
                // read once, as its spoken words when it has them
                DropdownMenuItem(text = { Text(item.title, if (item.spoken != null) Modifier.clearAndSetSemantics {} else Modifier) },
                    leadingIcon = { Icon(item.icon, null) }, onClick = { menu = false; onSelect(item.value) },
                    modifier = Modifier.semantics { item.spoken?.let { contentDescription = it } })
            }
        }
    }
}

/** Every choice as a list, one to a row: the switcher at the accessibility text sizes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun <T> SwitcherListSheet(items: List<SwitcherItem<T>>, selection: T, choose: (T) -> Unit, onDone: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone, containerColor = wardColor(WardToken.background)) {
        ReaderNavBar(stringResource(R.string.ward_switcher_list_title), trailing = { ReaderDoneButton(onClick = onDone) })
        items.forEach { item ->
            val chosen = item.value == selection
            // read as the segment is: its spoken words when it has them
            Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.Button) { choose(item.value) }
                .then(if (item.spoken != null) Modifier.clearAndSetSemantics { contentDescription = item.spoken } else Modifier)
                .wardRowTile().heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(item.icon, null, tint = wardColor(WardToken.primaryInk), modifier = Modifier.size(wardGlyph(26.0)))
                Text(item.title, Modifier.weight(1f), style = WardType.headline.textStyle(), color = wardColor(WardToken.ink))
                if (chosen) Icon(Icons.Outlined.Check, null, tint = wardColor(WardToken.primaryInk))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
