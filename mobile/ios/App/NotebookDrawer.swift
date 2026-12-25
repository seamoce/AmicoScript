import SwiftUI

struct NotebookDrawer<Content: View>: View {
    let title: String
    var subtitle: String? = nil
    let detent: PresentationDetent
    var canClose = true
    var close: (() -> Void)? = nil
    var headerAlignment: VerticalAlignment = .top
    @ViewBuilder let content: () -> Content

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: headerAlignment, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(PlexType.sans(24, .bold, relativeTo: .title2)).accessibilityAddTraits(.isHeader)
                    if let subtitle {
                        Text(subtitle).font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                            .lineLimit(2)
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
                NotebookIcon(symbol: "xmark", title: ui("Close")) {
                    if let close { close() } else { dismiss() }
                }.background(Palette.surfaceAlt, in: Circle()).disabled(!canClose)
            }
            .padding(.horizontal, 20)

            ScrollView {
                VStack(alignment: .leading, spacing: 12, content: content)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20).padding(.bottom, 12)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .frame(maxWidth: Metrics.maximumContentWidth)
        .frame(maxWidth: .infinity)
        .padding(.top, 24)
        .foregroundStyle(Palette.ink)
        .tint(Palette.brand)
        .presentationBackground(Palette.canvas)
        .presentationDetents([textSize.isAccessibilitySize ? .fraction(0.65) : detent, .large])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(28)
        .presentationContentInteraction(.scrolls)
        .presentationCompactAdaptation(.sheet)
    }
}

/// One action in a drawer's grouped list.
struct NotebookDrawerAction: View {
    let title: String
    let symbol: String
    var role: ButtonRole? = nil
    let action: () -> Void

    var body: some View {
        Button(role: role, action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol).font(.system(size: 19, weight: .medium))
                    .frame(width: 24).accessibilityHidden(true)
                Text(title).font(PlexType.sans(17, .medium)).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .foregroundStyle(role == .destructive ? Palette.danger : Palette.ink)
            .padding(.vertical, 8).frame(minHeight: 52).contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
    }
}

struct NotebookDrawerField: View {
    let title: String
    @Binding var text: String
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(PlexType.sans(14, .medium)).foregroundStyle(Palette.inkMuted)
                .accessibilityHidden(true)
            TextField(title, text: $text, prompt: Text(verbatim: ""))
                .font(PlexType.sans(17))
                .focused($focused)
                .padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 50)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 13))
                .overlay {
                    RoundedRectangle(cornerRadius: 13)
                        .strokeBorder(focused ? Palette.brand : Palette.border, lineWidth: focused ? 2 : 1)
                        .allowsHitTesting(false)
                }
        }
    }
}
