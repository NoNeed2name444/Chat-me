import SwiftUI

// The Ideas map's own panels over the SceneKit view (Graph3DView): the peek
// card a tap brings up, a body's options (held still on it), the pickers
// its options open, and the Link length bar from the Look menu. The
// decisions behind them are GraphTouchModel.swift's.

/// Something the map is asked to do from SwiftUI (a link chip, Show links,
/// Fly in, a selection kept across a rebuild). `serial` tells a new request
/// from the one already done.
struct GraphMapCommand: Equatable {
    enum Kind: Equatable {
        case none
        case select(UUID, glide: Bool)
        case clear
        case links(UUID?)
        case flyIn(UUID)
        /// The design preview: a body held still, as a finger would.
        case previewHold(UUID)
    }

    var kind: Kind = .none
    var serial: Int = 0

    mutating func send(_ next: Kind) {
        kind = next
        serial += 1
    }
}

/// A note opened from the map (the sheet's item).
struct GraphReading: Identifiable, Equatable {
    let id: UUID
}

/// A body whose options are up, and where on screen it was held (nil:
/// from the card's More).
struct GraphOptionsTarget: Identifiable, Equatable {
    let id: UUID
    let folder: Bool
    let home: Bool
    var point: CGPoint? = nil
}

/// The widths of the panels over the map: none spreads wider than a
/// phone's on a broad window.
enum GraphPanel {
    /// The peek card and the Link length bar.
    static let maxWidth: CGFloat = 520
    /// The first-run card, sized so it clears the round tools on a phone.
    static let hintWidth: CGFloat = 320
    /// The hint over a map with no folders yet.
    static let emptyHintWidth: CGFloat = 340
}

// MARK: - The peek card

/// A small soft card raised high at the bottom: what the chosen body is,
/// its first lines and its links (a note), or its counts and latest notes
/// (a folder). Tap it, swipe it up or press Open to read it.
struct GraphPeekCardView: View {
    static let zoomID: String = "graphPeek"

    let content: GraphPeekContent
    let folder: Bool
    let linksShown: Bool
    var zoom: Namespace.ID?
    let open: () -> Void
    let showLinks: () -> Void
    let flyIn: () -> Void
    let chip: (UUID) -> Void
    /// The body's options (More).
    let more: [String]
    let option: (String) -> Void
    /// S06b: a loose idea's lean (GraphSkyBodies.lean) and its File there.
    var lean: GraphSkyLean? = nil
    var fileThere: () -> Void = {}
    /// S06b: where a shared idea came from (Note.sharedFrom).
    var source: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: WardSpace.s) {
            header
            ForEach(Array(content.lines.enumerated()), id: \.offset) { _, line in
                Text(line)
                    .wardFont(.subheadline)
                    .foregroundStyle(Color.wardInkSecondary)
                    .lineLimit(2)
            }
            if let source { SharedFromMark(mark: source) }
            if let lean { GraphLeanRow(lean: lean, file: fileThere) }
            if !content.chips.isEmpty { chipRow }
            buttons
        }
        .wardCard(lift: .high)
        .frame(maxWidth: GraphPanel.maxWidth, alignment: .leading)
        .contentShape(RoundedRectangle(cornerRadius: WardRadius.card, style: .continuous))
        .onTapGesture(perform: open)
        .simultaneousGesture(swipeUp)
        .modifier(GraphZoomSource(zoom: zoom))
        .accessibilityElement(children: .contain)
        .accessibilityLabel(content.spoken)
        .accessibilityAction(named: Text(content.primary), open)
        .accessibilityIdentifier("graphPeekCard")
    }

    private var header: some View {
        HStack(alignment: .firstTextBaseline) {
            // 2, under the scale's 4, so the lines read as one item (WardRow)
            VStack(alignment: .leading, spacing: 2) {
                Text(content.title)
                    .wardFont(.headline)
                    .foregroundStyle(Color.wardInk)
                    .lineLimit(2)
                    .accessibilityIdentifier("graphPeekTitle")
                Text(content.kind)
                    .wardFont(.caption)
                    .foregroundStyle(Color.wardInkSecondary)
            }
            Spacer(minLength: WardSpace.s)
            Image(systemName: "chevron.up")
                .wardFont(.caption.weight(.semibold))
                .foregroundStyle(Color.wardInkSecondary)
                .accessibilityHidden(true)
        }
    }

    /// The links as soft chips; the row reaches into the card's margin so
    /// the chips' lights are not cut where it scrolls, while the chips line
    /// up with the words above.
    private var chipRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: WardSpace.s) {
                ForEach(content.chips, id: \.id) { item in
                    Button {
                        chip(item.id)
                    } label: {
                        Text(item.title)
                            .wardFont(.caption)
                            .lineLimit(1)
                    }
                    .buttonStyle(WardChipButtonStyle())
                    .accessibilityHint("Selects it on the map.")
                }
                if content.moreLinks > 0 {
                    Text("+\(content.moreLinks) more")
                        .wardFont(.caption)
                        .foregroundStyle(Color.wardInkSecondary)
                }
            }
            .padding(.horizontal, WardSpace.s)
        }
        .padding(.horizontal, -WardSpace.s)
    }

    @ViewBuilder
    private var buttons: some View {
        HStack(spacing: WardSpace.s) {
            Button(content.primary, systemImage: folder ? "folder" : "doc.text", action: open)
                .buttonStyle(.wardCompact)
                .accessibilityIdentifier("graphPeekOpen")
            if folder {
                Button("Fly in", systemImage: "scope", action: flyIn)
                    .buttonStyle(.wardQuiet)
            } else {
                Button(linksShown ? "All links" : "Show links", systemImage: "point.3.connected.trianglepath.dotted",
                       action: showLinks)
                    .buttonStyle(.wardQuiet)
                    .accessibilityIdentifier("graphPeekLinks")
                Menu {
                    ForEach(more.filter { $0 != "Open" }, id: \.self) { item in
                        let role: ButtonRole? = item == "Delete" ? ButtonRole.destructive : nil
                        Button(item, role: role) { option(item) }
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .wardFont(.circleGlyph)
                        .foregroundStyle(Color.wardInk)
                        .frame(width: WardControlSize.target, height: WardControlSize.target)
                        .contentShape(Circle())
                }
                .wardRaised(in: Circle(), lift: .low)
                .contentShape(.hoverEffect, Circle())
                .hoverEffect(.highlight)
                .accessibilityLabel("More")
            }
        }
        .lineLimit(1)
    }

    private var swipeUp: some Gesture {
        DragGesture(minimumDistance: 16)
            .onEnded { value in
                if value.translation.height < -40 { open() }
            }
    }
}

/// The card is where the opened note grows from (a zoom transition).
private struct GraphZoomSource: ViewModifier {
    let zoom: Namespace.ID?

    func body(content: Content) -> some View {
        if let zoom {
            content.matchedTransitionSource(id: GraphPeekCardView.zoomID, in: zoom)
        } else {
            content
        }
    }
}

// MARK: - A body's options

/// The options held on a body, as a soft raised list next to where it was
/// held, its rows parted by etched grooves.
struct GraphNodeMenuView: View {
    /// The list's width; Graph3DView keeps it this far and a gutter from
    /// the screen's sides.
    static let width: CGFloat = 230

    let title: String
    let items: [String]
    let pick: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title)
                .wardFont(.footnote.weight(.semibold))
                .foregroundStyle(Color.wardInkSecondary)
                .lineLimit(1)
                .padding(.horizontal, WardSpace.l)
                .padding(.vertical, WardSpace.s)
            ForEach(items, id: \.self) { item in
                let role: ButtonRole? = item == "Delete" ? ButtonRole.destructive : nil
                WardEtch()
                Button(role: role) {
                    pick(item)
                } label: {
                    Label(item, systemImage: Self.symbol(item))
                        .wardFont(.body)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, WardSpace.l)
                        .padding(.vertical, WardSpace.m)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(item == "Delete" ? Color.wardDanger : Color.wardInk)
            }
        }
        .frame(width: Self.width)
        .wardRaised(in: RoundedRectangle(cornerRadius: WardRadius.card, style: .continuous), lift: .high)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("graphNodeMenu")
    }

    static func symbol(_ item: String) -> String {
        switch item {
        case "Open", "Open folder": return "doc.text"
        case "Rename": return "pencil"
        case "Link to\u{2026}": return "link"
        case "Choose folder": return "folder"
        case "Add idea here": return "plus"
        // as the editor's menu (NoteEditorView) and the Collide tool
        case "Split\u{2026}": return "scissors"
        case "Join with\u{2026}": return "arrow.triangle.merge"
        case "Collide with\u{2026}": return "bolt"
        case "Delete": return "trash"
        default: return "circle"
        }
    }
}

// MARK: - Pickers

/// Link to…: every other note, searchable; picking one links them.
struct GraphNotePicker: View {
    @EnvironmentObject private var notes: NoteStore
    @Environment(\.dismiss) private var dismiss
    let from: UUID
    @State private var query: String = ""

    var body: some View {
        NavigationStack {
            List(found) { note in
                Button {
                    notes.link(from, note.id)
                    dismiss()
                } label: {
                    HStack {
                        Text(note.title.isEmpty ? "Untitled" : note.title)
                        Spacer()
                        if notes.isLinked(from, note.id) {
                            Image(systemName: "checkmark")
                                .foregroundStyle(Color.wardInkSecondary)
                                .accessibilityLabel("Linked")
                        }
                    }
                }
                .wardRowBackground()
            }
            .wardForm()
            .wardFont(.body)
            .searchable(text: $query)
            .navigationTitle("Link to")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                    .buttonStyle(.wardQuiet)
                }
                .sharedBackgroundVisibility(.hidden)
            }
        }
    }

    private var found: [Note] {
        let others: [Note] = notes.notes.filter { $0.id != from }
        let q: String = query.trimmingCharacters(in: .whitespaces).lowercased()
        let kept: [Note] = q.isEmpty ? others : others.filter { $0.title.lowercased().contains(q) }
        return kept.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }
}

// MARK: - Link length

/// The Look menu's Link length: a slider from Shorter to Longer over the
/// map, the same stored value as Settings > Look and feel. The map is
/// rebuilt when the finger lifts (or a step button is pressed), each body
/// gliding to its new place.
struct GraphLinkLengthBar: View {
    @Binding var value: Double
    let done: () -> Void
    @State private var dragging: Double?
    /// A finger is on the slider: only then does a new value wait for the
    /// lift. VoiceOver's swipe up or down, which ends no edit, commits at once.
    @State private var editing: Bool = false

    var body: some View {
        let shown: Double = dragging ?? value
        VStack(alignment: .leading, spacing: WardSpace.s) {
            HStack {
                Text("Link length")
                    .wardFont(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.wardInk)
                Spacer()
                Text(GraphLinkLength.spoken(shown))
                    .wardFont(.footnote.monospacedDigit())
                    .foregroundStyle(Color.wardInkSecondary)
                Button("Done") {
                    // a value still held (an edit that never ended) is kept
                    if let held = dragging {
                        dragging = nil
                        commit(held)
                    }
                    done()
                }
                    .buttonStyle(.wardCompact)
                    .accessibilityIdentifier("linkLengthDone")
            }
            HStack(spacing: WardSpace.m) {
                Button {
                    commit(shown - GraphLinkLength.step)
                } label: {
                    Image(systemName: "minus")
                }
                .buttonStyle(.wardCircle)
                .accessibilityLabel("Shorter")
                Slider(value: slider, in: GraphLinkLength.shortest...GraphLinkLength.longest,
                       step: GraphLinkLength.step) {
                    Text("Link length")
                } minimumValueLabel: {
                    Text("Shorter").wardFont(.caption2).foregroundStyle(Color.wardInkSecondary)
                } maximumValueLabel: {
                    Text("Longer").wardFont(.caption2).foregroundStyle(Color.wardInkSecondary)
                } onEditingChanged: { now in
                    editing = now
                    if !now, let held = dragging {
                        dragging = nil
                        commit(held)
                    }
                }
                .accessibilityValue(GraphLinkLength.spoken(shown))
                .accessibilityIdentifier("linkLengthSlider")
                Button {
                    commit(shown + GraphLinkLength.step)
                } label: {
                    Image(systemName: "plus")
                }
                .buttonStyle(.wardCircle)
                .accessibilityLabel("Longer")
            }
        }
        .wardCard(lift: .high)
        .frame(maxWidth: GraphPanel.maxWidth)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("linkLengthBar")
    }

    /// While dragging only the label follows; the map is rebuilt on lift.
    /// A change with no finger on it (VoiceOver's adjust) is committed now.
    private var slider: Binding<Double> {
        Binding<Double>(
            get: { dragging ?? value },
            set: { next in
                if editing {
                    dragging = next
                } else {
                    dragging = nil
                    commit(next)
                }
            }
        )
    }

    private func commit(_ next: Double) {
        let clamped: Double = GraphLinkLength.clamped(next)
        if clamped != value { value = clamped }
    }
}

/// Which themes' first-run card has shown the touch lines.
enum GraphMapTouch {
    static let seenKey: String = "vignette.space.touchHintSeen"

    static func seen(_ raw: String, _ theme: GraphTheme) -> Bool {
        raw.split(separator: ",").contains { String($0) == theme.rawValue }
    }

    static func marking(_ raw: String, _ theme: GraphTheme) -> String {
        if seen(raw, theme) { return raw }
        return raw.isEmpty ? theme.rawValue : raw + "," + theme.rawValue
    }
}

/// The region the camera is flown in to, at the top of the map ("Examples ·
/// 14 notes"), on a soft plate pressed in as a label is: large, plain type
/// that stays readable over any glow, read by VoiceOver as a heading.
struct GraphRegionPill: View {
    let text: String

    var body: some View {
        Text(text)
            .wardFont(.subheadline.weight(.semibold))
            .foregroundStyle(Color.wardInk)
            .lineLimit(1)
            .padding(.horizontal, WardSpace.gutter)
            .padding(.vertical, WardSpace.s)
            .wardInset(in: Capsule())
            .accessibilityAddTraits(.isHeader)
            .accessibilityLabel("Zoomed in to " + text)
            .accessibilityIdentifier("graphRegionPill")
    }
}
