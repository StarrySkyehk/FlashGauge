import SwiftUI

enum FGTheme {
    static let canvas = Color(red: 0.035, green: 0.055, blue: 0.090)
    static let card = Color(red: 0.075, green: 0.106, blue: 0.169)
    static let cardElevated = Color(red: 0.102, green: 0.141, blue: 0.220)
    static let border = Color(red: 0.145, green: 0.200, blue: 0.305)

    static let readCyan = Color(red: 0.0, green: 0.831, blue: 1.0)
    static let writeEmerald = Color(red: 0.0, green: 0.898, blue: 0.627)
    static let amber = Color(red: 1.0, green: 0.690, blue: 0.125)
    static let crimson = Color(red: 1.0, green: 0.302, blue: 0.427)
    static let violet = Color(red: 0.580, green: 0.420, blue: 1.0)

    static let textPrimary = Color(red: 0.957, green: 0.969, blue: 0.988)
    static let textSecondary = Color(red: 0.580, green: 0.639, blue: 0.722)
    static let textMuted = Color(red: 0.392, green: 0.455, blue: 0.545)

    static func stabilityColor(_ rating: StabilityRating) -> Color {
        switch rating {
        case .excellent: return writeEmerald
        case .good: return readCyan
        case .moderate: return amber
        case .unstable: return crimson
        }
    }

    static func thermalColor(_ level: Int) -> Color {
        switch level {
        case 0: return writeEmerald
        case 1: return readCyan
        case 2: return amber
        default: return crimson
        }
    }

    static func nandColor(_ type: InferredNANDType) -> Color {
        switch type {
        case .highEndTLC: return writeEmerald
        case .mainstreamTLC: return readCyan
        case .qlc: return amber
        case .entryFlash: return crimson
        case .interfaceLimited: return violet
        case .inconclusive: return textSecondary
        }
    }
}

struct FGCardModifier: ViewModifier {
    var elevated: Bool = false
    var borderColor: Color = FGTheme.border

    func body(content: Content) -> some View {
        content
            .padding(14)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(elevated ? FGTheme.cardElevated : FGTheme.card)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(borderColor, lineWidth: 1)
            )
    }
}

extension View {
    func fgCard(elevated: Bool = false, border: Color = FGTheme.border) -> some View {
        modifier(FGCardModifier(elevated: elevated, borderColor: border))
    }
}

struct StatusPill: View {
    let text: String
    let color: Color

    var body: some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .foregroundColor(color)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(color.opacity(0.14))
            .overlay(
                Capsule()
                    .stroke(color.opacity(0.35), lineWidth: 0.8)
            )
            .clipShape(Capsule())
    }
}

enum FGFormat {
    static func mbps(_ value: Double) -> String {
        if value >= 1000 {
            return String(format: "%.0f MB/s", value)
        } else if value >= 100 {
            return String(format: "%.1f MB/s", value)
        } else {
            return String(format: "%.2f MB/s", value)
        }
    }

    static func mbpsNumber(_ value: Double) -> String {
        if value >= 1000 {
            return String(format: "%.0f", value)
        } else if value >= 100 {
            return String(format: "%.1f", value)
        } else {
            return String(format: "%.2f", value)
        }
    }

    static func iops(_ value: Double) -> String {
        if value >= 1000 {
            return String(format: "%.1fK", value / 1000.0)
        }
        return String(format: "%.0f", value)
    }

    static func iopsFull(_ value: Double) -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.maximumFractionDigits = 0
        return (formatter.string(from: NSNumber(value: value)) ?? String(format: "%.0f", value)) + " IOPS"
    }

    static func bytes(_ bytes: Int64) -> String {
        let gb = Double(bytes) / 1_000_000_000.0
        if gb >= 1000 {
            return String(format: "%.2f TB", gb / 1000.0)
        } else if gb >= 1.0 {
            return String(format: "%.1f GB", gb)
        }
        let mb = Double(bytes) / 1_000_000.0
        return String(format: "%.0f MB", mb)
    }

    static func latencyUs(_ us: Double) -> String {
        if us >= 1000 {
            return String(format: "%.2f ms", us / 1000.0)
        }
        return String(format: "%.0f µs", us)
    }

    static func duration(_ sec: Double) -> String {
        if sec >= 60 {
            let mins = Int(sec) / 60
            let rem = Int(sec) % 60
            return "\(mins)m \(rem)s"
        }
        return String(format: "%.1f s", sec)
    }

    static func dateShort(_ date: Date) -> String {
        let f = DateFormatter()
        f.dateFormat = "MM-dd HH:mm"
        return f.string(from: date)
    }

    static func dateFull(_ date: Date) -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.string(from: date)
    }
}
