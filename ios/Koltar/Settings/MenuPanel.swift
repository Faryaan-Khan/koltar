import SwiftUI

/// The main menu, grown out of the Menu target in the search capsule. Floating thick glass,
/// 28 top corners and bottom corners concentric with the screen.
struct MenuPanel: View {
    /// The menu's rows in order, each with the sheet it opens.
    static let items: [(icon: KoltarIcon, titleKey: String, sheet: AppModel.Sheet)] = [
        (.star, "ui.menu_saved_places", .savedPlaces),
        (.settings, "menu_settings", .settings),
        (.help, "ui.menu_help", .help),
        (.info, "menu_about", .about),
    ]

    let onOpen: (AppModel.Sheet) -> Void
    let onClose: () -> Void

    @State private var revealed = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            SheetHandle()
            HStack {
                Text(L10n.appName)
                    .koltarText(KoltarTypeScale.sheetTitle)
                    .foregroundStyle(KoltarColor.ink)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                GlassCircleButton(icon: .close, label: L10n.string("cd_close_menu"), action: onClose)
            }
            .padding(.leading, KoltarShape.contentInset)
            .padding(.trailing, 8)

            VStack(spacing: 0) {
                ForEach(Array(Self.items.enumerated()), id: \.offset) { index, item in
                    if index > 0 {
                        Rectangle().fill(KoltarColor.outline.opacity(0.35)).frame(height: 1).padding(.leading, 54)
                    }
                    row(item.icon, item.titleKey) { onOpen(item.sheet) }
                }
            }
            .padding(.bottom, 12)
            // Rows are uncovered by a clip growing down from the top edge with the panel.
            .mask(alignment: .top) {
                Rectangle().frame(maxHeight: revealed ? .infinity : 0)
            }
        }
        .onAppear {
            if reduceMotion {
                revealed = true
            } else {
                withAnimation(KoltarMotion.sheetMask) { revealed = true }
            }
        }
    }

    private func row(_ icon: KoltarIcon, _ key: String, action: @escaping () -> Void) -> some View {
        SheetRow(icon: icon, title: L10n.string(key), action: action) {
            KoltarIconImage(icon: .chevronRight, size: 14)
                .foregroundStyle(KoltarColor.inkSecondary)
        }
    }
}
