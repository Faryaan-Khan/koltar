import SwiftUI

/// Speed limit sign and the current speed, bottom left. Over the limit, the disc goes solid
/// with a flamboyant ring and a flamboyant-300 figure. No blinking.
struct SpeedCluster: View {
    let speedKmh: Int?
    let limitKmh: Int?

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let over = speedKmh.map { SpeedText.isOver(speedKmh: $0, limitKmh: limitKmh) } ?? false
        HStack(spacing: 8) {
            if let limitKmh {
                Text(String(limitKmh))
                    .koltarText(KoltarTypeScale.speedFigure, tabular: true)
                    .foregroundStyle(KoltarPalette.koltar900.color)
                    .frame(width: 56, height: 56)
                    .background(KoltarPalette.white.color, in: .circle)
                    .overlay(Circle().strokeBorder(KoltarPalette.flamboyant.color, lineWidth: 6))
                    .koltarShadow(dark: colorScheme == .dark)
                    .accessibilityLabel(L10n.string("cd_speed_limit", String(limitKmh)))
            }
            if let speedKmh {
                VStack(spacing: -2) {
                    Text(String(speedKmh))
                        .koltarText(KoltarTypeScale.speedFigure, tabular: true)
                        .foregroundStyle(over ? KoltarPalette.flamboyant300.color : KoltarColor.ink)
                        .contentTransition(.numericText())
                    Text(L10n.string("speed_unit"))
                        .koltarText(KoltarTypeScale.caption)
                        .foregroundStyle(over ? KoltarPalette.koltar200.color : KoltarColor.ink)
                }
                .frame(width: 64, height: 64)
                .koltarGlass(over ? .solid : .regular, in: Circle(), solidFill: over ? KoltarPalette.koltar900 : nil)
                .overlay {
                    if over { Circle().strokeBorder(KoltarPalette.flamboyant.color, lineWidth: 3) }
                }
                .animation(KoltarMotion.focusShift, value: over)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(
                    over
                        ? L10n.string("list_and", L10n.string("cd_current_speed", String(speedKmh)), L10n.string("cd_speeding"))
                        : L10n.string("cd_current_speed", String(speedKmh))
                )
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }
}

/// The arrival time at the bottom while the car moves; tapping it opens Drive details. Once
/// the car has been stopped for 5 s it widens into the full trip bar, with End one tap away.
struct TripBar: View {
    let arrival: String?
    let timeLeft: String?
    let parked: Bool
    let onDetails: () -> Void
    let onEnd: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            Button(action: onDetails) {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(arrival ?? "")
                            .koltarText(KoltarTypeScale.etaFigure, tabular: true)
                            .contentTransition(.numericText())
                        Text(L10n.string("arrival_label"))
                            .koltarText(KoltarTypeScale.secondary)
                    }
                    if parked, let timeLeft {
                        Text(timeLeft)
                            .koltarText(KoltarTypeScale.secondary, tabular: true)
                            .transition(.opacity)
                    }
                }
                // koltar-900 on thick glass (13.66:1 worst case) meets the 7:1 driving floor.
                .foregroundStyle(KoltarColor.ink)
                .padding(.horizontal, 20)
                .padding(.vertical, 6)
                .frame(minHeight: KoltarShape.targetDriving, alignment: .leading)
                .contentShape(.capsule)
            }
            .buttonStyle(.koltarPress)
            .accessibilityLabel(L10n.string("cd_drive_details", arrival ?? ""))
            .koltarGlass(.thick, in: Capsule(), interactive: true)

            if parked {
                Spacer(minLength: 0)
                KoltarButton(
                    title: L10n.string("end"),
                    kind: .destructive,
                    height: KoltarShape.targetDriving,
                    fillsWidth: false,
                    action: onEnd
                )
                .transition(.move(edge: .trailing).combined(with: .opacity))
            }
        }
    }
}

/// Drive details, grown from the arrival time: arrival, what is left, where to, and the rows a
/// driver may need. End lives here while the car moves, so ending takes two taps.
struct DriveDetailsSheet: View {
    let arrival: String?
    let timeLeft: String?
    let destination: String
    let road: String?
    let sound: SoundMode
    let onOverview: () -> Void
    let onSound: () -> Void
    let onEnd: () -> Void
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SheetHandle().frame(maxWidth: .infinity)
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text(arrival ?? "")
                        .koltarText(KoltarTypeScale.etaFigure, tabular: true)
                    Text(L10n.string("arrival_label"))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
                if let timeLeft {
                    Text(timeLeft).koltarText(KoltarTypeScale.body, tabular: true)
                }
                Text(destination)
                    .koltarText(KoltarTypeScale.headline)
                    .fixedSize(horizontal: false, vertical: true)
                if let road {
                    Text(L10n.string(RoadName.key("dd_via", for: road), road))
                        .koltarText(KoltarTypeScale.secondary)
                        .foregroundStyle(KoltarColor.inkSecondary)
                }
            }
            .foregroundStyle(KoltarColor.ink)
            .padding(KoltarShape.contentInset)

            SheetRow(icon: .overview, title: L10n.string("dd_overview"), minHeight: KoltarShape.targetDriving, action: onOverview)
            SheetRow(
                icon: sound.icon,
                title: L10n.string("dd_sound"),
                subtitle: L10n.string(sound.titleKey),
                minHeight: KoltarShape.targetDriving,
                action: onSound
            )

            KoltarButton(title: L10n.string("end"), kind: .destructive, height: KoltarShape.targetDriving, action: onEnd)
                .padding(KoltarShape.contentInset)
        }
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusSheetTop))
        .gesture(DragGesture(minimumDistance: 20).onEnded { value in
            if value.translation.height > 60 { onClose() }
        })
    }
}

/// Voice on, Alerts only or Mute, grown from the Voice button.
struct SoundSheet: View {
    let current: SoundMode
    let onPick: (SoundMode) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SheetHandle().frame(maxWidth: .infinity)
            Text(L10n.string("snd_title"))
                .koltarText(KoltarTypeScale.sheetTitle)
                .foregroundStyle(KoltarColor.ink)
                .padding(.horizontal, KoltarShape.contentInset)
                .padding(.vertical, 12)
            ForEach(SoundMode.allCases) { mode in
                SheetRow(
                    icon: mode.icon,
                    title: L10n.string(mode.titleKey),
                    subtitle: L10n.string(mode.subtitleKey),
                    minHeight: KoltarShape.targetDriving,
                    action: { onPick(mode) }
                ) {
                    if mode == current {
                        KoltarIconImage(icon: .check, size: 22)
                            .foregroundStyle(KoltarColor.ink)
                            .transition(.blurReplace)
                    }
                }
                .accessibilityAddTraits(mode == current ? .isSelected : [])
            }
            Text(L10n.string("snd_lang"))
                .koltarText(KoltarTypeScale.secondary)
                .foregroundStyle(KoltarColor.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(KoltarShape.contentInset)
        }
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusSheetTop))
    }
}

/// Route overview: arrival and what is left, and Re-centre to go back to following the car.
struct OverviewBar: View {
    let arrival: String?
    let timeLeft: String?
    let onRecentre: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Text(arrival ?? "").koltarText(KoltarTypeScale.etaFigure, tabular: true)
                    Text(L10n.string("arrival_label")).koltarText(KoltarTypeScale.secondary)
                }
                if let timeLeft {
                    Text(timeLeft).koltarText(KoltarTypeScale.secondary, tabular: true)
                }
            }
            .foregroundStyle(KoltarColor.ink)
            Spacer(minLength: 8)
            KoltarButton(
                title: L10n.string("ov_recentre"),
                kind: .strong,
                height: KoltarShape.targetDriving,
                fillsWidth: false,
                action: onRecentre
            )
        }
        .padding(.leading, 20)
        .padding(.trailing, 8)
        .padding(.vertical, 8)
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusFloatingPanel))
    }
}

/// "You're at your destination", with the trip summary and the back-seat reminder.
struct ArrivalCard: View {
    let destination: String
    let summary: String?
    let onDone: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                KoltarIconImage(icon: .arrive, size: 26)
                    .foregroundStyle(KoltarPalette.white.color)
                    .frame(width: 52, height: 52)
                    .background(KoltarPalette.koltar900.color, in: .circle)
                VStack(alignment: .leading, spacing: 2) {
                    Text(L10n.string("ar_title"))
                        .koltarText(KoltarTypeScale.sheetTitle)
                        .foregroundStyle(KoltarColor.ink)
                    Text(destination)
                        .koltarText(KoltarTypeScale.body)
                        .foregroundStyle(KoltarColor.ink)
                }
                .fixedSize(horizontal: false, vertical: true)
            }
            if let summary {
                Text(summary)
                    .koltarText(KoltarTypeScale.secondary, tabular: true)
                    .foregroundStyle(KoltarColor.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Text(L10n.string("ar_child"))
                .koltarText(KoltarTypeScale.headline)
                .foregroundStyle(KoltarColor.ink)
                .fixedSize(horizontal: false, vertical: true)
            KoltarButton(title: L10n.string("common.done"), kind: .strong, height: KoltarShape.targetDriving, action: onDone)
        }
        .padding(KoltarShape.contentInset)
        .koltarGlass(.thick, in: .rect(cornerRadius: KoltarShape.radiusSheetTop))
    }
}
