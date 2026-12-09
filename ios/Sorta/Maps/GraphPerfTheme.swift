import SwiftUI

// The Performance theme (GraphTheme.performance) in the Ideas map: the
// engine's Metal map (GraphPerfMapView) in place of the SceneKit scene,
// with the map's own controls round it unchanged (Graph3DView: the filter,
// the Look menu, Recentre, the peek card, a body's options). This file is
// the glue: it builds the engine's scene off the main thread from the
// adapter's snapshot (or a synthetic vault of 100,000, 300,000 or 1,000,000
// notes, the readout's demos - the million drawn by the chunked engine,
// GraphPerfMillionRenderer), and turns the engine's hits back into notes
// and folders.

/// The demo maps the readout offers (never the owner's notes).
enum GraphPerfDemo {
    static let key: String = "vignette.space.perfDemo"
    static let sizes: [Int] = [100_000, 300_000, 1_000_000]
    /// From this size up, the chunked engine draws it.
    static let million: Int = 1_000_000
}

/// The map with its speed readout (top left): notes and links; frames a
/// second against the screen's fastest, and a frame's time against one
/// refresh; and what this frame drew. Its menu swaps in a demo vault.
struct GraphPerfSpace: View {
    let source: GraphPerfSource?
    let filter: GraphFilter
    /// The ideas Map mode's lenses let through, nil with none on (S06d A2).
    var lens: Set<UUID>? = nil
    let recenter: Int
    var command = GraphMapCommand()
    var chosen: UUID? = nil
    var linksFor: UUID? = nil
    var touch = GraphTouchHandlers()
    var bold: Bool = false
    /// The glass over the map, measured as the other themes' is
    /// (Graph3DView.mapInsets): the reader's own safe area reads 0 inside
    /// `.ignoresSafeArea()`, so without it the first view ran under the
    /// strip (S05j 6b). Nil (the design preview's own) reads the safe area.
    var mapInsets: ((GeometryProxy) -> GraphInsets)? = nil
    @AppStorage(GraphPerfDemo.key) private var demo: Int = 0
    @State private var stats = GraphPerfStats()
    /// The engine's reports so far (the design preview's drawn check).
    @State private var reports: Int = 0
    /// A map is drawn; until then the wait says what is happening, as the
    /// other themes' does (Graph3DView) and Android's (IdeasSpace Building).
    @State private var shown: Bool = false
    @Environment(\.graphics) private var graphics
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        ZStack(alignment: .topLeading) {
            GeometryReader { geo in
                map(insets: edges(geo))
            }
            .ignoresSafeArea()
            if !shown && stats.failed.isEmpty {
                Text(demoInForce > 0 ? "Building \(demoInForce.formatted()) ideas and their links"
                                     : "Laying out your ideas")
                    .wardFont(.subheadline)
                    .foregroundStyle(Color.wardInkSecondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .allowsHitTesting(false)
            }
            // the design preview only: what the frames drew, for the render
            // check (MapRenderTests), as Graph3DView's GraphDrawnElement
            if GraphPreview.isOn {
                Color.clear
                    .frame(width: 1, height: 1)
                    .accessibilityElement()
                    .accessibilityIdentifier("graphDrawn")
                    .accessibilityLabel("Drawn")
                    .accessibilityValue(GraphDrawnCount(frames: reports, bodies: stats.drawnBodies,
                                                        links: stats.drawnLines).line)
            }
            // a developer's meter: the personal build's, or a demo's (its
            // menu is the way back to the owner's notes); never over a
            // user's own notes (GraphPerfReadout)
            if GraphPerfReadout.shown(developer: PersonalBuild.isOn, demo: demoInForce) {
                readout
                    .padding(.leading, WardSpace.gutter)
                    .padding(.top, 8)
            }
        }
    }

    /// The glass on each edge, left and right as on screen.
    private func edges(_ geo: GeometryProxy) -> EdgeInsets {
        guard let mapInsets else { return geo.safeAreaInsets }
        let glass: GraphInsets = mapInsets(geo)
        return EdgeInsets(top: CGFloat(glass.top), leading: CGFloat(glass.left),
                          bottom: CGFloat(glass.bottom), trailing: CGFloat(glass.right))
    }

    @ViewBuilder
    private func map(insets: EdgeInsets) -> some View {
        #if canImport(Metal) && canImport(MetalKit)
        GraphPerfMap(source: source, demo: demoInForce, filter: filter, lens: lens, recenter: recenter, insets: insets,
                     command: command, chosen: chosen, linksFor: linksFor, touch: touch, tier: tier, bold: bold,
                     contrast: contrast == .increased, reduceMotion: reduceMotion, onStats: { stats = $0; if GraphPreview.isOn { reports += 1 } },
                     onShown: { shown = true })
        #else
        Text("This device can\u{2019}t draw the Performance map. Choose another theme.")
        #endif
    }

    /// The demo asked for: the stored choice, or the design preview's.
    /// The million map opens from nowhere until its "quad" error is traced
    /// (docs/scoping.md, section 1), so a million asked for is no demo.
    private var demoInForce: Int {
        let asked: Int = GraphPreview.isOn ? (GraphPreview.perfDemo ?? 0) : demo
        return asked >= GraphPerfDemo.million ? 0 : asked
    }

    /// What the picker ticks is the demo in force, so a million stored by an
    /// older build ticks "Your ideas", which is what shows.
    private var demoBinding: Binding<Int> {
        GraphPreview.isOn ? .constant(demoInForce) : Binding(get: { demoInForce }, set: { demo = $0 })
    }

    /// High quality or Smooth (the Graphics setting); Low Power Mode saves more.
    private var tier: GraphPerfTier {
        if ProcessInfo.processInfo.isLowPowerModeEnabled { return .saver }
        return graphics.tier == .high ? .high : .smooth
    }

    private var readout: some View {
        Menu {
            Picker("Map", selection: demoBinding) {
                Text("Your ideas").tag(0)
                Text("Demo: 100,000 ideas").tag(GraphPerfDemo.sizes[0])
                Text("Demo: 300,000 ideas").tag(GraphPerfDemo.sizes[1])
            }
            .pickerStyle(.inline)
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                if !stats.failed.isEmpty {
                    Text(stats.failed)
                        .font(.caption.weight(.semibold))
                }
                Text(stats.line)
                    .font(.caption.monospacedDigit().weight(.semibold))
                Text(stats.pace)
                    .font(.caption.monospacedDigit().weight(.semibold))
                Text(stats.drawn)
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(Color.wardInkSecondary)
                if !stats.stages.isEmpty {
                    Text(stats.stages)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(Color.wardInkSecondary)
                }
                if !stats.depth.isEmpty {
                    Text(stats.depth)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(Color.wardInkSecondary)
                }
                // on screen the phase only; the tour's numbers stay in the
                // accessibility value (the proof reads them there), so the
                // readout never grows over the map it measures
                if !stats.tourPhase.isEmpty {
                    Text("tour: " + stats.tourPhase)
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(Color.wardInkSecondary)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .wardRaised(in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .foregroundStyle(Color.wardInk)
        .accessibilityLabel("Speed")
        .accessibilityValue(stats.spoken)
        .accessibilityHint("How fast the map draws. Opens the demo maps of 100,000 and 300,000 ideas.")
        .accessibilityIdentifier("perfReadout")
    }
}

#if canImport(Metal) && canImport(MetalKit)
/// The engine's map view in SwiftUI.
struct GraphPerfMap: UIViewRepresentable {
    let source: GraphPerfSource?
    let demo: Int
    let filter: GraphFilter
    let lens: Set<UUID>?
    let recenter: Int
    let insets: EdgeInsets
    let command: GraphMapCommand
    let chosen: UUID?
    let linksFor: UUID?
    let touch: GraphTouchHandlers
    let tier: GraphPerfTier
    let bold: Bool
    /// Increase Contrast: the depth fade starts later and stops short of the ground.
    let contrast: Bool
    let reduceMotion: Bool
    let onStats: (GraphPerfStats) -> Void
    /// A map is drawn (the waiting line over it goes).
    var onShown: () -> Void = {}

    func makeCoordinator() -> GraphPerfCoordinator {
        GraphPerfCoordinator(recenter: recenter, commandSerial: command.serial)
    }

    func makeUIView(context: Context) -> GraphPerfMapView {
        let view = GraphPerfMapView(frame: .zero)
        context.coordinator.attach(view)
        apply(to: view, context.coordinator)
        return view
    }

    func updateUIView(_ view: GraphPerfMapView, context: Context) {
        apply(to: view, context.coordinator)
    }

    static func dismantleUIView(_ view: GraphPerfMapView, coordinator: GraphPerfCoordinator) {
        coordinator.stop()
    }

    private func apply(to view: GraphPerfMapView, _ c: GraphPerfCoordinator) {
        c.touch = touch
        c.onShown = onShown
        view.onStats = onStats
        view.reduceMotion = reduceMotion
        view.insets = (Float(insets.top), Float(insets.leading), Float(insets.bottom), Float(insets.trailing))
        view.preferredFPS = GraphQuality.frameRate
        view.setTier(tier, bold: bold, contrast: contrast)
        view.accessibilityLabel = GraphTheme.performance.mapLabel
        view.accessibilityHint = GraphTheme.performance.hint
        c.load(source: source, demo: demo)
        c.apply(filter: GraphPerfAdapter.filter(filter), lens: lens)
        c.choose(chosen, links: linksFor)
        if c.commandSerial != command.serial {
            c.commandSerial = command.serial
            c.run(command.kind)
        }
        if c.recenter != recenter {
            c.recenter = recenter
            view.recentre()
        }
    }
}

/// Builds the map off the main thread, and speaks for it to the Ideas map:
/// a hit on a body is that note or folder; on a folder's glow, that folder
/// (and the camera flies in). In a demo vault nothing reaches the notes: a
/// tap chooses the body on the map itself.
@MainActor
final class GraphPerfCoordinator {
    weak var view: GraphPerfMapView?
    var touch = GraphTouchHandlers()
    var recenter: Int
    var commandSerial: Int
    private(set) var scene: GraphPerfScene?
    private var loadedKey: String = ""
    private var building: Task<Void, Never>?
    private var demo: Bool = false
    /// The chunked million map is showing.
    private var million: Bool = false
    private var filter: GraphPerfFilter = .all
    /// The lenses' ideas, nil with none on (S06d A2).
    private var lens: Set<UUID>?
    private var maskedScene: Int = -1
    private var sceneNumber: Int = 0
    private var chosenID: UUID?
    private var linksID: UUID?
    /// A card's request that came before any map was shown, run once one is.
    private var pending: GraphMapCommand.Kind?
    /// Told once a map is shown, or none ever can be (the waiting line goes).
    var onShown: () -> Void = {}

    init(recenter: Int, commandSerial: Int) {
        self.recenter = recenter
        self.commandSerial = commandSerial
    }

    func attach(_ view: GraphPerfMapView) {
        self.view = view
        view.onTap = { [weak self] hit in self?.tapped(hit) }
        view.onDoubleTap = { [weak self] hit in self?.doubleTapped(hit) }
        view.onHold = { [weak self] hit, point in self?.held(hit, at: point) }
    }

    func stop() {
        building?.cancel()
        building = nil
        view?.metal.isPaused = true
    }

    /// Builds the map again when the notes changed or the demo was switched.
    func load(source: GraphPerfSource?, demo size: Int) {
        let key: String = size > 0 ? "demo \(size)" : "notes \(source?.version ?? -1)"
        guard key != loadedKey else { return }
        let input: GraphPerfInput? = size > 0 ? nil : source?.input
        guard size > 0 || input != nil else { return }
        loadedKey = key
        demo = size > 0
        building?.cancel()
        if size >= GraphPerfDemo.million {
            building = Task { [weak self] in
                let made: GraphPerfMillionMap.Outcome = await Task.detached(priority: .userInitiated) {
                    GraphPerfMillionMap.demo(notes: size)
                }.value
                // a newer map wanted, or the map gone: nothing to say
                guard !Task.isCancelled, let self else { return }
                switch made {
                case .built(let map): self.show(million: map)
                case .failed(let why): self.view?.fail(why)
                case .cancelled: return
                }
            }
            return
        }
        building = Task { [weak self] in
            let made: GraphPerfScene? = await Task.detached(priority: .userInitiated) { () -> GraphPerfScene? in
                let wanted: GraphPerfInput = input ?? GraphPerfSynthetic.make(GraphPerfSynthetic.Spec(notes: size))
                return GraphPerfScene.build(wanted)
            }.value
            guard !Task.isCancelled, let self else { return }
            // nothing built: said on the map, not a silent empty view
            guard let made else {
                self.view?.fail(.sceneNotBuilt)
                return
            }
            self.show(made)
        }
    }

    private func show(million made: GraphPerfMillionMap) {
        scene = made.scene
        million = true
        sceneNumber += 1
        view?.show(million: made)
        onShown()
    }

    /// The scene is taken only once the view shows it, so a hit (a body's
    /// number) is never read through a scene the renderer does not draw.
    private func show(_ made: GraphPerfScene) {
        guard let view else { return }
        guard view.show(made) else {
            // a device with no Metal says so on the map: nothing to wait for
            if !view.canDraw { onShown() }
            return
        }
        scene = made
        million = false
        sceneNumber += 1
        applyMask()
        applyChoice()
        onShown()
        if let kind = pending {
            pending = nil
            run(kind)
        }
    }

    func apply(filter next: GraphPerfFilter, lens: Set<UUID>? = nil) {
        guard next != filter || lens != self.lens || maskedScene != sceneNumber else { return }
        filter = next
        self.lens = lens
        applyMask()
    }

    private func applyMask() {
        guard let scene, let view else { return }
        maskedScene = sceneNumber
        view.setMask(demo ? nil : scene.graph.mask(filter, only: lens))
    }

    /// What the Ideas map has chosen, and whose links it shows.
    func choose(_ id: UUID?, links: UUID?) {
        guard !demo else { return }
        guard id != chosenID || links != linksID else { return }
        chosenID = id
        linksID = links
        applyChoice()
    }

    private func applyChoice() {
        guard let scene, let view, !demo else { return }
        view.select(chosenID.flatMap { scene.body($0) })
        view.focus(linksID.flatMap { scene.body($0) })
    }

    /// A request from the card: a link chip's glide, Fly in, the design preview's hold.
    func run(_ kind: GraphMapCommand.Kind) {
        guard let scene, let view, !million else {
            // no map yet: kept for the first one (the serial is already used)
            if self.scene == nil { pending = kind }
            return
        }
        switch kind {
        case .select(let id, let glide):
            if glide, let b = scene.body(id) { view.fly(toBody: b) }
        case .flyIn(let id):
            guard let b = scene.body(id) else { return }
            if scene.isNote(b) {
                view.fly(toBody: b)
            } else {
                view.fly(toCluster: b - scene.graph.noteCount)
            }
        case .previewHold(let id):
            guard let b = scene.body(id), let point = view.screenPoint(of: b) else { return }
            let hold: (UUID, CGPoint) -> Void = touch.hold
            DispatchQueue.main.async { hold(id, point) }
        case .none, .clear, .links:
            break
        }
    }

    private func tapped(_ hit: GraphPerfHit?) {
        guard let scene, let view else { return }
        switch hit {
        case .body(let b)?:
            if demo {
                view.select(b)
            } else {
                touch.select(scene.id(b))
            }
        case .cluster(let s)?:
            view.fly(toCluster: s)
            if !demo && s < scene.graph.folderCount { touch.select(scene.graph.folderIDs[s]) }
        case nil:
            if demo {
                view.select(nil)
            } else {
                touch.select(nil)
            }
        }
    }

    private func doubleTapped(_ hit: GraphPerfHit?) {
        guard let scene, let view, case .body(let b)? = hit else { return }
        if demo {
            view.fly(toBody: b)
        } else if let id = scene.id(b) {
            touch.double(id)
        }
    }

    private func held(_ hit: GraphPerfHit, at point: CGPoint) {
        guard let scene, !demo else { return }
        switch hit {
        case .body(let b):
            if let id = scene.id(b) { touch.hold(id, point) }
        case .cluster(let s):
            if s < scene.graph.folderCount { touch.hold(scene.graph.folderIDs[s], point) }
        }
    }
}
#endif
