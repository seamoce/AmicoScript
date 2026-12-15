import Foundation
import SwiftUI

func ui(_ key: String, _ arguments: CVarArg...) -> String {
    let value = Bundle.main.localizedString(forKey: key, value: nil, table: nil)
    return arguments.isEmpty ? value : String(format: value, locale: .current, arguments: arguments)
}

func clockText(_ value: Double) -> String {
    guard value.isFinite else { return "–:––" }
    let seconds = Int(max(0, value))
    if seconds >= 3600 { return String(format: "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) }
    return String(format: "%d:%02d", seconds / 60, seconds % 60)
}

func spokenTime(_ value: Double) -> String {
    let formatter = DateComponentsFormatter()
    formatter.allowedUnits = [.hour, .minute, .second]
    formatter.unitsStyle = .full
    return formatter.string(from: max(0, value)) ?? clockText(value)
}

struct NotebookRule: View {
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.colorScheme) private var appearance

    var body: some View {
        Rectangle().fill(contrast == .increased && appearance == .dark ? Palette.inkMuted.opacity(0.5) : Palette.border)
            .frame(height: 1)
            .accessibilityHidden(true)
    }
}

struct NotebookButton: View {
    enum Tone { case primary, secondary, quiet, destructive }

    let title: String
    let icon: String?
    let tone: Tone
    let fillsWidth: Bool
    let inset: CGFloat
    let action: () -> Void

    init(_ title: String, icon: String? = nil, tone: Tone = .primary, fillsWidth: Bool = true,
         inset: CGFloat = 14, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.tone = tone
        self.fillsWidth = fillsWidth
        self.inset = inset
        self.action = action
    }

    var body: some View {
        Button(role: tone == .destructive ? .destructive : nil, action: action) {
            HStack(spacing: 8) {
                if let icon { Image(systemName: icon).accessibilityHidden(true) }
                Text(title).multilineTextAlignment(.center)
            }
            .font(PlexType.sans(17, .bold))
            .foregroundStyle(ink)
            .frame(maxWidth: fillsWidth ? .infinity : nil, minHeight: Metrics.buttonHeight)
            .padding(.horizontal, inset)
            .background(ground, in: RoundedRectangle(cornerRadius: 14))
            .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(NotebookPress())
    }

    private var ground: Color {
        switch tone {
        case .primary: Palette.brandFill
        case .secondary: Palette.surfaceAlt
        case .quiet: .clear
        case .destructive: Palette.danger
        }
    }

    private var ink: Color {
        switch tone {
        case .primary: .white
        case .secondary: Palette.ink
        case .quiet: Palette.brand
        case .destructive: Palette.onDanger
        }
    }
}

struct NotebookPress: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(enabled ? (configuration.isPressed ? 0.75 : 1) : 0.45)
    }
}

struct NotebookIcon: View {
    let symbol: String
    let title: String
    var color = Palette.ink
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 21, weight: .medium))
                .foregroundStyle(color)
                .frame(minWidth: Metrics.minimumTarget, minHeight: Metrics.minimumTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .accessibilityLabel(title)
    }
}

struct NotebookEmpty: View {
    let symbol: String
    let title: String
    let subtitle: String

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: symbol).font(.system(size: 37, weight: .light))
                .foregroundStyle(Palette.brand).accessibilityHidden(true)
            Text(title).font(PlexType.sans(28, .bold, relativeTo: .title))
            Text(subtitle).font(PlexType.sans(16)).foregroundStyle(Palette.inkMuted)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 40)
        .padding(.horizontal, 20)
        .multilineTextAlignment(.center)
    }
}

extension View {
    func notebookColumn() -> some View {
        frame(maxWidth: Metrics.maximumContentWidth)
            .padding(.horizontal, Metrics.gutter)
            .frame(maxWidth: .infinity)
    }

    func notebookPage() -> some View {
        foregroundStyle(Palette.ink)
            .background(Palette.canvas.ignoresSafeArea())
            .tint(Palette.brand)
    }

    func notebookBar(_ title: String) -> some View {
        navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(Palette.canvas, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
    }
}

struct NotebookScrubber: View {
    let position: Double
    let duration: Double
    let seek: (Double) -> Void

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(Palette.surfaceAlt)
                Capsule().fill(Palette.brandFill)
                    .frame(width: proxy.size.width * min(1, max(0, position / duration)))
            }
            .frame(height: 5)
            .frame(maxHeight: .infinity)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged { gesture in
                guard proxy.size.width > 0 else { return }
                seek(min(1, max(0, gesture.location.x / proxy.size.width)) * duration)
            })
        }
        .frame(height: 44)
        .accessibilityLabel(ui("Position"))
        .accessibilityValue(spokenTime(position))
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: seek(min(duration, position + 15))
            case .decrement: seek(max(0, position - 15))
            @unknown default: break
            }
        }
    }
}

struct NotebookProgress: View {
    let value: Double
    var track = Palette.surfaceAlt

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(track)
                Capsule().fill(Palette.brandFill)
                    .frame(width: proxy.size.width * min(1, max(0, value)))
            }
        }
        .frame(height: 8)
        .accessibilityValue(value.formatted(.percent.precision(.fractionLength(0))))
    }
}
