import SwiftUI
import UIKit

// Reference implementation of Design/STYLE.md. It is not part of the app target:
// copy it to App/Theme.swift when a variant has been chosen, and keep only that variant's fonts.

extension Color {
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(hex: dark) : UIColor(hex: light) })
    }
}

private extension UIColor {
    convenience init(hex: UInt32) {
        self.init(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255,
                  blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
    }
}

enum Palette {
    static let canvas = Color(light: 0xF2F3EF, dark: 0x12181A)
    /// Reading page, variant C only.
    static let paper = Color(light: 0xFBFBF9, dark: 0x12181A)
    static let surface = Color(light: 0xFFFFFF, dark: 0x1C2427)
    static let surfaceAlt = Color(light: 0xE9ECE6, dark: 0x283134)
    static let border = Color(light: 0xD8DCD5, dark: 0x354043)
    /// Non-text marks only: grabbers, toggles that are off, waveforms still to transcribe.
    static let mark = Color(light: 0xB4BCB4, dark: 0x5A6769)
    static let ink = Color(light: 0x1C2629, dark: 0xECEEE9)
    static let inkMuted = Color(light: 0x55625F, dark: 0xA7B2AE)
    /// Accent for text, icons and waveforms.
    static let brand = Color(light: 0x2961C5, dark: 0x8DB0F2)
    /// Accent behind white text. The same in both appearances.
    static let brandFill = Color(light: 0x2961C5, dark: 0x2961C5)
    static let brandMuted = Color(light: 0xE3EBF8, dark: 0x1E2F4E)
    /// Full-bleed field, variant B only.
    static let field = Color(light: 0x2961C5, dark: 0x12294F)
    static let onField = Color.white
    static let onFieldMuted = Color(light: 0xDBE6FA, dark: 0xDBE6FA)
    static let good = Color(light: 0x1F7A4E, dark: 0x6CC596)
    static let warning = Color(light: 0x8A5A0E, dark: 0xE3B566)
    static let danger = Color(light: 0xA8322A, dark: 0xF2A198)
    /// Text or icon on a `danger` fill.
    static let onDanger = Color(light: 0xFFFFFF, dark: 0x1C2427)
    static let highlight = Color(light: 0xF6E3A6, dark: 0xF6E3A6)
    static let onHighlight = Color(light: 0x1C2629, dark: 0x1C2629)
}

enum Metrics {
    static let gutter: CGFloat = 16
    static let readingGutter: CGFloat = 24
    static let cardRadius: CGFloat = 16
    static let buttonHeight: CGFloat = 52
    static let minimumTarget: CGFloat = 44
    static let maximumContentWidth: CGFloat = 680
}

/// Sizes are the default (Large) Dynamic Type size. `relativeTo` makes them scale.
enum PlexType { // variant A
    static func sans(_ size: CGFloat, _ weight: Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        .custom("IBMPlexSans-\(weight.rawValue)", size: size, relativeTo: style)
    }
    static func mono(_ size: CGFloat, _ weight: Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        .custom("IBMPlexMono-\(weight.rawValue)", size: size, relativeTo: style)
    }
    enum Weight: String { case regular = "Regular", medium = "Medium", bold = "Bold" }
}

enum ReadingType { // variants B and C
    static func sans(_ size: CGFloat, _ weight: Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        .custom("AtkinsonHyperlegibleNext-Regular\(weight.rawValue)", size: size, relativeTo: style)
    }
    static func serif(_ size: CGFloat, _ weight: Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        .custom("Literata-Regular\(weight.rawValue)", size: size, relativeTo: style)
    }
    /// Named instances of a variable font, as Core Text exposes them.
    enum Weight: String { case regular = "", medium = "_Medium", bold = "_Bold" }
}
