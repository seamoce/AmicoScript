import SwiftUI
import UIKit

/// The same preparation screen is used by onboarding, Models, and the transcript reader.
struct ModelPreparation: View {
    let model: Workstation
    let close: () -> Void
    let later: () -> Void
    let ready: () -> Void

    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.verticalSizeClass) private var heightClass

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 4) {
                NotebookIcon(symbol: "chevron.left", title: ui("Back"), action: back)
                    .disabled(model.phase == .pausing)
                Text(ui("Preparation")).font(PlexType.sans(17, .bold)).multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity).accessibilityAddTraits(.isHeader)
                Color.clear.frame(width: Metrics.minimumTarget, height: 1).accessibilityHidden(true)
            }.padding(.horizontal, 8).padding(.bottom, 4)

            GeometryReader { proxy in
                ScrollView {
                    content
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 24)
                        .padding(.top, isFailure || textSize.isAccessibilitySize || heightClass == .compact
                                 ? 16 : min(144, proxy.size.height * 0.24))
                        .padding(.bottom, 16)
                }.scrollBounceBehavior(.basedOnSize)
            }
            VStack(spacing: 8) {
                if isFailure {
                    action(ui("Try again"), ink: .white, fill: Palette.brandFill) { _ = model.prepare() }
                        .disabled(model.busy)
                    action(ui("Later"), ink: Palette.brand, fill: .clear, perform: later)
                } else {
                    action(ui("Cancel"), ink: Palette.ink, fill: Palette.surfaceAlt, perform: back)
                        .disabled(model.phase == .pausing)
                }
            }.padding(.horizontal, 20).padding(.top, 8)
        }
        .frame(maxWidth: Metrics.maximumContentWidth)
        .frame(maxWidth: .infinity)
        .notebookPage()
        .onChange(of: model.preparationOutcome, initial: true) { _, outcome in
            if outcome == .ready { ready() }
            if outcome == .cancelled { close() }
        }
    }

    private var isFailure: Bool {
        switch model.preparationOutcome {
        case .offline, .failed: true
        default: false
        }
    }

    private var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    @ViewBuilder private var content: some View {
        switch model.preparationOutcome {
        case .offline:
            failure(symbol: "wifi.slash", title: ui("No connection"),
                    message: ui("The network is only needed to download the model. Connect and try again."))
        case .failed(let message):
            failure(symbol: "exclamationmark.triangle", title: ui("The model is not ready"), message: message)
        default:
            switch model.phase {
            case let .downloading(value):
                VStack(alignment: .leading, spacing: 14) {
                    Text(value.formatted(.percent.precision(.fractionLength(0))))
                        .font(PlexType.mono(56, .bold, relativeTo: .largeTitle)).tracking(-1.7)
                        .accessibilityLabel(ui("Download progress"))
                        .accessibilityValue(value.formatted(.percent.precision(.fractionLength(0))))
                    NotebookProgress(value: value, height: 10).accessibilityHidden(true)
                    Text(ui("Downloading %@", model.engine.title)).font(PlexType.sans(20, .bold))
                        .accessibilityAddTraits(.isHeader)
                    Text(ui(isPad ? "Then I’ll prepare it for this iPad. The first time can take a while."
                                 : "Then I’ll prepare it for this iPhone. The first time can take a while."))
                        .font(PlexType.sans(17)).foregroundStyle(Palette.inkMuted)
                }
            case .firstLoad:
                VStack(alignment: .leading, spacing: 14) {
                    ProgressView().accessibilityHidden(true)
                    Text(ui(isPad ? "Preparing it for this iPad" : "Preparing it for this iPhone"))
                        .font(PlexType.sans(20, .bold)).accessibilityAddTraits(.isHeader)
                    Text(ui("This happens only the first time and can take a while. Keep the app open."))
                        .font(PlexType.sans(17)).foregroundStyle(Palette.inkMuted)
                }
            default:
                if model.phase == .pausing { ProgressView(ui("Cancelling")).font(PlexType.sans(17, .medium)) }
            }
        }
    }

    private func failure(symbol: String, title: String, message: String) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Image(systemName: symbol).font(.system(size: 48, weight: .medium))
                .foregroundStyle(Palette.danger).frame(width: 56, height: 56).accessibilityHidden(true)
            Text(title).font(PlexType.sans(28, .bold, relativeTo: .title)).accessibilityAddTraits(.isHeader)
            Text(message).font(PlexType.sans(17)).foregroundStyle(Palette.inkMuted)
        }
    }

    private func back() {
        if isFailure { close() }
        else if model.busy { model.stop() }
    }

    private func action(_ title: String, ink: Color, fill: Color, perform: @escaping () -> Void) -> some View {
        Button(action: perform) {
            Text(title).font(PlexType.sans(17, .bold)).multilineTextAlignment(.center)
                .foregroundStyle(ink).padding(.horizontal, 14).padding(.vertical, 8)
                .frame(maxWidth: .infinity, minHeight: Metrics.buttonHeight)
                .background(fill, in: RoundedRectangle(cornerRadius: 14))
                .contentShape(RoundedRectangle(cornerRadius: 14))
        }.buttonStyle(NotebookPress())
    }
}
